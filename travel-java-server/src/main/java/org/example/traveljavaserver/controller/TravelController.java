package org.example.traveljavaserver.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.traveljavaserver.dto.ChatRequestDTO;
import org.example.traveljavaserver.dto.TravelRequestDTO;
import org.example.traveljavaserver.entity.ChatSession;
import org.example.traveljavaserver.entity.TripPlan;
import org.example.traveljavaserver.security.AuthUser;
import org.example.traveljavaserver.service.RateLimitService;
import org.example.traveljavaserver.service.TravelService;
import org.example.traveljavaserver.vo.ChatMessageVO;
import org.example.traveljavaserver.vo.Result;
import org.example.traveljavaserver.vo.TravelRecommendVO;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/travel")
@RequiredArgsConstructor
public class TravelController {
    private final TravelService travelService;
    private final RateLimitService rateLimitService;

    @GetMapping("/hello")
    public Result<String> hello() {
        return Result.ok("hello world");
    }

    /**
     * 同步生成行程 + 持久化
     */
    @PostMapping("/recommend")
    public Result<TravelRecommendVO> recommend(@Valid @RequestBody TravelRequestDTO req,
                                               HttpServletRequest request,
                                               @AuthenticationPrincipal AuthUser user) {
        rateLimitService.checkRecommend(user.username(), clientIp(request));
        TravelRecommendVO vo = travelService.recommend(user.username(), req.getCity(), req.getDays(), req.getBudget());
        return Result.ok(vo);
    }

    /**
     * 历史行程列表（Profile.vue 使用）
     */
    @GetMapping("/plans")
    public Result<List<TripPlan>> listPlans(@AuthenticationPrincipal AuthUser user) {
        return Result.ok(travelService.listRecentTrips(user.username(), 20));
    }

    /**
     * 历史行程回看（只读，仅限本人行程；不存在或属于他人统一返回 404）
     */
    @GetMapping("/plans/{planId}")
    public Result<TravelRecommendVO> getPlan(@PathVariable String planId,
                                             @AuthenticationPrincipal AuthUser user) {
        return Result.ok(travelService.getPlanDetail(planId, user.username()));
    }

    /**
     * 会话列表（Chat.vue 使用）
     */
    @GetMapping("/sessions")
    public Result<List<ChatSession>> listSessions(@AuthenticationPrincipal AuthUser user) {
        return Result.ok(travelService.listRecentSessions(user.username(), 20));
    }

    /**
     * 会话历史消息（只读，仅返回 user/assistant 最终文本；他人会话返回 403）
     */
    @GetMapping("/sessions/{sessionId}/messages")
    public Result<List<ChatMessageVO>> listSessionMessages(@PathVariable String sessionId,
                                                           @AuthenticationPrincipal AuthUser user) {
        return Result.ok(travelService.listSessionMessages(sessionId, user.username(), 200));
    }

    /**
     * SSE 流式对话（支持多轮 + Function Calling）
     */
    @PostMapping(value = "/chat", produces = "text/event-stream")
    public SseEmitter chat(@Valid @RequestBody ChatRequestDTO req,
                           @AuthenticationPrincipal AuthUser user) {
        String sid = req.getSessionId();
        if (sid == null || sid.isBlank()) {
            sid = "s-" + UUID.randomUUID().toString().substring(0, 12);
        }
        rateLimitService.checkChat(user.username());
        return travelService.chat(sid, req.getMessage(), user.username());
    }

    /** 本地演示按 remoteAddr 限流；不信任可伪造的 X-Forwarded-For，生产需结合可信网关注入客户端 IP。 */
    private String clientIp(HttpServletRequest request) {
        String ip = request.getRemoteAddr();
        return ip == null || ip.isBlank() ? "unknown" : ip;
    }
}