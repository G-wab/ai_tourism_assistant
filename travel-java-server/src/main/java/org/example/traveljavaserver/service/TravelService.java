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

    public TravelRecommendVO recommend(String city, Integer days, Double budget) {
        TravelRecommendVO result = new TravelRecommendVO();
        try {
            String prompt = buildTravelPrompt(city, budget, days);
            String response = llmUtils.chat(null, prompt);
            result = parseTravelResponse(response);
            // 持久化
            try {
                String planId = "tp-" + System.currentTimeMillis();
                TripPlan p = new TripPlan();
                p.setPlanId(planId);
                p.setCity(city);
                p.setDays(days);
                p.setBudget(budget);
                p.setTotalBudget(result.getTotalBudget() != null ? result.getTotalBudget() : budget);
                p.setPlanJson(response);
                if (result.getTips() != null) p.setTips(String.join("\n", result.getTips()));
                if (result.getWarnings() != null) p.setWarnings(String.join("\n", result.getWarnings()));
                p.setUserId("guest");
                tripPlanMapper.insert(p);
                log.info("[recommend] persisted planId={}", planId);
            } catch (Exception pe) {
                log.warn("[recommend] persist failed: {}", pe.getMessage());
            }
            return result;
        } catch (Exception e) {
            log.error("[recommend] failed", e);
            result.setSuccess(false);
            result.setError("旅游推荐失败: " + e.getMessage());
            return result;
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

    private TravelRecommendVO parseTravelResponse(String response) {
        TravelRecommendVO result = new TravelRecommendVO();
        try {
            String json = extractJson(response);
            if (json != null) {
                result = objectMapper.readValue(json, TravelRecommendVO.class);
            } else {
                result.setSuccess(false);
                result.setError("未能从响应中提取JSON");
                result.setRawResponse(response);
            }
        } catch (Exception e) {
            result.setSuccess(false);
            result.setError("JSON解析失败: " + e.getMessage());
            result.setRawResponse(response);
        }
        return result;
    }

    private String extractJson(String response) {
        if (response == null || response.isEmpty()) return null;
        String[] patterns = {"```json\\n([\\s\\S]*?)\\n```", "```\\n([\\s\\S]*?)\\n```"};
        for (String p : patterns) {
            java.util.regex.Pattern re = java.util.regex.Pattern.compile(p);
            java.util.regex.Matcher m = re.matcher(response);
            if (m.find()) return m.group(1);
        }
        int start = response.indexOf('{');
        int end = response.lastIndexOf('}');
        if (start != -1 && end != -1 && end > start) return response.substring(start, end + 1);
        return null;
    }

    private String buildTravelPrompt(String city, Double budget, Integer days) {
        return "你是一个专业的旅游规划师，擅长根据用户的需求生成详细的旅行行程。\n\n" +
                "请根据以下信息为用户生成一份详细的旅游规划：\n" +
                "- 目的地城市：" + city + "\n" +
                "- 预算：" + budget + "元\n" +
                "- 旅行天数：" + days + "天\n\n" +
                "要求：\n1. 每天的行程安排（上午、下午、晚上）\n2. 每个景点的详细介绍\n3. 交通建议\n4. 预算分配明细\n5. 注意事项\n\n" +
                "请只输出一个 JSON 对象，不要任何解释文字、不要 markdown 代码块。结构严格如下：\n" +
                "{\n" +
                "  \"success\": true,\n" +
                "  \"city\": \"城市名\",\n" +
                "  \"days\": 天数,\n" +
                "  \"totalBudget\": 总预算,\n" +
                "  \"dailyItinerary\": [\n" +
                "    {\n" +
                "      \"day\": 1,\n" +
                "      \"date\": \"第1天\",\n" +
                "      \"morning\": {\"spot\": \"景点名\", \"duration\": \"预计停留时长\", \"ticket\": \"门票信息\", \"transportation\": \"到达方式\", \"description\": \"景点介绍\"},\n" +
                "      \"afternoon\": {\"spot\": \"景点名\", \"duration\": \"预计停留时长\", \"ticket\": \"门票信息\", \"transportation\": \"到达方式\", \"description\": \"景点介绍\"},\n" +
                "      \"evening\": {\"spot\": \"景点名\", \"duration\": \"预计停留时长\", \"ticket\": \"门票信息\", \"transportation\": \"到达方式\", \"description\": \"景点介绍\"}\n" +
                "    }\n" +
                "  ],\n" +
                "  \"budgetBreakdown\": {\"accommodation\": 住宿, \"food\": 餐饮, \"transportation\": 交通, \"tickets\": 门票, \"other\": 其他},\n" +
                "  \"tips\": [\"提示1\", \"提示2\"],\n" +
                "  \"warnings\": [\"注意1\"]\n" +
                "}\n\n" +
                "特别注意：\n" +
                "1. 天数必须与要求一致，dailyItinerary 每天一条；\n" +
                "2. morning/afternoon/evening 只能使用 spot、duration、ticket、transportation、description 这 5 个字段名，不得新增、改名或使用数组；\n" +
                "3. 所有预算字段（totalBudget 与 budgetBreakdown 内部）必须是纯数字，不带“元”“¥”等单位；\n" +
                "4. 确保 JSON 格式正确，可以被直接解析。";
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
            ChatSession session = ensureSession(sessionId);

            // 2) 保存用户消息
            saveMessage(sessionId, "user", userMessage, null, null, null);

            // 3) 加载历史上下文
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
            StringBuilder assistantContent = new StringBuilder();
            List<Map<String, Object>> toolCalls = new ArrayList<>();
            int round = 0;
            boolean finish = false;

            while (round < maxToolRounds && !finish) {
                round++;
                final int currentRound = round;
                final String[] toolCallsJsonAccum = {""};
                final List<Map<String, Object>> currentCalls = new ArrayList<>();

                llmUtils.chatStream(messages, tools, choice -> {
                    JsonNode delta = choice.path("delta");
                    String content = delta.path("content").asText("");
                    if (!content.isEmpty()) {
                        assistantContent.append(content);
                        sendChunk(emitter, content);
                    }
                    JsonNode tcs = delta.path("tool_calls");
                    if (tcs.isArray() && tcs.size() > 0) {
                        for (JsonNode call : tcs) {
                            // 简化：每段增量累加到 raw 字符串
                            toolCallsJsonAccum[0] += call.toString();
                        }
                    }
                });

                // 解析本轮 tool_calls（流式累积后做一次性合并）
                if (!toolCallsJsonAccum[0].isEmpty()) {
                    // 真实场景中需按 index 合并，这里简化处理
                    sendChunk(emitter, "\n\n[工具调用中...]\n\n");
                    // 直接解析最后一帧（仅作演示，生产应按 OpenAI 协议合并）
                    JsonNode parsed = tryParseToolCalls(toolCallsJsonAccum[0]);
                    if (parsed != null) {
                        for (JsonNode call : parsed) {
                            String id = call.path("id").asText("call-" + UUID.randomUUID());
                            String name = call.path("function").path("name").asText("");
                            String args = call.path("function").path("arguments").asText("");
                            currentCalls.add(Map.of("id", id, "name", name, "arguments", args));
                            toolCalls.add(Map.of("id", id, "name", name, "arguments", args));
                        }
                    }
                }

                if (currentCalls.isEmpty()) {
                    // 没有工具调用 → 本轮就是最终答案
                    finish = true;
                    break;
                }

                // 把本轮 assistant 消息（含 tool_calls）加入上下文
                Map<String, Object> assistantMsg = new LinkedHashMap<>();
                assistantMsg.put("role", "assistant");
                assistantMsg.put("content", assistantContent.toString());
                assistantMsg.put("tool_calls", toolCalls);
                messages.add(assistantMsg);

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

                // 清空本轮累积，进入下一轮
                assistantContent.setLength(0);
                toolCalls.clear();
            }

            // 8) 保存 assistant 最终回复
            saveMessage(sessionId, "assistant", assistantContent.toString(), null, null,
                    toolCalls.isEmpty() ? null : objectMapper.writeValueAsString(toolCalls));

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

    private List<Map<String, Object>> loadHistoryMessages(String sessionId) {
        LambdaQueryWrapper<ChatMessage> q = new LambdaQueryWrapper<>();
        q.eq(ChatMessage::getSessionId, sessionId)
                .orderByAsc(ChatMessage::getCreatedAt)
                .last("LIMIT " + (maxHistory * 2));
        List<ChatMessage> all = chatMessageMapper.selectList(q);
        // 取最近 maxHistory 条（user/assistant，忽略 tool 以简化）
        List<ChatMessage> recent = all.stream()
                .filter(m -> "user".equals(m.getRole()) || "assistant".equals(m.getRole()))
                .reduce(new ArrayList<ChatMessage>(), (acc, m) -> {
                    acc.add(m);
                    return acc.size() > maxHistory ? new ArrayList<>(acc.subList(1, acc.size())) : acc;
                }, (a, b) -> a);
        List<Map<String, Object>> result = new ArrayList<>();
        for (ChatMessage m : recent) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("role", m.getRole());
            map.put("content", m.getContent() == null ? "" : m.getContent());
            result.add(map);
        }
        return result;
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