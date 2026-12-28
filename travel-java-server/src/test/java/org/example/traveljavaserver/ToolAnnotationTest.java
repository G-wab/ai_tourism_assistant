package org.example.traveljavaserver;

import org.example.traveljavaserver.tool.AttractionSearchTool;
import org.example.traveljavaserver.tool.SaveTripPlanTool;
import org.example.traveljavaserver.tool.WeatherTool;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * T2 证据：三个工具已使用 Spring AI @Tool 注解，可被框架反射发现为工具回调。
 */
@SpringBootTest
@ActiveProfiles("test")
class ToolAnnotationTest {

    @Autowired
    private AttractionSearchTool attractionSearchTool;

    @Autowired
    private WeatherTool weatherTool;

    @Autowired
    private SaveTripPlanTool saveTripPlanTool;

    @Test
    void springAiDiscoversThreeAnnotatedTools() {
        ToolCallback[] callbacks = MethodToolCallbackProvider.builder()
                .toolObjects(attractionSearchTool, weatherTool, saveTripPlanTool)
                .build()
                .getToolCallbacks();

        Set<String> names = Arrays.stream(callbacks)
                .map(cb -> cb.getToolDefinition().name())
                .collect(Collectors.toSet());

        assertEquals(Set.of("search_attractions", "get_weather", "save_trip_plan"), names);
    }
}
