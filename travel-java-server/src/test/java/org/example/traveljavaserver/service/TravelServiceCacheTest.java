package org.example.traveljavaserver.service;

import org.example.traveljavaserver.mapper.TripPlanMapper;
import org.example.traveljavaserver.vo.TravelRecommendVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T5 缓存验收（用内存 Stub 替身替代真实 TravelPlanner，不触发 LLM/网络）：
 * 1) 同参数第二次调用命中缓存：Planner 只调用 1 次、不重复落库、响应 <100ms；
 * 2) 失败结果不进入缓存：下次调用仍会重新请求 Planner。
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TravelServiceCacheTest.StubConfig.class)
class TravelServiceCacheTest {

    @Autowired
    private TravelService travelService;

    @Autowired
    private TripPlanMapper tripPlanMapper;

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private StubPlanner stubPlanner;

    @BeforeEach
    void setUp() {
        clearCache();
        stubPlanner.reset();
        tripPlanMapper.delete(null);
    }

    @AfterEach
    void tearDown() {
        clearCache();
    }

    @Test
    void secondCallWithSameParamsHitsCache() {
        stubPlanner.result = okPlan();

        TravelRecommendVO first = travelService.recommend("alice", "北京", 3, 3000.0);
        long start = System.nanoTime();
        TravelRecommendVO second = travelService.recommend("alice", "北京", 3, 3000.0);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertTrue(Boolean.TRUE.equals(first.getSuccess()));
        assertSame(first, second, "第二次应直接返回缓存对象");
        assertEquals(1, stubPlanner.calls.get(), "第二次命中缓存，不应再调用 Planner");
        assertEquals(1L, tripPlanMapper.selectCount(null), "缓存命中不应重复落库");
        assertTrue(elapsedMs < 100, "缓存命中应 <100ms，实际 " + elapsedMs + "ms");
    }

    @Test
    void failedResultIsNotCached() {
        stubPlanner.failuresLeft.set(1);
        stubPlanner.result = okPlan();

        TravelRecommendVO first = travelService.recommend("bob", "上海", 2, 1500.0);
        assertFalse(Boolean.TRUE.equals(first.getSuccess()));
        assertTrue(first.getError().contains("stub failure"));

        TravelRecommendVO second = travelService.recommend("bob", "上海", 2, 1500.0);
        assertTrue(Boolean.TRUE.equals(second.getSuccess()));

        assertEquals(2, stubPlanner.calls.get(), "失败结果不应被缓存，第二次必须重新调用 Planner");
        assertEquals(1L, tripPlanMapper.selectCount(null), "仅成功结果落库一次");
    }

    private TravelRecommendVO okPlan() {
        TravelRecommendVO vo = new TravelRecommendVO();
        vo.setSuccess(true);
        vo.setCity("北京");
        vo.setDays(3);
        vo.setTotalBudget(3000.0);
        TravelRecommendVO.DailyItinerary day = new TravelRecommendVO.DailyItinerary();
        day.setDay(1);
        TravelRecommendVO.Timeslot morning = new TravelRecommendVO.Timeslot();
        morning.setSpot("故宫");
        day.setMorning(morning);
        vo.setDailyItinerary(List.of(day));
        return vo;
    }

    @Test
    void differentUsersDoNotShareCacheOrPlans() {
        stubPlanner.result = okPlan();

        TravelRecommendVO alice = travelService.recommend("alice", "杭州", 1, 800.0);
        TravelRecommendVO bob = travelService.recommend("bob", "杭州", 1, 800.0);

        assertTrue(Boolean.TRUE.equals(alice.getSuccess()));
        assertTrue(Boolean.TRUE.equals(bob.getSuccess()));
        assertEquals(2, stubPlanner.calls.get(), "不同用户的同参数请求不应共享缓存");
        assertEquals(2L, tripPlanMapper.selectCount(null), "每个用户各自落库一条");
    }

    private void clearCache() {
        Cache cache = cacheManager.getCache("trips");
        if (cache != null) {
            cache.clear();
        }
    }

    @TestConfiguration
    static class StubConfig {
        @Bean
        @Primary
        StubPlanner stubPlanner() {
            return new StubPlanner();
        }
    }

    static class StubPlanner extends TravelPlanner {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger failuresLeft = new AtomicInteger();
        volatile TravelRecommendVO result;

        StubPlanner() {
            super(null);
        }

        @Override
        public TravelRecommendVO plan(String city, Integer days, Double budget) {
            calls.incrementAndGet();
            if (failuresLeft.getAndDecrement() > 0) {
                throw new RuntimeException("stub failure");
            }
            return result;
        }

        void reset() {
            calls.set(0);
            failuresLeft.set(0);
            result = null;
        }
    }
}
