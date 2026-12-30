package org.example.traveljavaserver;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.example.traveljavaserver.common.ResourceNotFoundException;
import org.example.traveljavaserver.common.SessionAccessDeniedException;
import org.example.traveljavaserver.entity.ChatMessage;
import org.example.traveljavaserver.entity.ChatSession;
import org.example.traveljavaserver.entity.TripPlan;
import org.example.traveljavaserver.mapper.ChatMessageMapper;
import org.example.traveljavaserver.mapper.ChatSessionMapper;
import org.example.traveljavaserver.mapper.TripPlanMapper;
import org.example.traveljavaserver.security.CurrentUser;
import org.example.traveljavaserver.service.ChatStreamService;
import org.example.traveljavaserver.service.TravelService;
import org.example.traveljavaserver.tool.SaveTripPlanTool;
import org.example.traveljavaserver.vo.ChatMessageVO;
import org.example.traveljavaserver.vo.TravelRecommendVO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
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
    private ChatMessageMapper chatMessageMapper;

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

    @Test
    void sessionHistoryOnlyReturnsOwnTextMessagesAndRejectsIntruders() {
        String sessionId = "iso-history-" + UUID.randomUUID();
        String owner = "iso-history-owner";
        ChatSession session = newSession(sessionId, owner);
        chatSessionMapper.insert(session);
        LocalDateTime base = LocalDateTime.now().minusSeconds(30);
        insertMessage(sessionId, "user", "北京有什么好玩的", null, null, base);
        // 中间轮 assistant(tool_calls) 内容为空，属于模型内部上下文，不应展示给用户
        insertMessage(sessionId, "assistant", "", null, null, base.plusSeconds(1));
        insertMessage(sessionId, "assistant", "", null, "[{\"id\":\"call_1\",\"type\":\"function\"}]", base.plusSeconds(1));
        insertMessage(sessionId, "tool", "{\"name\":\"故宫博物院\"}", "search_attractions", "call_1", base.plusSeconds(2));
        insertMessage(sessionId, "assistant", "推荐故宫博物院和八达岭长城", null, null, base.plusSeconds(3));
        try {
            List<ChatMessageVO> messages = travelService.listSessionMessages(sessionId, owner, 200);

            assertEquals(2, messages.size(), "只应返回 user 与 assistant 最终文本");
            assertEquals("user", messages.get(0).getRole());
            assertEquals("北京有什么好玩的", messages.get(0).getContent());
            assertEquals("assistant", messages.get(1).getRole());
            assertEquals("推荐故宫博物院和八达岭长城", messages.get(1).getContent());
            assertNotNull(messages.get(0).getCreatedAt());

            assertThrows(SessionAccessDeniedException.class,
                    () -> travelService.listSessionMessages(sessionId, "iso-history-intruder", 200));
            assertTrue(travelService.listSessionMessages("iso-history-unknown-" + UUID.randomUUID(), owner, 200).isEmpty(),
                    "尚未落库的客户端 sessionId 应返回空列表");
        } finally {
            chatMessageMapper.delete(new LambdaQueryWrapper<ChatMessage>().eq(ChatMessage::getSessionId, sessionId));
            chatSessionMapper.deleteById(session.getId());
        }
    }

    @Test
    void planDetailIsOwnerScopedAndDoesNotLeakExistence() {
        String planId = "iso-plan-" + UUID.randomUUID().toString().substring(0, 8);
        String owner = "iso-plan-owner";
        TripPlan plan = new TripPlan();
        plan.setPlanId(planId);
        plan.setCity("杭州");
        plan.setDays(1);
        plan.setBudget(800.0);
        plan.setTotalBudget(780.0);
        plan.setPlanJson("{\"success\":true,\"city\":\"杭州\",\"days\":1,\"totalBudget\":780.0," +
                "\"dailyItinerary\":[{\"day\":1,\"morning\":{\"spot\":\"西湖\"}}],\"tips\":[\"带伞\"]}");
        plan.setUserId(owner);
        plan.setCreatedAt(LocalDateTime.now());
        tripPlanMapper.insert(plan);
        try {
            TravelRecommendVO detail = travelService.getPlanDetail(planId, owner);
            assertEquals("杭州", detail.getCity());
            assertEquals(1, detail.getDailyItinerary().size());
            assertEquals("西湖", detail.getDailyItinerary().get(0).getMorning().getSpot());

            // 他人访问与不存在的 planId 一样返回 404 语义，不泄漏“该行程存在但属于别人”
            assertThrows(ResourceNotFoundException.class, () -> travelService.getPlanDetail(planId, "iso-plan-intruder"));
            assertThrows(ResourceNotFoundException.class,
                    () -> travelService.getPlanDetail("iso-plan-missing-" + UUID.randomUUID(), owner));
        } finally {
            tripPlanMapper.deleteById(plan.getId());
        }
    }

    private ChatSession newSession(String sessionId, String userId) {
        ChatSession session = new ChatSession();
        session.setSessionId(sessionId);
        session.setTitle("隔离测试会话");
        session.setUserId(userId);
        session.setCreatedAt(LocalDateTime.now());
        session.setUpdatedAt(LocalDateTime.now());
        return session;
    }

    private void insertMessage(String sessionId, String role, String content,
                               String toolName, String toolCalls, LocalDateTime createdAt) {
        ChatMessage m = new ChatMessage();
        m.setSessionId(sessionId);
        m.setRole(role);
        m.setContent(content);
        m.setToolName(toolName);
        m.setToolCalls(toolCalls);
        m.setCreatedAt(createdAt);
        chatMessageMapper.insert(m);
    }
}
