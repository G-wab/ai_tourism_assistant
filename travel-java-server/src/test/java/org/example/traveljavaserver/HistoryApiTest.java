package org.example.traveljavaserver;

import org.example.traveljavaserver.entity.ChatMessage;
import org.example.traveljavaserver.entity.ChatSession;
import org.example.traveljavaserver.entity.TripPlan;
import org.example.traveljavaserver.mapper.ChatMessageMapper;
import org.example.traveljavaserver.mapper.ChatSessionMapper;
import org.example.traveljavaserver.mapper.TripPlanMapper;
import org.example.traveljavaserver.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 历史回看接口契约：会话消息与行程详情都需要登录、只允许本人访问，
 * 且他人资源不泄漏存在性（会话 403，行程统一 404）。
 */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
class HistoryApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private ChatSessionMapper chatSessionMapper;

    @Autowired
    private ChatMessageMapper chatMessageMapper;

    @Autowired
    private TripPlanMapper tripPlanMapper;

    private String sessionId;
    private String planId;
    private Long sessionRowId;
    private Long planRowId;
    private String aliceToken;
    private String bobToken;

    @BeforeEach
    void setUp() {
        sessionId = "api-history-" + UUID.randomUUID();
        planId = "api-plan-" + UUID.randomUUID().toString().substring(0, 8);
        aliceToken = jwtService.generateToken(1L, "api-alice", "USER");
        bobToken = jwtService.generateToken(2L, "api-bob", "USER");

        ChatSession session = new ChatSession();
        session.setSessionId(sessionId);
        session.setTitle("接口测试会话");
        session.setUserId("api-alice");
        session.setCreatedAt(LocalDateTime.now());
        session.setUpdatedAt(LocalDateTime.now());
        chatSessionMapper.insert(session);
        sessionRowId = session.getId();

        LocalDateTime base = LocalDateTime.now().minusSeconds(30);
        insertMessage("user", "北京有什么好玩的", null, base);
        insertMessage("assistant", "", "[{\"id\":\"call_1\",\"type\":\"function\"}]", base.plusSeconds(1));
        insertMessage("tool", "{\"name\":\"故宫博物院\"}", null, base.plusSeconds(2));
        insertMessage("assistant", "推荐故宫博物院和八达岭长城", null, base.plusSeconds(3));

        TripPlan plan = new TripPlan();
        plan.setPlanId(planId);
        plan.setCity("杭州");
        plan.setDays(1);
        plan.setBudget(800.0);
        plan.setTotalBudget(780.0);
        plan.setPlanJson("{\"success\":true,\"city\":\"杭州\",\"days\":1,\"totalBudget\":780.0," +
                "\"dailyItinerary\":[{\"day\":1,\"morning\":{\"spot\":\"西湖\"}}],\"tips\":[\"带伞\"]}");
        plan.setUserId("api-alice");
        plan.setCreatedAt(LocalDateTime.now());
        tripPlanMapper.insert(plan);
        planRowId = plan.getId();
    }

    @AfterEach
    void tearDown() {
        chatMessageMapper.delete(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getSessionId, sessionId));
        chatSessionMapper.deleteById(sessionRowId);
        tripPlanMapper.deleteById(planRowId);
    }

    @Test
    void sessionMessagesRequireAuthOwnershipAndHideToolRecords() throws Exception {
        mockMvc.perform(get("/api/travel/sessions/{sessionId}/messages", sessionId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        mockMvc.perform(get("/api/travel/sessions/{sessionId}/messages", sessionId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        mockMvc.perform(get("/api/travel/sessions/{sessionId}/messages", sessionId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].role").value("user"))
                .andExpect(jsonPath("$.data[0].content").value("北京有什么好玩的"))
                .andExpect(jsonPath("$.data[1].role").value("assistant"))
                .andExpect(jsonPath("$.data[1].content").value("推荐故宫博物院和八达岭长城"));
    }

    @Test
    void planDetailRequiresAuthAndReturns404ForOthersPlans() throws Exception {
        mockMvc.perform(get("/api/travel/plans/{planId}", planId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        mockMvc.perform(get("/api/travel/plans/{planId}", planId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));

        mockMvc.perform(get("/api/travel/plans/{planId}", planId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.city").value("杭州"))
                .andExpect(jsonPath("$.data.days").value(1))
                .andExpect(jsonPath("$.data.dailyItinerary[0].morning.spot").value("西湖"))
                .andExpect(jsonPath("$.data.tips[0]").value("带伞"));

        mockMvc.perform(get("/api/travel/plans/{planId}", "api-plan-missing")
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
    }

    private void insertMessage(String role, String content, String toolCalls, LocalDateTime createdAt) {
        ChatMessage m = new ChatMessage();
        m.setSessionId(sessionId);
        m.setRole(role);
        m.setContent(content);
        m.setToolCalls(toolCalls);
        m.setCreatedAt(createdAt);
        chatMessageMapper.insert(m);
    }
}
