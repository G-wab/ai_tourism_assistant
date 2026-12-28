package org.example.traveljavaserver.tool;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.traveljavaserver.entity.TripPlan;
import org.example.traveljavaserver.mapper.TripPlanMapper;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 工具 3：将旅游规划结果保存到数据库，方便用户后续查阅。
 * 实际业务中可发送邮件/导出 PDF，这里演示用持久化。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SaveTripPlanTool implements Tool {

    private final TripPlanMapper tripPlanMapper;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public String name() {
        return "save_trip_plan";
    }

    @Override
    public Map<String, Object> definition() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("type", "function");
        Map<String, Object> fn = new LinkedHashMap<>();
        fn.put("name", name());
        fn.put("description", "当用户明确表示要将行程保存下来时调用，将旅游行程写入数据库。");
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("type", "object");
        Map<String, Object> props = new LinkedHashMap<>();
        Map<String, Object> cityP = new LinkedHashMap<>();
        cityP.put("type", "string");
        cityP.put("description", "目的地城市");
        props.put("city", cityP);
        Map<String, Object> daysP = new LinkedHashMap<>();
        daysP.put("type", "integer");
        daysP.put("description", "天数");
        props.put("days", daysP);
        Map<String, Object> budgetP = new LinkedHashMap<>();
        budgetP.put("type", "number");
        budgetP.put("description", "预算（人民币元）");
        props.put("budget", budgetP);
        Map<String, Object> planP = new LinkedHashMap<>();
        planP.put("type", "string");
        planP.put("description", "完整行程内容（任意描述）");
        props.put("plan", planP);
        params.put("properties", props);
        params.put("required", List.of("city", "days", "budget", "plan"));
        fn.put("parameters", params);
        def.put("function", fn);
        return def;
    }

    /** v3：Spring AI 工具入口（旧链路 execute 委托到本方法）。 */
    @org.springframework.ai.tool.annotation.Tool(name = "save_trip_plan", description = "当用户明确表示要将行程保存下来时调用，将旅游行程写入数据库。")
    public String saveTripPlan(
            @ToolParam(description = "目的地城市") String city,
            @ToolParam(description = "天数") Integer days,
            @ToolParam(description = "预算（人民币元）") Double budget,
            @ToolParam(description = "完整行程内容（任意描述）") String plan) {
        int safeDays = days == null ? 0 : days;
        double safeBudget = budget == null ? 0 : budget;
        String planId = "tp-" + UUID.randomUUID().toString().substring(0, 8);
        TripPlan entity = new TripPlan();
        entity.setPlanId(planId);
        entity.setCity(city);
        entity.setDays(safeDays);
        entity.setBudget(safeBudget);
        entity.setTotalBudget(safeBudget);
        entity.setPlanJson(plan == null ? "" : plan);
        entity.setUserId("guest");
        tripPlanMapper.insert(entity);
        log.info("[Tool:save_trip_plan] saved planId={}, city={}, days={}", planId, city, safeDays);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("planId", planId);
        resp.put("city", city);
        resp.put("days", safeDays);
        resp.put("message", "行程已保存，可在「我的」-「历史记录」中查看");
        try {
            return objectMapper.writeValueAsString(resp);
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    @Override
    public String execute(String arguments) throws Exception {
        JsonNode args = objectMapper.readTree(arguments);
        String city = args.path("city").asText("");
        Integer days = args.path("days").asInt(0);
        Double budget = args.path("budget").asDouble(0);
        String plan = args.path("plan").asText("");
        return saveTripPlan(city, days, budget, plan);
    }

    public List<TripPlan> listRecent(int limit) {
        LambdaQueryWrapper<TripPlan> q = new LambdaQueryWrapper<>();
        q.orderByDesc(TripPlan::getCreatedAt).last("LIMIT " + limit);
        return tripPlanMapper.selectList(q);
    }
}