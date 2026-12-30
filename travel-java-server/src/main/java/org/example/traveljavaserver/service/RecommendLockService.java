package org.example.traveljavaserver.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * 行程生成并发防重锁（Redis SET NX PX）。
 * 同一参数并发未命中缓存时，只允许一个请求调用模型，其余请求等待或返回“生成中”。
 * Redis 不可用时 fail-open：记录 warn 并放行，避免协调组件故障阻断主流程。
 */
@Slf4j
@Service
public class RecommendLockService {

    public enum AcquireResult { ACQUIRED, BUSY, BYPASS }

    public record LockHandle(AcquireResult result, String token) {
    }

    private static final String KEY_PREFIX = "travel:lock:recommend:";

    private final StringRedisTemplate redisTemplate;
    private final RedisScript<Long> unlockScript;
    private final boolean enabled;
    private final Duration ttl;
    private final long waitMs;

    public RecommendLockService(StringRedisTemplate redisTemplate,
                                @Qualifier("recommendUnlockScript") RedisScript<Long> unlockScript,
                                @Value("${recommend.lock.enabled:true}") boolean enabled,
                                @Value("${recommend.lock.ttl:330s}") Duration ttl,
                                @Value("${recommend.lock.wait-ms:5000}") long waitMs) {
        this.redisTemplate = redisTemplate;
        this.unlockScript = unlockScript;
        this.enabled = enabled;
        this.ttl = ttl;
        this.waitMs = waitMs;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public long getWaitMs() {
        return waitMs;
    }

    public String lockKey(String key) {
        return KEY_PREFIX + key;
    }

    public LockHandle tryAcquire(String key) {
        if (!enabled) {
            return new LockHandle(AcquireResult.BYPASS, null);
        }
        String token = UUID.randomUUID().toString();
        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(lockKey(key), token, ttl);
            if (Boolean.TRUE.equals(acquired)) {
                return new LockHandle(AcquireResult.ACQUIRED, token);
            }
            return new LockHandle(AcquireResult.BUSY, null);
        } catch (Exception e) {
            log.warn("[recommend-lock] Redis unavailable, fail-open: {}", e.getMessage());
            return new LockHandle(AcquireResult.BYPASS, null);
        }
    }

    public void release(String key, String token) {
        if (!enabled || token == null) {
            return;
        }
        try {
            redisTemplate.execute(unlockScript, List.of(lockKey(key)), token);
        } catch (Exception e) {
            log.warn("[recommend-lock] release failed: {}", e.getMessage());
        }
    }
}
