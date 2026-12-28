package org.example.traveljavaserver.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.traveljavaserver.entity.AttractionKb;
import org.example.traveljavaserver.mapper.AttractionKbMapper;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具 1：根据城市与关键词检索景点知识库（RAG 数据源）。
 * 实际业务中可对接 Elasticsearch / 向量数据库，这里演示用 MyBatis 模糊查询。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AttractionSearchTool implements Tool {

    private final AttractionKbMapper attractionKbMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public String name() {
        return "search_attractions";
    }

    @Override
    public Map<String, Object> definition() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("type", "function");

        Map<String, Object> fn = new LinkedHashMap<>();
        fn.put("name", name());
        fn.put("description", "根据城市名与关键词（如'美食'、'历史'、'夜景'等）在景点知识库中检索匹配的景点、餐厅或活动，返回 top-k 条结果。");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("type", "object");
        Map<String, Object> props = new LinkedHashMap<>();
        Map<String, Object> cityP = new LinkedHashMap<>();
        cityP.put("type", "string");
        cityP.put("description", "目标城市，例如：北京、上海、成都");
        props.put("city", cityP);
        Map<String, Object> kwP = new LinkedHashMap<>();
        kwP.put("type", "string");
        kwP.put("description", "搜索关键词，可为空表示返回该城市所有热门条目");
        props.put("keyword", kwP);
        params.put("properties", props);
        List<String> required = List.of("city");
        params.put("required", required);
        fn.put("parameters", params);

        def.put("function", fn);
        return def;
    }

    /** v3：Spring AI 工具入口（ToolRegistry/execute 退役前，旧链路仍委托到本方法）。 */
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

    @Override
    public String execute(String arguments) throws Exception {
        JsonNode args = objectMapper.readTree(arguments);
        String city = args.path("city").asText("");
        String keyword = args.path("keyword").asText("");
        return searchAttractions(city, keyword);
    }
}