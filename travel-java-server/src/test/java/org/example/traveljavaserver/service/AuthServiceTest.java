package org.example.traveljavaserver.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.example.traveljavaserver.common.AuthException;
import org.example.traveljavaserver.dto.LoginRequestDTO;
import org.example.traveljavaserver.dto.RegisterRequestDTO;
import org.example.traveljavaserver.entity.User;
import org.example.traveljavaserver.mapper.UserMapper;
import org.example.traveljavaserver.security.JwtService;
import org.example.traveljavaserver.vo.LoginVO;
import org.example.traveljavaserver.vo.UserVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class AuthServiceTest {

    @Autowired
    private AuthService authService;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @BeforeEach
    void cleanUsers() {
        userMapper.delete(new LambdaQueryWrapper<>());
    }

    @Test
    void registersWithBcryptAndLogsInWithJwt() {
        RegisterRequestDTO register = new RegisterRequestDTO();
        register.setUsername("alice");
        register.setPassword("secret123");
        register.setNickname("小艾");

        UserVO created = authService.register(register);
        assertEquals("alice", created.getUsername());
        assertEquals("小艾", created.getNickname());

        User stored = userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, "alice"));
        assertNotNull(stored);
        assertNotEquals("secret123", stored.getPasswordHash());
        assertTrue(passwordEncoder.matches("secret123", stored.getPasswordHash()));

        LoginRequestDTO login = new LoginRequestDTO();
        login.setUsername("alice");
        login.setPassword("secret123");
        LoginVO result = authService.login(login);

        assertNotNull(result.getToken());
        assertEquals("Bearer", result.getTokenType());
        assertEquals("alice", jwtService.parseToken(result.getToken()).username());
        assertEquals("alice", result.getUser().getUsername());
    }

    @Test
    void rejectsDuplicateUsernameAndWrongPassword() {
        RegisterRequestDTO register = new RegisterRequestDTO();
        register.setUsername("bob");
        register.setPassword("secret123");
        authService.register(register);

        AuthException duplicate = assertThrows(AuthException.class, () -> authService.register(register));
        assertEquals(HttpStatus.CONFLICT, duplicate.getStatus());

        LoginRequestDTO wrong = new LoginRequestDTO();
        wrong.setUsername("bob");
        wrong.setPassword("wrong-password");
        AuthException unauthorized = assertThrows(AuthException.class, () -> authService.login(wrong));
        assertEquals(HttpStatus.UNAUTHORIZED, unauthorized.getStatus());
    }
}
