package org.example.traveljavaserver.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.example.traveljavaserver.common.AuthException;
import org.example.traveljavaserver.dto.LoginRequestDTO;
import org.example.traveljavaserver.dto.RegisterRequestDTO;
import org.example.traveljavaserver.entity.User;
import org.example.traveljavaserver.mapper.UserMapper;
import org.example.traveljavaserver.security.JwtService;
import org.example.traveljavaserver.vo.LoginVO;
import org.example.traveljavaserver.vo.UserVO;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 用户注册与登录：密码使用 BCrypt 哈希存储，登录成功签发 JWT。
 */
@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public UserVO register(RegisterRequestDTO request) {
        String username = request.getUsername().trim();
        Long exists = userMapper.selectCount(new LambdaQueryWrapper<User>().eq(User::getUsername, username));
        if (exists != null && exists > 0) {
            throw new AuthException(HttpStatus.CONFLICT, "用户名已存在");
        }
        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        String nickname = request.getNickname();
        user.setNickname(nickname == null || nickname.isBlank() ? username : nickname.trim());
        user.setRole("USER");
        user.setCreatedAt(LocalDateTime.now());
        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            throw new AuthException(HttpStatus.CONFLICT, "用户名已存在");
        }
        return UserVO.from(user);
    }

    public LoginVO login(LoginRequestDTO request) {
        User user = findByUsername(request.getUsername().trim());
        if (user == null || !passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new AuthException(HttpStatus.UNAUTHORIZED, "用户名或密码错误");
        }
        String token = jwtService.generateToken(user.getId(), user.getUsername(), user.getRole());
        return new LoginVO(token, "Bearer", jwtService.getExpirationSeconds(), UserVO.from(user));
    }

    public UserVO currentUser(String username) {
        User user = findByUsername(username);
        if (user == null) {
            throw new AuthException(HttpStatus.UNAUTHORIZED, "用户不存在或登录已失效");
        }
        return UserVO.from(user);
    }

    private User findByUsername(String username) {
        return userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, username)
                .last("LIMIT 1"));
    }
}
