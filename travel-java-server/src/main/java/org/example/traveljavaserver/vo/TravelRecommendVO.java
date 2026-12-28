package org.example.traveljavaserver.vo;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * 行程规划结果。
 * 大模型输出的字段名偶发偏离提示词，因此统一忽略未知字段，避免整个结果反序列化失败。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class TravelRecommendVO {
    private Boolean success;
    private String city;
    private Integer days;
    private Double totalBudget;
    private List<DailyItinerary> dailyItinerary;
    private BudgetBreakdown budgetBreakdown;
    private List<String> tips;
    private List<String> warnings;
    private String error;
    private String rawResponse;

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class DailyItinerary {
        private Integer day;
        private String date;
        private Timeslot morning;
        private Timeslot afternoon;
        private Timeslot evening;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Timeslot {
        private String spot;
        private String duration;
        private String transportation;
        private String description;
        private String ticket;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class BudgetBreakdown {
        private Double accommodation;
        private Double food;
        private Double transportation;
        private Double tickets;
        private Double other;

    }

}
