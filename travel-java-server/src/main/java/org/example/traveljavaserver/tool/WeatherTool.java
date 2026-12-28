package org.example.traveljavaserver.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 工具 2：模拟天气查询（演示用）。
 * 真实场景可对接高德/心知/和风天气 API。
 */
@Slf4j
@Component
public class WeatherTool implements Tool {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Random random = new Random();

    @Override
    public String name() {
        return "get_weather";
    }

    @Override
    public Map<String, Object> definition() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("type", "function");
        Map<String, Object> fn = new LinkedHashMap<>();
        fn.put("name", name());
        fn.put("description", "查询指定城市的天气信息，返回温度、天气描述与出行建议。");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("type", "object");
        Map<String, Object> props = new LinkedHashMap<>();
        Map<String, Object> cityP = new LinkedHashMap<>();
        cityP.put("type", "string");
        cityP.put("description", "城市名");
        props.put("city", cityP);
        params.put("properties", props);
        params.put("required", List.of("city"));
        fn.put("parameters", params);
        def.put("function", fn);
        return def;
    }

    /** v3：Spring AI 工具入口（旧链路 execute 委托到本方法）。 */
    @org.springframework.ai.tool.annotation.Tool(name = "get_weather", description = "查询指定城市的天气信息，返回温度、天气描述与出行建议。")
    public String getWeather(@ToolParam(description = "城市名") String city) {
        // 简单的"伪天气"
        String[] weathers = {"晴", "多云", "阴", "小雨", "雷阵雨"};
        String desc = weathers[random.nextInt(weathers.length)];
        int temp = 10 + random.nextInt(25);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("city", city);
        result.put("date", LocalDate.now().toString());
        result.put("weather", desc);
        result.put("temperature_c", temp);
        result.put("advice", temp >= 25 ? "注意防晒，多喝水" : temp <= 12 ? "气温偏低，建议加件外套" : "天气适宜");
        log.info("[Tool:get_weather] city={}, temp={}, desc={}", city, temp, desc);
        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    @Override
    public String execute(String arguments) throws Exception {
        JsonNode args = objectMapper.readTree(arguments);
        String city = args.path("city").asText("");
        return getWeather(city);
    }
}