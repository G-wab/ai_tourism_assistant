package org.example.traveljavaserver;

import org.example.traveljavaserver.tool.AttractionSearchTool;
import org.example.traveljavaserver.tool.SaveTripPlanTool;
import org.example.traveljavaserver.tool.WeatherTool;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 工具调用单测：演示 Function Calling 三个核心工具的可执行性。
 * 真实项目应使用 @MockBean 隔离 LLM 依赖。
 */
@SpringBootTest
@ActiveProfiles("test")
class ToolIntegrationTest {

    @Autowired AttractionSearchTool attractionTool;
    @Autowired WeatherTool weatherTool;
    @Autowired SaveTripPlanTool saveTool;

    @Test
    void searchAttractions_byCity_returnsResults() throws Exception {
        String result = attractionTool.execute("{\"city\":\"北京\"}");
        assertNotNull(result);
        assertTrue(result.contains("故宫") || result.contains("长城"),
                "北京应返回知名景点，结果：" + result);
    }

    @Test
    void searchAttractions_byKeyword_filtersResults() throws Exception {
        String result = attractionTool.execute("{\"city\":\"北京\",\"keyword\":\"美食\"}");
        assertNotNull(result);
        assertTrue(result.contains("烤鸭") || result.contains("炸酱面"));
    }

    @Test
    void weather_randomButNotNull() throws Exception {
        String result = weatherTool.execute("{\"city\":\"上海\"}");
        assertNotNull(result);
        assertTrue(result.contains("上海"));
    }

    @Test
    void saveTripPlan_persistsAndReturnsPlanId() throws Exception {
        String args = "{\"city\":\"西安\",\"days\":3,\"budget\":2000,\"plan\":\"3天西安行程含兵马俑、回民街\"}";
        String result = saveTool.execute(args);
        assertNotNull(result);
        assertTrue(result.contains("planId"));
    }
}