package org.example.traveljavaserver.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.traveljavaserver.entity.ChatSession;
import org.example.traveljavaserver.entity.TripPlan;
import org.example.traveljavaserver.mapper.ChatSessionMapper;
import org.example.traveljavaserver.mapper.TripPlanMapper;
import org.example.traveljavaserver.vo.TravelRecommendVO;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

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
    private final TravelPlanner travelPlanner;
    private final ChatStreamService chatStreamService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 行程生成：Spring AI Structured Output + Caffeine 缓存；失败结果不进入缓存。
     */
    @Cacheable(cacheNames = "trips", key = "#city + ':' + #days + ':' + #budget",
            unless = "#result == null || #result.success == false")
    public TravelRecommendVO recommend(String city, Integer days, Double budget) {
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
        persistPlan(city, days, budget, result);
        return result;
    }

    private void persistPlan(String city, Integer days, Double budget, TravelRecommendVO result) {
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
            p.setUserId("guest");
            tripPlanMapper.insert(p);
            log.info("[recommend] persisted planId={}", planId);
        } catch (Exception pe) {
            log.warn("[recommend] persist failed: {}", pe.getMessage());
        }
    }

    public List<TripPlan> listRecentTrips(int limit) {
        LambdaQueryWrapper<TripPlan> q = new LambdaQueryWrapper<>();
        q.orderByDesc(TripPlan::getCreatedAt).last("LIMIT " + limit);
        return tripPlanMapper.selectList(q);
    }

    public TripPlan getTripById(String planId) {
        LambdaQueryWrapper<TripPlan> q = new LambdaQueryWrapper<>();
        q.eq(TripPlan::getPlanId, planId).last("LIMIT 1");
        List<TripPlan> list = tripPlanMapper.selectList(q);
        return list.isEmpty() ? null : list.get(0);
    }

    public List<ChatSession> listRecentSessions(int limit) {
        LambdaQueryWrapper<ChatSession> q = new LambdaQueryWrapper<>();
        q.orderByDesc(ChatSession::getUpdatedAt).last("LIMIT " + limit);
        return chatSessionMapper.selectList(q);
    }

    /**
     * SSE 流式对话入口：创建 emitter 后交给独立 Bean 的 @Async 方法，确保代理生效。
     */
    public SseEmitter chat(String sessionId, String userMessage) {
        SseEmitter emitter = new SseEmitter(chatStreamService.getTimeoutMillis());
        chatStreamService.streamChat(sessionId, userMessage, emitter);
        return emitter;
    }
}
