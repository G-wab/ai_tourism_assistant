package org.example.traveljavaserver;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.example.traveljavaserver.common.SessionAccessDeniedException;
import org.example.traveljavaserver.entity.ChatSession;
import org.example.traveljavaserver.entity.TripPlan;
import org.example.traveljavaserver.mapper.ChatSessionMapper;
import org.example.traveljavaserver.mapper.TripPlanMapper;
import org.example.traveljavaserver.security.CurrentUser;
import org.example.traveljavaserver.service.ChatStreamService;
import org.example.traveljavaserver.service.TravelService;
import org.example.traveljavaserver.tool.SaveTripPlanTool;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 认证用户与业务隔离：工具保存的行程归属当前用户；用户只能查询自己的行程；
 * 其他用户不能使用同一 sessionId 访问会话。
 */
@SpringBootTest
@ActiveProfiles("test")
class UserIsolationTest {

    @Autowired
    private SaveTripPlanTool saveTripPlanTool;

    @Autowired
    private TravelService travelService;

    @Autowired
    private TripPlanMapper tripPlanMapper;

    @Autowired
    private ChatSessionMapper chatSessionMapper;

    @Autowired
    private ChatStreamService chatStreamService;

    @Test
    void toolSavedPlanBelongsToCurrentUserAndListsAreIsolated() {
        String alice = "iso-alice-" + UUID.randomUUID().toString().substring(0, 6);
        String bob = "iso-bob-" + UUID.randomUUID().toString().substring(0, 6);
        try {
            CurrentUser.set(alice);
            String result = saveTripPlanTool.saveTripPlan("杭州", 1, 800.0, "隔离测试行程");
            assertTrue(result.contains("planId"));
        } finally {
            CurrentUser.clear();
        }

        TripPlan saved = tripPlanMapper.selectOne(new LambdaQueryWrapper<TripPlan>()
                .eq(TripPlan::getUserId, alice).last("LIMIT 1"));
        assertNotNull(saved);
        assertEquals("杭州", saved.getCity());

        assertTrue(travelService.listRecentTrips(alice, 20).stream()
                .anyMatch(p -> saved.getPlanId().equals(p.getPlanId())));
        assertTrue(travelService.listRecentTrips(bob, 20).isEmpty());

        tripPlanMapper.delete(new LambdaQueryWrapper<TripPlan>().eq(TripPlan::getUserId, alice));
    }

    @Test
    void rejectsAccessingAnotherUsersSession() {
        String sessionId = "iso-session-" + UUID.randomUUID();
        ChatSession session = new ChatSession();
        session.setSessionId(sessionId);
        session.setTitle("隔离测试会话");
        session.setUserId("iso-owner");
        session.setCreatedAt(LocalDateTime.now());
        session.setUpdatedAt(LocalDateTime.now());
        chatSessionMapper.insert(session);
        try {
            assertDoesNotThrow(() -> chatStreamService.verifySessionOwnership(sessionId, "iso-owner"));
            assertThrows(SessionAccessDeniedException.class,
                    () -> chatStreamService.verifySessionOwnership(sessionId, "iso-intruder"));
        } finally {
            chatSessionMapper.deleteById(session.getId());
        }
    }
}
