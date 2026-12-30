package org.example.traveljavaserver;

import org.example.traveljavaserver.service.RateLimitService;
import org.example.traveljavaserver.service.RecommendLockService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 真实 Redis 在线验证，仅在设置 REDIS_LIVE_TEST=true 时执行
 * （同时需通过 REDIS_HOST/REDIS_PORT/REDIS_PASSWORD/REDIS_DATABASE 指定测试实例，建议使用独立库）。
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "recommend.lock.enabled=true",
        "rate-limit.enabled=true",
        "recommend.lock.ttl=5s",
        "recommend.lock.wait-ms=100"
})
@EnabledIfEnvironmentVariable(named = "REDIS_LIVE_TEST", matches = "true")
class RedisFeaturesLiveTest {

    @Autowired
    private RecommendLockService lockService;

    @Autowired
    private RateLimitService rateLimitService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Test
    void lockOnlyOneOwnerAndWrongTokenCannotRelease() {
        String key = "lock-test-" + UUID.randomUUID();
        RecommendLockService.LockHandle first = lockService.tryAcquire(key);
        assertEquals(RecommendLockService.AcquireResult.ACQUIRED, first.result());
        assertNotNull(first.token());

        RecommendLockService.LockHandle second = lockService.tryAcquire(key);
        assertEquals(RecommendLockService.AcquireResult.BUSY, second.result());
        assertNull(second.token());

        // 错误 token 不能释放他人的锁
        lockService.release(key, "wrong-token");
        assertEquals(RecommendLockService.AcquireResult.BUSY, lockService.tryAcquire(key).result());

        lockService.release(key, first.token());
        assertNull(redisTemplate.opsForValue().get(lockService.lockKey(key)));

        RecommendLockService.LockHandle third = lockService.tryAcquire(key);
        assertEquals(RecommendLockService.AcquireResult.ACQUIRED, third.result());
        lockService.release(key, third.token());
    }

    @Test
    void rateLimitAllowsUpToThresholdThenBlocksAndResets() throws Exception {
        String key = "travel:ratelimit:test-" + UUID.randomUUID();
        try {
            assertTrue(rateLimitService.tryAcquire(key, 2, Duration.ofSeconds(2)));
            assertTrue(rateLimitService.tryAcquire(key, 2, Duration.ofSeconds(2)));
            assertFalse(rateLimitService.tryAcquire(key, 2, Duration.ofSeconds(2)),
                    "第三次请求应超过阈值被限流");

            Thread.sleep(2200);
            assertTrue(rateLimitService.tryAcquire(key, 2, Duration.ofSeconds(2)),
                    "窗口过期后应恢复放行");
        } finally {
            redisTemplate.delete(key);
        }
    }
}
