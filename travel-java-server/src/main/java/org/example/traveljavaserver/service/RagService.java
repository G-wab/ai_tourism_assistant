package org.example.traveljavaserver.service;

import lombok.RequiredArgsConstructor;
import org.example.traveljavaserver.entity.AttractionKb;
import org.example.traveljavaserver.mapper.AttractionKbMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 简易 RAG 检索服务：基于 MyBatis 的关键词模糊匹配。
 * 真实场景可替换为向量数据库（Milvus / Qdrant / PGVector）+ Embedding 检索。
 */
@Service
@RequiredArgsConstructor
public class RagService {

    private final AttractionKbMapper attractionKbMapper;

    @Value("${rag.top-k:3}")
    private int topK;

    @Value("${rag.enabled:true}")
    private boolean enabled;

    /**
     * 根据用户消息检索相关知识。
     * 简化策略：先识别出城市名，再做关键词检索。
     */
    public String buildContext(String userMessage) {
        if (!enabled) return "";
        String city = extractCity(userMessage);
        if (city == null) {
            return "（未识别到目标城市，未检索到额外知识）";
        }
        List<AttractionKb> hits = attractionKbMapper.searchByCityAndKeyword(city, userMessage, topK);
        if (hits.isEmpty()) {
            return "（知识库中未找到与「" + city + "」相关条目）";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("【知识库检索结果 · ").append(city).append("】\n");
        for (AttractionKb a : hits) {
            sb.append("- [").append(a.getCategory()).append("] ")
                    .append(a.getName()).append("（评分 ").append(a.getRating()).append("）\n")
                    .append("  ").append(a.getDescription()).append("\n");
        }
        return sb.toString();
    }

    /**
     * 极简城市识别：从预设城市表里查是否存在。
     * 实际可使用 HanLP / 关键字词典。
     */
    private String extractCity(String text) {
        String[] cities = {"北京", "上海", "广州", "深圳", "成都", "杭州", "西安", "重庆",
                "南京", "武汉", "苏州", "长沙", "天津", "郑州", "济南", "青岛"};
        for (String c : cities) {
            if (text.contains(c)) return c;
        }
        return null;
    }
}