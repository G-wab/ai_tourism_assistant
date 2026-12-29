package org.example.traveljavaserver.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 阿里云百炼 Embedding 客户端：调用 DashScope 原生接口
 * POST {base-url}/services/embeddings/text-embedding/text-embedding。
 * 该 MaaS 端点不提供 OpenAI 兼容的 /embeddings 路径，因此不使用 Spring AI 的 OpenAI EmbeddingModel。
 */
@Slf4j
@Component
public class DashScopeEmbeddingClient {

    private static final String EMBEDDING_PATH = "/services/embeddings/text-embedding/text-embedding";

    private final String apiKey;
    private final String baseUrl;
    private final String model;
    private final boolean enabled;
    private final Duration timeout;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient httpClient;

    public DashScopeEmbeddingClient(
            @Value("${embedding.api-key:}") String apiKey,
            @Value("${embedding.base-url:https://llm-fpp8erolernmf7lu.cn-beijing.maas.aliyuncs.com/api/v1}") String baseUrl,
            @Value("${embedding.model:qwen3.7-text-embedding}") String model,
            @Value("${embedding.enabled:true}") boolean enabled,
            @Value("${embedding.timeout-seconds:30}") int timeoutSeconds) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        this.model = model;
        this.enabled = enabled;
        this.timeout = Duration.ofSeconds(Math.max(1, timeoutSeconds));
        this.httpClient = HttpClient.newBuilder().connectTimeout(this.timeout).build();
    }

    public boolean isAvailable() {
        return enabled && !apiKey.isBlank() && !baseUrl.isBlank();
    }

    public String getModel() {
        return model;
    }

    public float[] embed(String text) {
        List<float[]> vectors = embedBatch(List.of(text));
        return vectors.get(0);
    }

    public List<float[]> embedBatch(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        if (!isAvailable()) {
            throw new IllegalStateException("Embedding 未启用或未配置 API Key");
        }
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", model);
            ObjectNode input = body.putObject("input");
            ArrayNode textArray = input.putArray("texts");
            for (String t : texts) {
                textArray.add(t == null ? "" : t);
            }
            String json = objectMapper.writeValueAsString(body);

            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + EMBEDDING_PATH))
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Embedding 接口返回 HTTP " + response.statusCode() + ": " + abbreviate(response.body()));
            }
            JsonNode root = objectMapper.readTree(response.body());
            JsonNode embeddings = root.path("output").path("embeddings");
            if (!embeddings.isArray() || embeddings.isEmpty()) {
                throw new IllegalStateException("Embedding 响应缺少 output.embeddings: " + abbreviate(response.body()));
            }
            List<IndexedVector> indexed = new ArrayList<>();
            for (JsonNode item : embeddings) {
                int index = item.path("text_index").asInt(indexed.size());
                JsonNode arr = item.path("embedding");
                float[] vector = new float[arr.size()];
                for (int i = 0; i < arr.size(); i++) {
                    vector[i] = (float) arr.get(i).asDouble();
                }
                indexed.add(new IndexedVector(index, vector));
            }
            indexed.sort(Comparator.comparingInt(IndexedVector::index));
            if (indexed.size() != texts.size()) {
                throw new IllegalStateException("Embedding 返回数量不匹配: 期望 " + texts.size() + "，实际 " + indexed.size());
            }
            List<float[]> result = new ArrayList<>(indexed.size());
            for (IndexedVector v : indexed) {
                result.add(v.vector());
            }
            return result;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Embedding 调用失败: " + e.getMessage(), e);
        }
    }

    private String abbreviate(String s) {
        if (s == null) return "";
        return s.length() <= 300 ? s : s.substring(0, 300) + "...";
    }

    private record IndexedVector(int index, float[] vector) {
    }
}
