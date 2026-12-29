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
 * 工具调用单测：验证三个 @Tool 注解方法的业务可执行性（不经过 LLM）。
 */
@SpringBootTest
@ActiveProfiles("test")
class ToolIntegrationTest {

    @Autowired AttractionSearchTool attractionTool;
    @Autowired WeatherTool weatherTool;
    @Autowired SaveTripPlanTool saveTool;

    @Test
    void searchAttractions_byCity_returnsResults() {
        String result = attractionTool.searchAttractions("北京", null);
        assertNotNull(result);
        assertTrue(result.contains("故宫") || result.contains("长城"),
                "北京应返回知名景点，结果：" + result);
    }

    @Test
    void searchAttractions_byKeyword_filtersResults() {
        String result = attractionTool.searchAttractions("北京", "美食");
        assertNotNull(result);
        assertTrue(result.contains("烤鸭") || result.contains("炸酱面"));
    }

    @Test
    void weather_randomButNotNull() {
        String result = weatherTool.getWeather("上海");
        assertNotNull(result);
        assertTrue(result.contains("上海"));
    }

    @Test
    void saveTripPlan_persistsAndReturnsPlanId() {
        String result = saveTool.saveTripPlan("西安", 3, 2000.0, "3天西安行程含兵马俑、回民街");
        assertNotNull(result);
        assertTrue(result.contains("planId"));
    }
}