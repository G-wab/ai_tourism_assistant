package org.example.traveljavaserver.utils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.Getter;
import okhttp3.*;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * LLM 工具类，封装：
 * 1. 同步对话（非流式）
 * 2. 流式对话（SSE）
 * 3. Function Calling（工具调用循环由上层 TravelService 控制）
 *
 * @deprecated v3 起同步行程生成改用 Spring AI ChatClient（{@code TravelPlanner}）；
 *             本类仅保留给 T3 尚未迁移的 legacy /chat 流式链路，同时保作用于协议层对比。
 */
@Deprecated
@Getter
public class LLMutils {
    private final String apiKey;
    private final String baseUrl;
    private final String model;
    private final int timeoutSeconds;
    private final OkHttpClient client;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public LLMutils(String apiKey, String baseUrl, String model) {
        this(apiKey, baseUrl, model, 300);
    }

    /**
     * @param timeoutSeconds 读取超时：非流式调用需覆盖大模型完整生成耗时；
     *                       流式调用下该值是「两次数据到达之间」的最大间隔
     */
    public LLMutils(String apiKey, String baseUrl, String model, int timeoutSeconds) {
        this.apiKey = apiKey;
        this.baseUrl = baseUrl;
        this.model = model;
        this.timeoutSeconds = timeoutSeconds;
        this.client = new OkHttpClient.Builder()
                .connectTimeout(60, TimeUnit.SECONDS)
                .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .build();
    }

    // -------------------- 同步调用 --------------------

    public String chat(String systemPrompt, String userPrompt) {
        String requestBody = buildRequestBody(systemPrompt, List.of(Map.of("role", "user", "content", userPrompt)),
                null, false);
        Request request = baseRequest(requestBody).build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("LLM调用异常：" + response.code());
            }
            return extractContent(Objects.requireNonNull(response.body()).string());
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private String extractContent(String responseBody) throws IOException {
        JsonNode root = objectMapper.readTree(responseBody);
        JsonNode choices = root.path("choices");
        if (choices.isArray() && !choices.isEmpty()) {
            return choices.get(0).path("message").path("content").asText();
        }
        return "";
    }

    // -------------------- 流式调用 --------------------

    /**
     * 流式对话，支持多轮消息历史 + Function Calling 工具列表
     *
     * @param messages    完整消息列表（已包含 system/user/assistant/tool）
     * @param tools       Function Calling 工具定义（可为 null）
     * @param onChunk     每段增量内容回调（含 tool_calls 增量时也会回调）
     */
    public void chatStream(List<Map<String, Object>> messages,
                           List<Map<String, Object>> tools,
                           Consumer<JsonNode> onChunk) throws IOException {
        String requestBody = buildRequestBody(null, messages, tools, true);
        Request request = baseRequest(requestBody)
                .addHeader("Accept", "text/event-stream")
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("LLM调用异常：" + response.code());
            }
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(Objects.requireNonNull(response.body()).byteStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("data: ")) {
                        String data = line.substring(6);
                        if ("[DONE]".equals(data)) break;
                        try {
                            JsonNode root = objectMapper.readTree(data);
                            JsonNode choice = root.path("choices").path(0);
                            if (onChunk != null) onChunk.accept(choice);
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
        }
    }

    /**
     * 兼容旧调用：单轮 system + user 的流式
     */
    public String chatStream(String systemPrompt, String userPrompt, Consumer<String> callback) throws IOException {
        List<Map<String, Object>> msgs = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            msgs.add(Map.of("role", "system", "content", systemPrompt));
        }
        msgs.add(Map.of("role", "user", "content", userPrompt));

        StringBuilder full = new StringBuilder();
        StringBuilder toolCallsJson = new StringBuilder(); // 累积 tool_calls
        chatStream(msgs, null, choice -> {
            JsonNode delta = choice.path("delta");
            String content = delta.path("content").asText("");
            if (!content.isEmpty()) {
                full.append(content);
                if (callback != null) callback.accept(content);
            }
            // 同步累积 tool_calls（流式返回时是分片的）
            JsonNode tc = delta.path("tool_calls");
            if (!tc.isMissingNode() && tc.isArray() && tc.size() > 0) {
                for (JsonNode call : tc) {
                    int index = call.path("index").asInt(0);
                    // 简化处理：直接序列化到字符串（按 OpenAI 协议累积）
                    toolCallsJson.append(call.toString());
                }
            }
        });
        return full.toString();
    }

    // -------------------- 请求构造 --------------------

    private Request.Builder baseRequest(String body) {
        return new Request.Builder()
                .url(baseUrl + "/chat/completions")
                .addHeader("Content-Type", "application/json")
                .addHeader("Authorization", "Bearer " + apiKey)
                .post(RequestBody.create(body, MediaType.parse("application/json; charset=utf-8")));
    }

    /**
     * 使用 Jackson 构造请求体（替代手写 StringBuilder，避免转义错误）
     */
    public String buildRequestBody(String systemPrompt,
                                   List<Map<String, Object>> messages,
                                   List<Map<String, Object>> tools,
                                   Boolean stream) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", model);
        root.put("stream", stream);
        root.put("temperature", 0.7);

        ArrayNode msgArr = root.putArray("messages");
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            msgArr.addObject().put("role", "system").put("content", systemPrompt);
        }
        if (messages != null) {
            for (Map<String, Object> m : messages) {
                ObjectNode n = msgArr.addObject();
                n.put("role", String.valueOf(m.get("role")));
                if (m.get("content") != null) {
                    n.put("content", String.valueOf(m.get("content")));
                }
                if (m.get("tool_call_id") != null) {
                    n.put("tool_call_id", String.valueOf(m.get("tool_call_id")));
                }
                if (m.get("name") != null) {
                    n.put("name", String.valueOf(m.get("name")));
                }
                if (m.get("tool_calls") != null) {
                    JsonNode tc = objectMapper.valueToTree(m.get("tool_calls"));
                    n.set("tool_calls", tc);
                }
            }
        }
        if (tools != null && !tools.isEmpty()) {
            ArrayNode tArr = root.putArray("tools");
            for (Map<String, Object> tool : tools) {
                tArr.add(objectMapper.valueToTree(tool));
            }
        }
        try {
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            throw new RuntimeException("LLM 请求体序列化失败", e);
        }
    }

    /**
     * 兼容旧接口：单条 system + user
     */
    public String buildRequestBody(String systemPrompt, String userPrompt, Boolean stream) {
        return buildRequestBody(systemPrompt,
                List.of(Map.of("role", "user", "content", userPrompt)),
                null, stream);
    }

    /**
     * 兼容旧接口的 JSON 转义（保留以防外部依赖）
     */
    private String escapeJson(String text) {
        if (text == null) return "";
        return text.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
}