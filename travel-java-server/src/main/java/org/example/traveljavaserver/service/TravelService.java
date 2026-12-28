package org.example.traveljavaserver.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.traveljavaserver.entity.ChatMessage;
import org.example.traveljavaserver.entity.ChatSession;
import org.example.traveljavaserver.entity.TripPlan;
import org.example.traveljavaserver.mapper.ChatMessageMapper;
import org.example.traveljavaserver.mapper.ChatSessionMapper;
import org.example.traveljavaserver.mapper.TripPlanMapper;
import org.example.traveljavaserver.utils.LLMutils;
import org.example.traveljavaserver.vo.StreamChunkVO;
import org.example.traveljavaserver.vo.StreamDoneVO;
import org.example.traveljavaserver.vo.StreamErrorVO;
import org.example.traveljavaserver.vo.TravelRecommendVO;
import org.example.traveljavaserver.tool.Tool;
import org.example.traveljavaserver.tool.ToolRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 旅游规划 + 多轮 AI 对话 + Function Calling 编排。
 *
 * 关键能力：
 * 1. recommend()  —— 同步生成结构化行程，持久化到 trip_plan 表
 * 2. chat()       —— SSE 流式对话，支持多轮上下文 + 工具调用循环（RAG 增强）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TravelService {

    private final TripPlanMapper tripPlanMapper;
    private final ChatSessionMapper chatSessionMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final ToolRegistry toolRegistry;
    private final RagService ragService;
    private final TravelPlanner travelPlanner;
    private final ChatHistoryAssembler historyAssembler;

    @Value("${llm.api-key}")
    private String apiKey;
    @Value("${llm.base-url}")
    private String baseUrl;
    @Value("${llm.model}")
    private String model;
    @Value("${llm.timeout-seconds:300}")
    private int llmTimeoutSeconds;
    @Value("${chat.max-history:8}")
    private int maxHistory;
    @Value("${chat.max-tool-rounds:3}")
    private int maxToolRounds;

    private LLMutils llmUtils;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @PostConstruct
    public void init() {
        this.llmUtils = new LLMutils(apiKey, baseUrl, model, llmTimeoutSeconds);
    }

    // ======================== 行程规划（同步 + 持久化） ========================

    /**
     * v3：行程生成迁移到 Spring AI Structured Output（TravelPlanner），并加 Caffeine 缓存。
     * 失败结果（success=false 或异常）不进入缓存，避免一次超时/解析失败被缓存 2 小时。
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

    // ======================== 多轮对话 + Function Calling ========================

    /**
     * SSE 流式对话入口：完整流程包含 RAG 注入 + 多轮上下文 + 工具循环。
     */
    public SseEmitter chat(String sessionId, String userMessage) {
        // SSE 超时需大于单次大模型生成耗时，否则多轮工具调用会被提前断开
        SseEmitter emitter = new SseEmitter(llmTimeoutSeconds * 1000L);
        new Thread(() -> doChat(sessionId, userMessage, emitter), "chat-" + sessionId).start();
        return emitter;
    }

    private void doChat(String sessionId, String userMessage, SseEmitter emitter) {
        try {
            // 1) 确保 session 存在
            ensureSession(sessionId);

            // 2) 保存用户消息
            saveMessage(sessionId, "user", userMessage, null, null, null);

            // 3) 加载历史上下文（最新窗口 + 工具消息成对重建）
            List<Map<String, Object>> history = loadHistoryMessages(sessionId);

            // 4) RAG 增强：从用户消息中检索相关知识，写入 system 提示
            String ragContext = ragService.buildContext(userMessage);
            String systemPrompt = buildSystemPrompt(ragContext);

            // 5) 构造消息列表（system 在最前）
            List<Map<String, Object>> messages = new ArrayList<>();
            messages.add(Map.of("role", "system", "content", systemPrompt));
            messages.addAll(history);

            // 6) Function Calling 主循环：最多 maxToolRounds 轮
            List<Map<String, Object>> tools = toolRegistry.definitions();
            int round = 0;
            boolean finish = false;
            String finalAnswer = null;

            while (round < maxToolRounds && !finish) {
                round++;
                // 每轮流式文本与 tool_calls 分片各自归集，避免跨轮残留
                StringBuilder roundContent = new StringBuilder();
                final String[] toolCallsJsonAccum = {""};
                final List<Map<String, Object>> currentCalls = new ArrayList<>();

                llmUtils.chatStream(messages, tools, choice -> {
                    JsonNode delta = choice.path("delta");
                    String content = delta.path("content").asText("");
                    if (!content.isEmpty()) {
                        roundContent.append(content);
                        sendChunk(emitter, content);
                    }
                    JsonNode tcs = delta.path("tool_calls");
                    if (tcs.isArray() && tcs.size() > 0) {
                        for (JsonNode call : tcs) {
                            // 流式分片累积（按 index 合并的缺陷留给 Day 2 的 T3 由 Spring AI 托管修复）
                            toolCallsJsonAccum[0] += call.toString();
                        }
                    }
                });

                // 解析本轮 tool_calls
                if (!toolCallsJsonAccum[0].isEmpty()) {
                    sendChunk(emitter, "\n\n[工具调用中...]\n\n");
                    JsonNode parsed = tryParseToolCalls(toolCallsJsonAccum[0]);
                    if (parsed != null) {
                        for (JsonNode call : parsed) {
                            String id = call.path("id").asText("call-" + UUID.randomUUID());
                            String name = call.path("function").path("name").asText("");
                            String args = call.path("function").path("arguments").asText("");
                            currentCalls.add(Map.of("id", id, "name", name, "arguments", args));
                        }
                    }
                }

                String roundText = roundContent.toString();
                if (currentCalls.isEmpty()) {
                    // 没有工具调用 → 本轮就是最终答案
                    finish = true;
                    finalAnswer = roundText;
                    break;
                }

                // 把本轮 assistant 消息（含标准 OpenAI tool_calls）加入上下文并落库，
                // 这样下一轮 loadHistoryMessages 才能重建出合法的 assistant(tool_calls) -> tool 配对
                List<Map<String, Object>> standardCalls = toOpenAiToolCalls(currentCalls);
                Map<String, Object> assistantMsg = new LinkedHashMap<>();
                assistantMsg.put("role", "assistant");
                assistantMsg.put("content", roundText);
                assistantMsg.put("tool_calls", standardCalls);
                messages.add(assistantMsg);
                saveMessage(sessionId, "assistant", roundText, null, null,
                        objectMapper.writeValueAsString(standardCalls));

                // 7) 执行工具 + 工具结果回传
                for (Map<String, Object> c : currentCalls) {
                    String name = (String) c.get("name");
                    String args = (String) c.get("arguments");
                    String id = (String) c.get("id");
                    String toolResult = invokeTool(name, args);

                    sendChunk(emitter, "\n\n> [工具执行] " + name + ": " + truncate(toolResult, 200) + "\n\n");

                    Map<String, Object> toolMsg = new LinkedHashMap<>();
                    toolMsg.put("role", "tool");
                    toolMsg.put("tool_call_id", id);
                    toolMsg.put("name", name);
                    toolMsg.put("content", toolResult);
                    messages.add(toolMsg);

                    // 保存工具消息
                    saveMessage(sessionId, "tool", toolResult, name, id, null);
                }
            }

            // 8) 保存最终 assistant 回复（仅最终轮，避免重复落库）
            if (finish && finalAnswer != null && !finalAnswer.isBlank()) {
                saveMessage(sessionId, "assistant", finalAnswer, null, null, null);
            }

            // 9) 发送结束标记
            emitter.send(SseEmitter.event().data(objectMapper.writeValueAsString(StreamDoneVO.of())));
            emitter.complete();
        } catch (Exception e) {
            log.error("[chat] sessionId={} error", sessionId, e);
            try {
                emitter.send(SseEmitter.event().data(
                        objectMapper.writeValueAsString(StreamErrorVO.of(e.getMessage()))));
            } catch (Exception ignore) {
            }
            emitter.completeWithError(e);
        }
    }

    /** 把内部 {id,name,arguments} 转成 OpenAI 协议标准 tool_calls 结构。 */
    private List<Map<String, Object>> toOpenAiToolCalls(List<Map<String, Object>> calls) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> call : calls) {
            Map<String, Object> function = new LinkedHashMap<>();
            function.put("name", call.get("name"));
            function.put("arguments", call.get("arguments"));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", call.get("id"));
            item.put("type", "function");
            item.put("function", function);
            result.add(item);
        }
        return result;
    }

    /** 极简 tool_calls 解析（仅作演示） */
    private JsonNode tryParseToolCalls(String raw) {
        // 流式响应中 tool_calls 是分片的，这里尝试整体解析；如果失败，按单个对象逐个尝试
        try {
            return objectMapper.readTree("[" + raw + "]");
        } catch (Exception e) {
            return null;
        }
    }

    private String invokeTool(String name, String argsJson) {
        Tool tool = toolRegistry.get(name);
        if (tool == null) return "{\"error\":\"unknown tool\"}";
        try {
            return tool.execute(argsJson);
        } catch (Exception e) {
            log.warn("[tool:{}] execute failed", name, e);
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    private ChatSession ensureSession(String sessionId) {
        LambdaQueryWrapper<ChatSession> q = new LambdaQueryWrapper<>();
        q.eq(ChatSession::getSessionId, sessionId).last("LIMIT 1");
        List<ChatSession> list = chatSessionMapper.selectList(q);
        if (!list.isEmpty()) {
            ChatSession s = list.get(0);
            s.setUpdatedAt(LocalDateTime.now());
            chatSessionMapper.updateById(s);
            return s;
        }
        ChatSession s = new ChatSession();
        s.setSessionId(sessionId);
        s.setTitle("新对话 " + sessionId.substring(0, Math.min(6, sessionId.length())));
        s.setUserId("guest");
        s.setCreatedAt(LocalDateTime.now());
        s.setUpdatedAt(LocalDateTime.now());
        chatSessionMapper.insert(s);
        return s;
    }

    /**
     * 读取最近消息（按时间倒序取一批再翻正序），交给 ChatHistoryAssembler 做：
     * 1) 只保留最新 maxHistory 条 user/assistant 窗口；
     * 2) assistant(tool_calls) 与 tool 响应成对校验，过滤孤立 tool 消息与不完整工具调用。
     */
    private List<Map<String, Object>> loadHistoryMessages(String sessionId) {
        int fetchLimit = Math.max(maxHistory * 6, 50);
        LambdaQueryWrapper<ChatMessage> q = new LambdaQueryWrapper<>();
        q.eq(ChatMessage::getSessionId, sessionId)
                .orderByDesc(ChatMessage::getCreatedAt)
                .orderByDesc(ChatMessage::getId)
                .last("LIMIT " + fetchLimit);
        List<ChatMessage> desc = chatMessageMapper.selectList(q);
        List<ChatMessage> asc = new ArrayList<>(desc);
        Collections.reverse(asc);
        return historyAssembler.assemble(asc, maxHistory);
    }

    private void saveMessage(String sessionId, String role, String content,
                             String toolName, String toolCallId, String toolCallsJson) {
        ChatMessage m = new ChatMessage();
        m.setSessionId(sessionId);
        m.setRole(role);
        m.setContent(content);
        m.setToolName(toolName);
        m.setToolCallId(toolCallId);
        m.setToolCalls(toolCallsJson);
        m.setCreatedAt(LocalDateTime.now());
        chatMessageMapper.insert(m);
    }

    private void sendChunk(SseEmitter emitter, String content) {
        try {
            String json = objectMapper.writeValueAsString(StreamChunkVO.of(content));
            emitter.send(SseEmitter.event().data(json));
        } catch (IOException e) {
            log.debug("send chunk failed: {}", e.getMessage());
        }
    }

    private String buildSystemPrompt(String ragContext) {
        return "你是一个友好的 AI 旅游助手，可以帮用户规划旅行、查询景点信息、保存行程。\n" +
                "当用户问及具体景点时，可以调用 search_attractions 工具检索知识库；\n" +
                "当用户问天气时，可以调用 get_weather 工具；\n" +
                "当用户明确表示要保存行程时，可以调用 save_trip_plan 工具。\n\n" +
                "以下是检索到的相关知识（如有）：\n" + ragContext;
    }

    private String truncate(String s, int n) {
        if (s == null) return "";
        return s.length() > n ? s.substring(0, n) + "..." : s;
    }

    // ======================== 会话列表（提供给 Profile.vue） ========================

    public List<ChatSession> listRecentSessions(int limit) {
        LambdaQueryWrapper<ChatSession> q = new LambdaQueryWrapper<>();
        q.orderByDesc(ChatSession::getUpdatedAt).last("LIMIT " + limit);
        return chatSessionMapper.selectList(q);
    }
}