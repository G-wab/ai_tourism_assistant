package org.example.traveljavaserver.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.example.traveljavaserver.dto.LoginRequestDTO;
import org.example.traveljavaserver.dto.RegisterRequestDTO;
import org.example.traveljavaserver.security.AuthUser;
import org.example.traveljavaserver.service.AuthService;
import org.example.traveljavaserver.vo.LoginVO;
import org.example.traveljavaserver.vo.Result;
import org.example.traveljavaserver.vo.UserVO;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证接口（统一沿用 /api/travel 前缀与 Result 返回结构）：
 * POST /api/travel/auth/register 注册；POST /api/travel/auth/login 登录；GET /api/travel/auth/me 当前用户。
 */
@RestController
@RequestMapping("/api/travel/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/register")
    public Result<UserVO> register(@Valid @RequestBody RegisterRequestDTO req) {
        return Result.ok(authService.register(req));
    }

    @PostMapping("/login")
    public Result<LoginVO> login(@Valid @RequestBody LoginRequestDTO req) {
        return Result.ok(authService.login(req));
    }

    @GetMapping("/me")
    public Result<UserVO> me(@AuthenticationPrincipal AuthUser user) {
        return Result.ok(authService.currentUser(user.username()));
    }
}
