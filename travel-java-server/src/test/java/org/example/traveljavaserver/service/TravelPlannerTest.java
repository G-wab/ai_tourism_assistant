package org.example.traveljavaserver.service;

import org.example.traveljavaserver.vo.TravelRecommendVO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 结构化输出校验：模型偶发返回 {"success": true} 或空行程时必须抛出异常，
 * 避免空白结果进入缓存或写入数据库。
 */
class TravelPlannerTest {

    private final TravelPlanner planner = new TravelPlanner(null);

    @Test
    void fillsMissingSummaryFieldsWhenItineraryIsValid() {
        TravelRecommendVO vo = new TravelRecommendVO();
        vo.setSuccess(true);
        vo.setDailyItinerary(List.of(validDay()));

        TravelRecommendVO result = planner.normalizeAndValidate("杭州", 1, 800.0, vo);

        assertEquals("杭州", result.getCity());
        assertEquals(1, result.getDays());
        assertEquals(800.0, result.getTotalBudget());
        assertEquals(1, result.getDailyItinerary().size());
    }

    @Test
    void rejectsEmptyItinerary() {
        TravelRecommendVO vo = new TravelRecommendVO();
        vo.setSuccess(true);

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> planner.normalizeAndValidate("杭州", 1, 800.0, vo));
        assertTrue(ex.getMessage().contains("不完整"));
    }

    @Test
    void rejectsItineraryWithoutSchedule() {
        TravelRecommendVO vo = new TravelRecommendVO();
        vo.setSuccess(true);
        TravelRecommendVO.DailyItinerary day = new TravelRecommendVO.DailyItinerary();
        day.setDay(1);
        vo.setDailyItinerary(List.of(day));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> planner.normalizeAndValidate("杭州", 1, 800.0, vo));
        assertTrue(ex.getMessage().contains("缺少每日安排"));
    }

    private TravelRecommendVO.DailyItinerary validDay() {
        TravelRecommendVO.DailyItinerary day = new TravelRecommendVO.DailyItinerary();
        day.setDay(1);
        day.setMorning(slot("西湖"));
        day.setAfternoon(slot("灵隐寺"));
        day.setEvening(slot("河坊街"));
        return day;
    }

    private TravelRecommendVO.Timeslot slot(String spot) {
        TravelRecommendVO.Timeslot slot = new TravelRecommendVO.Timeslot();
        slot.setSpot(spot);
        slot.setDescription("行程安排");
        return slot;
    }
}
