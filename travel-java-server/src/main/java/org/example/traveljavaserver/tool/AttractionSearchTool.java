package org.example.traveljavaserver.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.traveljavaserver.entity.AttractionKb;
import org.example.traveljavaserver.mapper.AttractionKbMapper;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 工具 1：根据城市与关键词检索景点知识库（RAG 数据源）。
 * 实际业务中可对接 Elasticsearch / 向量数据库，这里演示用 MyBatis 模糊查询。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AttractionSearchTool {

    private final AttractionKbMapper attractionKbMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @org.springframework.ai.tool.annotation.Tool(name = "search_attractions",
            description = "根据城市名与关键词（如'美食'、'历史'、'夜景'等）在景点知识库中检索匹配的景点、餐厅或活动，返回 top-k 条结果。")
    public String searchAttractions(
            @ToolParam(description = "目标城市，例如：北京、上海、成都") String city,
            @ToolParam(description = "搜索关键词，可为空表示返回该城市所有热门条目", required = false) String keyword) {
        List<AttractionKb> results;
        if (keyword == null || keyword.isEmpty()) {
            results = attractionKbMapper.listByCity(city, 5);
        } else {
            results = attractionKbMapper.searchByCityAndKeyword(city, keyword, 5);
        }
        log.info("[Tool:search_attractions] city={}, keyword={}, hits={}", city, keyword, results.size());

        try {
            return objectMapper.writeValueAsString(results);
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

}
