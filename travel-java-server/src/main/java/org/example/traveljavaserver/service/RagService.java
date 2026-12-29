package org.example.traveljavaserver.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.traveljavaserver.entity.AttractionKb;
import org.example.traveljavaserver.mapper.AttractionKbMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 混合 RAG 检索服务：关键词召回 + 向量召回，通过 RRF 融合后取 top-k 拼接上下文。
 * 向量由阿里云百炼 qwen3.7-text-embedding 生成并存储于 attraction_kb.embedding 列。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RagService {

    private static final int RECALL_LIMIT = 10;
    private static final int RRF_K = 60;

    private final AttractionKbMapper attractionKbMapper;
    private final DashScopeEmbeddingClient embeddingClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${rag.top-k:3}")
    private int topK;

    @Value("${rag.enabled:true}")
    private boolean enabled;

    /**
     * 检索知识并拼装为可注入 system prompt 的上下文文本。
     */
    public String buildContext(String userMessage) {
        if (!enabled) return "";
        List<AttractionKb> fused = hybridHits(userMessage);
        if (fused.isEmpty()) {
            return "（知识库中未找到与用户问题相关的条目）";
        }
        String city = extractCity(userMessage);
        StringBuilder sb = new StringBuilder();
        sb.append("【知识库检索结果 · ").append(city == null ? "综合" : city).append("】\n");
        for (AttractionKb a : fused) {
            sb.append("- [").append(a.getCategory()).append("] ")
                    .append(a.getName()).append("（评分 ").append(a.getRating()).append("）\n")
                    .append("  ").append(a.getDescription()).append("\n");
        }
        return sb.toString();
    }

    /**
     * 混合召回：两路各取前 10，RRF 融合后取 top-k。
     */
    public List<AttractionKb> hybridHits(String userMessage) {
        List<AttractionKb> kwHits = keywordHits(userMessage, RECALL_LIMIT);
        List<AttractionKb> vecHits = vectorHits(userMessage, RECALL_LIMIT);
        List<AttractionKb> fused = rrfMerge(kwHits, vecHits);
        if (topK <= 0) {
            return fused;
        }
        return new ArrayList<>(fused.subList(0, Math.min(topK, fused.size())));
    }

    /**
     * 关键词路：提取城市与核心关键词后做 LIKE 检索。
     */
    public List<AttractionKb> keywordHits(String userMessage, int limit) {
        if (userMessage == null || userMessage.isBlank()) {
            return List.of();
        }
        String city = extractCity(userMessage);
        String keyword = extractKeyword(userMessage, city);
        if (keyword.isEmpty()) {
            return List.of();
        }
        if (city != null) {
            return attractionKbMapper.searchByCityAndKeyword(city, keyword, limit);
        }
        return attractionKbMapper.searchByKeyword(keyword, limit);
    }

    /**
     * 向量路：对用户问题做 Embedding，与全表向量计算余弦相似度后取 top-limit。
     * 未配置或调用失败时降级为空列表，由关键词路兜底。
     */
    public List<AttractionKb> vectorHits(String userMessage, int limit) {
        if (!embeddingClient.isAvailable()) {
            return List.of();
        }
        try {
            float[] queryVector = embeddingClient.embed(userMessage);
            LambdaQueryWrapper<AttractionKb> q = new LambdaQueryWrapper<>();
            q.isNotNull(AttractionKb::getEmbedding);
            List<AttractionKb> all = attractionKbMapper.selectList(q);
            if (all.isEmpty()) {
                return List.of();
            }
            List<Scored> scored = new ArrayList<>();
            for (AttractionKb a : all) {
                float[] vector = objectMapper.readValue(a.getEmbedding(), float[].class);
                scored.add(new Scored(a, cosine(queryVector, vector)));
            }
            scored.sort(Comparator.comparingDouble(Scored::score).reversed());
            List<AttractionKb> result = new ArrayList<>();
            for (int i = 0; i < Math.min(limit, scored.size()); i++) {
                result.add(scored.get(i).item());
            }
            return result;
        } catch (Exception e) {
            log.warn("[rag] 向量召回失败，已降级为关键词路: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * Reciprocal Rank Fusion：只用排名不用原始分数，避免关键词与余弦相似度量纲不一致。
     */
    List<AttractionKb> rrfMerge(List<AttractionKb> keywordHits, List<AttractionKb> vectorHits) {
        Map<Long, Double> scores = new LinkedHashMap<>();
        Map<Long, AttractionKb> byId = new LinkedHashMap<>();
        addScores(keywordHits, scores, byId);
        addScores(vectorHits, scores, byId);
        return scores.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .map(e -> byId.get(e.getKey()))
                .toList();
    }

    private void addScores(List<AttractionKb> hits, Map<Long, Double> scores, Map<Long, AttractionKb> byId) {
        if (hits == null) return;
        for (int i = 0; i < hits.size(); i++) {
            AttractionKb item = hits.get(i);
            if (item == null || item.getId() == null) continue;
            scores.merge(item.getId(), 1.0 / (RRF_K + i + 1), Double::sum);
            byId.putIfAbsent(item.getId(), item);
        }
    }

    private double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0;
        }
        double dot = 0, normA = 0, normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        if (normA == 0 || normB == 0) return 0;
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    /**
     * 从用户消息里提取用于关键词 LIKE 的核心词：去掉城市、疑问词和语气词。
     */
    String extractKeyword(String userMessage, String city) {
        if (userMessage == null) return "";
        String kw = userMessage;
        if (city != null) {
            kw = kw.replace(city, "");
        }
        String[] stopWords = {
                "有哪些", "有什么", "推荐一下", "推荐", "适合", "地方", "帮我", "请问", "介绍一下",
                "介绍", "我想", "看看", "查询", "查一下", "一下", "一些", "什么", "哪里", "怎么",
                "可以", "有没有", "好吃的", "好去处", "哪家好", "打卡", "吗", "呢", "啊", "的", "了",
                "吧", "？", "?", "！", "!", "，", ",", "。", ".", "、", " ", "\t", "\n"
        };
        for (String stop : stopWords) {
            kw = kw.replace(stop, "");
        }
        kw = kw.trim();
        return kw.length() > 30 ? kw.substring(0, 30) : kw;
    }

    /**
     * 极简城市识别：从预设城市表里查是否存在。
     */
    String extractCity(String text) {
        if (text == null) return null;
        String[] cities = {"北京", "上海", "广州", "深圳", "成都", "杭州", "西安", "重庆",
                "南京", "武汉", "苏州", "长沙", "天津", "郑州", "济南", "青岛"};
        for (String c : cities) {
            if (text.contains(c)) return c;
        }
        return null;
    }

    private record Scored(AttractionKb item, double score) {
    }
}
