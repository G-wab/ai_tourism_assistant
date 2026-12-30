package org.example.traveljavaserver.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.traveljavaserver.common.SessionAccessDeniedException;
import org.example.traveljavaserver.entity.ChatMessage;
import org.example.traveljavaserver.entity.ChatSession;
import org.example.traveljavaserver.mapper.ChatMessageMapper;
import org.example.traveljavaserver.mapper.ChatSessionMapper;
import org.example.traveljavaserver.tool.AttractionSearchTool;
import org.example.traveljavaserver.tool.SaveTripPlanTool;
import org.example.traveljavaserver.tool.WeatherTool;
import org.example.traveljavaserver.security.CurrentUser;
import org.example.traveljavaserver.vo.StreamChunkVO;
import org.example.traveljavaserver.vo.StreamDoneVO;
import org.example.traveljavaserver.vo.StreamErrorVO;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import reactor.core.scheduler.Schedulers;

/**
 * 流式对话编排服务：
 * 1. 使用 Spring AI ChatClient 托管流式输出与工具调用循环，修复手写分片合并缺陷；
 * 2. 在线程池 chatExecutor 上异步执行，替代直接创建裸线程；
 * 3. 工具执行记录写回 chat_message，保持多轮上下文的 assistant(tool_calls) 与 tool 配对完整。
 */
@Slf4j
@Service
public class ChatStreamService {

    private final ChatClient chatClient;
    private final RagService ragService;
    private final ChatHistoryAssembler historyAssembler;
    private final ChatSessionMapper chatSessionMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final AttractionSearchTool attractionSearchTool;
    private final WeatherTool weatherTool;
    private final SaveTripPlanTool saveTripPlanTool;
    private final ThreadPoolTaskExecutor chatExecutor;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${chat.max-history:8}")
    private int maxHistory;

    @Value("${chat.timeout-seconds:300}")
    private int llmTimeoutSeconds;

    public ChatStreamService(ChatClient chatClient,
                             RagService ragService,
                             ChatHistoryAssembler historyAssembler,
                             ChatSessionMapper chatSessionMapper,
                             ChatMessageMapper chatMessageMapper,
                             AttractionSearchTool attractionSearchTool,
                             WeatherTool weatherTool,
                             SaveTripPlanTool saveTripPlanTool,
                             @Qualifier("chatExecutor") ThreadPoolTaskExecutor chatExecutor) {
        this.chatClient = chatClient;
        this.ragService = ragService;
        this.historyAssembler = historyAssembler;
        this.chatSessionMapper = chatSessionMapper;
        this.chatMessageMapper = chatMessageMapper;
        this.attractionSearchTool = attractionSearchTool;
        this.weatherTool = weatherTool;
        this.saveTripPlanTool = saveTripPlanTool;
        this.chatExecutor = chatExecutor;
    }

    public long getTimeoutMillis() {
        return llmTimeoutSeconds * 1000L;
    }

    /** 在创建 SSE 连接前同步校验会话归属，避免他人凭 sessionId 读取历史对话。 */
    public void verifySessionOwnership(String sessionId, String userId) {
        LambdaQueryWrapper<ChatSession> q = new LambdaQueryWrapper<>();
        q.eq(ChatSession::getSessionId, sessionId).last("LIMIT 1");
        List<ChatSession> list = chatSessionMapper.selectList(q);
        if (!list.isEmpty() && !userId.equals(list.get(0).getUserId())) {
            throw new SessionAccessDeniedException("无权访问该会话");
        }
    }

    @Async("chatExecutor")
    public void streamChat(String sessionId, String userMessage, String userId, SseEmitter emitter) {
        try {
            log.info("[chat] stream start sessionId={} user={} thread={}", sessionId, userId, Thread.currentThread().getName());
            ensureSession(sessionId, userId);
            saveMessage(sessionId, "user", userMessage, null, null, null);

            List<Map<String, Object>> history = loadHistoryMessages(sessionId);
            String ragContext = ragService.buildContext(userMessage);
            List<Message> messages = new ArrayList<>();
            messages.add(new SystemMessage(buildSystemPrompt(ragContext)));
            messages.addAll(toSpringAiMessages(history));

            List<ToolExecutionRecord> toolRecords = Collections.synchronizedList(new ArrayList<>());
            List<ToolCallback> toolCallbacks = wrapToolCallbacks(toolRecords, userId);

            StringBuilder answer = new StringBuilder();
            AtomicBoolean terminal = new AtomicBoolean(false);

            chatClient.prompt()
                    .messages(messages)
                    .toolCallbacks(toolCallbacks)
                    .stream()
                    .chatResponse()
                    // 下游 SSE 回调统一切换到 chatExecutor，避免落入 Reactor 公共线程
                    .publishOn(Schedulers.fromExecutor(chatExecutor))
                    .subscribe(
                            chunk -> {
                                String delta = extractText(chunk);
                                if (delta != null && !delta.isEmpty()) {
                                    answer.append(delta);
                                    sendChunk(emitter, delta);
                                }
                            },
                            err -> {
                                if (terminal.compareAndSet(false, true)) {
                                    log.error("[chat] stream error, sessionId={}", sessionId, err);
                                    sendError(emitter, err.getMessage());
                                    emitter.completeWithError(err);
                                }
                            },
                            () -> {
                                if (!terminal.compareAndSet(false, true)) {
                                    return;
                                }
                                try {
                                    persistToolRecords(sessionId, toolRecords);
                                    if (!answer.toString().isBlank()) {
                                        saveMessage(sessionId, "assistant", answer.toString(), null, null, null);
                                    }
                                    emitter.send(SseEmitter.event().data(objectMapper.writeValueAsString(StreamDoneVO.of())));
                                    emitter.complete();
                                    log.info("[chat] stream completed sessionId={} thread={}", sessionId, Thread.currentThread().getName());
                                } catch (Exception e) {
                                    log.error("[chat] finalize failed, sessionId={}", sessionId, e);
                                    sendError(emitter, e.getMessage());
                                    emitter.completeWithError(e);
                                }
                            });
        } catch (Exception e) {
            log.error("[chat] start failed, sessionId={}", sessionId, e);
            sendError(emitter, e.getMessage());
            emitter.completeWithError(e);
        }
    }

    private List<ToolCallback> wrapToolCallbacks(List<ToolExecutionRecord> records, String userId) {
        ToolCallback[] callbacks = MethodToolCallbackProvider.builder()
                .toolObjects(attractionSearchTool, weatherTool, saveTripPlanTool)
                .build()
                .getToolCallbacks();
        List<ToolCallback> wrapped = new ArrayList<>(callbacks.length);
        for (ToolCallback callback : callbacks) {
            wrapped.add(new RecordingToolCallback(callback, records, userId));
        }
        return wrapped;
    }

    private void persistToolRecords(String sessionId, List<ToolExecutionRecord> records) throws Exception {
        if (records.isEmpty()) {
            return;
        }
        List<Map<String, Object>> calls = new ArrayList<>();
        for (ToolExecutionRecord r : records) {
            Map<String, Object> function = new LinkedHashMap<>();
            function.put("name", r.name());
            function.put("arguments", r.arguments());
            Map<String, Object> call = new LinkedHashMap<>();
            call.put("id", r.id());
            call.put("type", "function");
            call.put("function", function);
            calls.add(call);
        }
        // 先保存中间轮 assistant(tool_calls)，再保存对应 tool 结果，保证历史配对合法
        saveMessage(sessionId, "assistant", "", null, null, objectMapper.writeValueAsString(calls));
        for (ToolExecutionRecord r : records) {
            saveMessage(sessionId, "tool", r.result(), r.name(), r.id(), null);
        }
    }

    /**
     * 将 ChatHistoryAssembler 产出的通用消息映射转换为 Spring AI Message。
     */
    static List<Message> toSpringAiMessages(List<Map<String, Object>> history) {
        List<Message> messages = new ArrayList<>();
        if (history == null) {
            return messages;
        }
        for (Map<String, Object> map : history) {
            String role = String.valueOf(map.getOrDefault("role", ""));
            String content = map.get("content") == null ? "" : String.valueOf(map.get("content"));
            switch (role) {
                case "user" -> messages.add(new UserMessage(content));
                case "system" -> messages.add(new SystemMessage(content));
                case "assistant" -> {
                    List<AssistantMessage.ToolCall> toolCalls = parseToolCalls(map.get("tool_calls"));
                    if (toolCalls.isEmpty()) {
                        messages.add(new AssistantMessage(content));
                    } else {
                        messages.add(AssistantMessage.builder().content(content).toolCalls(toolCalls).build());
                    }
                }
                case "tool" -> {
                    String id = String.valueOf(map.getOrDefault("tool_call_id", ""));
                    String name = String.valueOf(map.getOrDefault("name", ""));
                    messages.add(ToolResponseMessage.builder()
                            .responses(List.of(new ToolResponseMessage.ToolResponse(id, name, content)))
                            .build());
                }
                default -> log.debug("[chat] 忽略未知角色消息: {}", role);
            }
        }
        return messages;
    }

    @SuppressWarnings("unchecked")
    private static List<AssistantMessage.ToolCall> parseToolCalls(Object toolCallsObj) {
        if (!(toolCallsObj instanceof List<?> list) || list.isEmpty()) {
            return List.of();
        }
        List<AssistantMessage.ToolCall> result = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> raw)) continue;
            String id = value(raw.get("id"));
            if (id.isBlank()) continue;
            String type = value(raw.get("type"));
            String name;
            String arguments;
            Object fn = raw.get("function");
            if (fn instanceof Map<?, ?> fnMap) {
                name = value(fnMap.get("name"));
                arguments = value(fnMap.get("arguments"));
            } else {
                name = value(raw.get("name"));
                arguments = value(raw.get("arguments"));
            }
            if (name.isBlank()) continue;
            result.add(new AssistantMessage.ToolCall(id, type.isBlank() ? "function" : type, name, arguments));
        }
        return result;
    }

    private static String value(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String extractText(ChatResponse chunk) {
        if (chunk == null) return null;
        Generation generation = chunk.getResult();
        if (generation == null || generation.getOutput() == null) return null;
        return generation.getOutput().getText();
    }

    private ChatSession ensureSession(String sessionId, String userId) {
        LambdaQueryWrapper<ChatSession> q = new LambdaQueryWrapper<>();
        q.eq(ChatSession::getSessionId, sessionId).last("LIMIT 1");
        List<ChatSession> list = chatSessionMapper.selectList(q);
        if (!list.isEmpty()) {
            ChatSession s = list.get(0);
            if (!userId.equals(s.getUserId())) {
                throw new SessionAccessDeniedException("无权访问该会话");
            }
            s.setUpdatedAt(LocalDateTime.now());
            chatSessionMapper.updateById(s);
            return s;
        }
        ChatSession s = new ChatSession();
        s.setSessionId(sessionId);
        s.setTitle("新对话 " + sessionId.substring(0, Math.min(6, sessionId.length())));
        s.setUserId(userId);
        s.setCreatedAt(LocalDateTime.now());
        s.setUpdatedAt(LocalDateTime.now());
        chatSessionMapper.insert(s);
        return s;
    }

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
        } catch (Exception e) {
            // 客户端断开后 emitter 已完成，忽略后续推送，避免中断模型流与最终落库
            log.debug("send chunk failed: {}", e.getMessage());
        }
    }

    private void sendError(SseEmitter emitter, String message) {
        try {
            emitter.send(SseEmitter.event().data(
                    objectMapper.writeValueAsString(StreamErrorVO.of(message == null ? "unknown error" : message))));
        } catch (Exception ignore) {
        }
    }

    private String buildSystemPrompt(String ragContext) {
        return "你是一个友好的 AI 旅游助手，可以帮用户规划旅行、查询景点信息、保存行程。\n" +
                "当用户问及具体景点时，可以调用 search_attractions 工具检索知识库；\n" +
                "当用户问天气时，可以调用 get_weather 工具；\n" +
                "当用户明确表示要保存行程时，可以调用 save_trip_plan 工具。\n" +
                "回答要求：直接、简洁、紧扣用户问题；只在回答中给出最终结论，禁止输出工具名称、调用过程、原始 JSON 或无关内容。\n\n" +
                "以下是检索到的相关知识（如有）：\n" + ragContext;
    }

    private record ToolExecutionRecord(String id, String name, String arguments, String result) {
    }

    /**
     * 工具回调装饰器：转发真实调用给框架生成的 ToolCallback 并记录结果，
     * 供本轮结束后写入 chat_message；工具过程不推送给前端，避免污染最终回答。
     */
    @RequiredArgsConstructor
    private final class RecordingToolCallback implements ToolCallback {

        private final ToolCallback delegate;
        private final List<ToolExecutionRecord> records;
        private final String userId;

        @Override
        public ToolDefinition getToolDefinition() {
            return delegate.getToolDefinition();
        }

        @Override
        public ToolMetadata getToolMetadata() {
            return delegate.getToolMetadata();
        }

        @Override
        public String call(String toolInput) {
            return execute(toolInput, () -> delegate.call(toolInput));
        }

        @Override
        public String call(String toolInput, ToolContext toolContext) {
            return execute(toolInput, () -> delegate.call(toolInput, toolContext));
        }

        private String execute(String toolInput, Supplier<String> invocation) {
            String name = delegate.getToolDefinition().name();
            String result = runOnChatExecutor(userId, invocation);
            String id = "call-" + UUID.randomUUID().toString().substring(0, 12);
            records.add(new ToolExecutionRecord(id, name, toolInput == null ? "" : toolInput, result == null ? "" : result));
            return result;
        }

        private String runOnChatExecutor(String currentUserId, Supplier<String> invocation) {
            try {
                if (Thread.currentThread().getName().startsWith("chat-")) {
                    return invokeAsUser(currentUserId, invocation);
                }
                Future<String> future = chatExecutor.submit(() -> invokeAsUser(currentUserId, invocation));
                return future.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("工具执行被中断", e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof RuntimeException re) throw re;
                if (cause instanceof Error err) throw err;
                throw new IllegalStateException("工具执行失败: " + (cause == null ? e.getMessage() : cause.getMessage()), cause);
            }
        }

        /** 工具在异步线程中执行，通过 ThreadLocal 把当前登录用户传给保存行程工具。 */
        private String invokeAsUser(String currentUserId, Supplier<String> invocation) {
            CurrentUser.set(currentUserId);
            try {
                return invocation.get();
            } finally {
                CurrentUser.clear();
            }
        }
    }
}
