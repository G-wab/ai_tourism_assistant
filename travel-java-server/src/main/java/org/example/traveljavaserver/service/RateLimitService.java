package org.example.traveljavaserver.service;

import lombok.extern.slf4j.Slf4j;
import org.example.traveljavaserver.common.RateLimitException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;

/**
 * 基于 Redis 固定窗口的接口限流：
 * - /chat 按登录用户 userId 计数
 * - /recommend 按登录用户 userId + 客户端 IP 计数
 * Redis 不可用时 fail-open（放行并记录 warn），避免限流组件故障阻断主流程。
 */
@Slf4j
@Service
public class RateLimitService {

    private static final String KEY_PREFIX = "travel:ratelimit:";

    private final StringRedisTemplate redisTemplate;
    private final RedisScript<Long> rateLimitScript;
    private final boolean enabled;
    private final int chatLimit;
    private final Duration chatWindow;
    private final int recommendLimit;
    private final Duration recommendWindow;

    public RateLimitService(StringRedisTemplate redisTemplate,
                            @Qualifier("rateLimitScript") RedisScript<Long> rateLimitScript,
                            @Value("${rate-limit.enabled:true}") boolean enabled,
                            @Value("${rate-limit.chat.limit:20}") int chatLimit,
                            @Value("${rate-limit.chat.window:60s}") Duration chatWindow,
                            @Value("${rate-limit.recommend.limit:10}") int recommendLimit,
                            @Value("${rate-limit.recommend.window:60s}") Duration recommendWindow) {
        this.redisTemplate = redisTemplate;
        this.rateLimitScript = rateLimitScript;
        this.enabled = enabled;
        this.chatLimit = chatLimit;
        this.chatWindow = chatWindow;
        this.recommendLimit = recommendLimit;
        this.recommendWindow = recommendWindow;
    }

    public void checkChat(String userId) {
        check(KEY_PREFIX + "chat:" + safeId(userId), chatLimit, chatWindow);
    }

    public void checkRecommend(String userId, String clientIp) {
        check(KEY_PREFIX + "recommend:" + safeId(userId) + ":" + safeId(clientIp),
                recommendLimit, recommendWindow);
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * 原子计数并判断是否放行；key 由调用方传入完整 Redis key（用于在线测试与内部调用）。
     */
    public boolean tryAcquire(String key, int limit, Duration window) {
        if (!enabled) {
            return true;
        }
        try {
            Long allowed = redisTemplate.execute(rateLimitScript, List.of(key),
                    String.valueOf(window.toMillis()), String.valueOf(limit));
            // Redis 返回 null 视为失败降级放行
            return allowed == null || allowed == 1L;
        } catch (Exception e) {
            log.warn("[rate-limit] Redis unavailable, fail-open: {}", e.getMessage());
            return true;
        }
    }

    private void check(String key, int limit, Duration window) {
        if (!tryAcquire(key, limit, window)) {
            throw new RateLimitException("请求过于频繁，请稍后再试");
        }
    }

    private String safeId(String value) {
        if (value == null || value.isBlank()) {
            return "unknown";
        }
        return value.trim();
    }
}
