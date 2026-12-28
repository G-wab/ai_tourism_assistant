package org.example.traveljavaserver.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.traveljavaserver.dto.ChatRequestDTO;
import org.example.traveljavaserver.dto.TravelRequestDTO;
import org.example.traveljavaserver.entity.ChatSession;
import org.example.traveljavaserver.entity.TripPlan;
import org.example.traveljavaserver.service.TravelService;
import org.example.traveljavaserver.vo.Result;
import org.example.traveljavaserver.vo.TravelRecommendVO;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/travel")
@RequiredArgsConstructor
public class TravelController {
    private final TravelService travelService;

    @GetMapping("/hello")
    public Result<String> hello() {
        return Result.ok("hello world");
    }

    /**
     * 同步生成行程 + 持久化
     */
    @PostMapping("/recommend")
    public Result<TravelRecommendVO> recommend(@Valid @RequestBody TravelRequestDTO req) {
        TravelRecommendVO vo = travelService.recommend(req.getCity(), req.getDays(), req.getBudget());
        return Result.ok(vo);
    }

    /**
     * 历史行程列表（Profile.vue 使用）
     */
    @GetMapping("/plans")
    public Result<List<TripPlan>> listPlans() {
        return Result.ok(travelService.listRecentTrips(20));
    }

    /**
     * 会话列表（Chat.vue 使用）
     */
    @GetMapping("/sessions")
    public Result<List<ChatSession>> listSessions() {
        return Result.ok(travelService.listRecentSessions(20));
    }

    /**
     * SSE 流式对话（支持多轮 + Function Calling）
     */
    @PostMapping(value = "/chat", produces = "text/event-stream")
    public SseEmitter chat(@Valid @RequestBody ChatRequestDTO req) {
        String sid = req.getSessionId();
        if (sid == null || sid.isBlank()) {
            sid = "s-" + UUID.randomUUID().toString().substring(0, 12);
        }
        return travelService.chat(sid, req.getMessage());
    }
}