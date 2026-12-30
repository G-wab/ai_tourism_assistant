package org.example.traveljavaserver.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.traveljavaserver.common.RecommendBusyException;
import org.example.traveljavaserver.common.ResourceNotFoundException;
import org.example.traveljavaserver.entity.ChatMessage;
import org.example.traveljavaserver.entity.ChatSession;
import org.example.traveljavaserver.entity.TripPlan;
import org.example.traveljavaserver.mapper.ChatMessageMapper;
import org.example.traveljavaserver.mapper.ChatSessionMapper;
import org.example.traveljavaserver.mapper.TripPlanMapper;
import org.example.traveljavaserver.vo.ChatMessageVO;
import org.example.traveljavaserver.vo.TravelRecommendVO;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 行程规划与会话查询服务；流式对话编排已拆分到 {@link ChatStreamService}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TravelService {

    private final TripPlanMapper tripPlanMapper;
    private final ChatSessionMapper chatSessionMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final TravelPlanner travelPlanner;
    private final ChatStreamService chatStreamService;
    private final RecommendLockService recommendLockService;
    private final CacheManager cacheManager;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 行程生成：Spring AI Structured Output + Caffeine 缓存；失败结果不进入缓存。
     */
    @Cacheable(cacheNames = "trips", key = "#userId + ':' + #city + ':' + #days + ':' + #budget",
            unless = "#result == null || #result.success == false")
    public TravelRecommendVO recommend(String userId, String city, Integer days, Double budget) {
        String cacheKey = cacheKey(userId, city, days, budget);
        RecommendLockService.LockHandle lock = recommendLockService.tryAcquire(cacheKey);

        if (lock.result() == RecommendLockService.AcquireResult.BUSY) {
            TravelRecommendVO cached = waitForCachedResult(cacheKey);
            if (cached != null) {
                return cached;
            }
            log.info("[recommend] busy, same params generating cacheKey={}", cacheKey);
            throw new RecommendBusyException("同参数行程正在生成中，请稍后重试");
        }

        try {
            // 获锁后二次检查缓存，覆盖“获锁前刚好有请求完成”的情况
            if (lock.result() == RecommendLockService.AcquireResult.ACQUIRED) {
                TravelRecommendVO cached = lookupCache(cacheKey);
                if (cached != null) {
                    return cached;
                }
            }
            TravelRecommendVO result = generateAndPersist(userId, city, days, budget);
            // 在释放锁之前写入缓存，避免等待方获锁后看不到结果而重复调用模型
            if (lock.result() == RecommendLockService.AcquireResult.ACQUIRED && isValid(result)) {
                Cache cache = cacheManager.getCache("trips");
                if (cache != null) {
                    cache.put(cacheKey, result);
                }
            }
            return result;
        } finally {
            if (lock.result() == RecommendLockService.AcquireResult.ACQUIRED) {
                recommendLockService.release(cacheKey, lock.token());
            }
        }
    }

    private TravelRecommendVO generateAndPersist(String userId, String city, Integer days, Double budget) {
        TravelRecommendVO result;
        try {
            result = travelPlanner.plan(city, days, budget);
        } catch (Exception e) {
            log.error("[recommend] failed", e);
            TravelRecommendVO err = new TravelRecommendVO();
            err.setSuccess(false);
            err.setError("旅游推荐失败: " + e.getMessage());
            return err;
        }
        persistPlan(userId, city, days, budget, result);
        return result;
    }

    private String cacheKey(String userId, String city, Integer days, Double budget) {
        return userId + ":" + city + ":" + days + ":" + budget;
    }

    private boolean isValid(TravelRecommendVO result) {
        return result != null && !Boolean.FALSE.equals(result.getSuccess());
    }

    private TravelRecommendVO lookupCache(String cacheKey) {
        Cache cache = cacheManager.getCache("trips");
        if (cache == null) {
            return null;
        }
        Cache.ValueWrapper wrapper = cache.get(cacheKey);
        if (wrapper == null) {
            return null;
        }
        Object value = wrapper.get();
        return value instanceof TravelRecommendVO vo && isValid(vo) ? vo : null;
    }

    private TravelRecommendVO waitForCachedResult(String cacheKey) {
        long waitMs = Math.max(0L, recommendLockService.getWaitMs());
        long deadline = System.currentTimeMillis() + waitMs;
        while (true) {
            TravelRecommendVO cached = lookupCache(cacheKey);
            if (cached != null) {
                return cached;
            }
            if (System.currentTimeMillis() >= deadline) {
                return null;
            }
            try {
                Thread.sleep(100L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    private void persistPlan(String userId, String city, Integer days, Double budget, TravelRecommendVO result) {
        try {
            String planId = "tp-" + System.currentTimeMillis();
            TripPlan p = new TripPlan();
            p.setPlanId(planId);
            p.setCity(city);
            p.setDays(days);
            p.setBudget(budget);
            p.setTotalBudget(result.getTotalBudget() != null ? result.getTotalBudget() : budget);
            p.setPlanJson(objectMapper.writeValueAsString(result));
            if (result.getTips() != null) p.setTips(String.join("\n", result.getTips()));
            if (result.getWarnings() != null) p.setWarnings(String.join("\n", result.getWarnings()));
            p.setUserId(userId);
            tripPlanMapper.insert(p);
            log.info("[recommend] persisted planId={}", planId);
        } catch (Exception pe) {
            log.warn("[recommend] persist failed: {}", pe.getMessage());
        }
    }

    public List<TripPlan> listRecentTrips(String userId, int limit) {
        LambdaQueryWrapper<TripPlan> q = new LambdaQueryWrapper<>();
        q.eq(TripPlan::getUserId, userId)
                .orderByDesc(TripPlan::getCreatedAt)
                .last("LIMIT " + limit);
        return tripPlanMapper.selectList(q);
    }

    /**
     * 历史行程只读回看：只查询当前用户自己的行程。
     * 行程不存在与属于他人统一按“不存在”处理（404），避免 planId 被遍历时泄漏他人数据是否存在。
     */
    public TravelRecommendVO getPlanDetail(String planId, String userId) {
        LambdaQueryWrapper<TripPlan> q = new LambdaQueryWrapper<>();
        q.eq(TripPlan::getPlanId, planId)
                .eq(TripPlan::getUserId, userId)
                .last("LIMIT 1");
        List<TripPlan> list = tripPlanMapper.selectList(q);
        if (list.isEmpty()) {
            throw new ResourceNotFoundException("行程不存在或无权访问");
        }
        try {
            return objectMapper.readValue(list.get(0).getPlanJson(), TravelRecommendVO.class);
        } catch (Exception e) {
            log.warn("[plans] 行程 JSON 解析失败 planId={}: {}", planId, e.getMessage());
            throw new ResourceNotFoundException("行程数据无法读取，请重新生成");
        }
    }

    /**
     * 会话历史消息（只读回看）：先校验会话归属，再只返回 user / assistant 的最终文本。
     * tool 记录、assistant 的 tool_calls 占位消息（content 为空）属于模型上下文，不返回给前端。
     * 客户端生成的 sessionId 在首次发消息前尚未落库，查不到会话时返回空列表。
     */
    public List<ChatMessageVO> listSessionMessages(String sessionId, String userId, int limit) {
        chatStreamService.verifySessionOwnership(sessionId, userId);
        int fetchLimit = Math.max(limit, 1);
        LambdaQueryWrapper<ChatMessage> q = new LambdaQueryWrapper<>();
        q.eq(ChatMessage::getSessionId, sessionId)
                .in(ChatMessage::getRole, List.of("user", "assistant"))
                .isNotNull(ChatMessage::getContent)
                .ne(ChatMessage::getContent, "")
                .and(w -> w.isNull(ChatMessage::getToolCalls).or().eq(ChatMessage::getToolCalls, ""))
                .orderByDesc(ChatMessage::getCreatedAt)
                .orderByDesc(ChatMessage::getId)
                .last("LIMIT " + fetchLimit);
        List<ChatMessage> desc = chatMessageMapper.selectList(q);
        Collections.reverse(desc);
        List<ChatMessageVO> result = new ArrayList<>(desc.size());
        for (ChatMessage m : desc) {
            ChatMessageVO vo = new ChatMessageVO();
            vo.setId(m.getId());
            vo.setRole(m.getRole());
            vo.setContent(m.getContent());
            vo.setCreatedAt(m.getCreatedAt());
            result.add(vo);
        }
        return result;
    }

    public List<ChatSession> listRecentSessions(String userId, int limit) {
        LambdaQueryWrapper<ChatSession> q = new LambdaQueryWrapper<>();
        q.eq(ChatSession::getUserId, userId)
                .orderByDesc(ChatSession::getUpdatedAt)
                .last("LIMIT " + limit);
        return chatSessionMapper.selectList(q);
    }

    /**
     * SSE 流式对话入口：创建 emitter 后交给独立 Bean 的 @Async 方法，确保代理生效。
     */
    public SseEmitter chat(String sessionId, String userMessage, String userId) {
        chatStreamService.verifySessionOwnership(sessionId, userId);
        SseEmitter emitter = new SseEmitter(chatStreamService.getTimeoutMillis());
        chatStreamService.streamChat(sessionId, userMessage, userId, emitter);
        return emitter;
    }
}
