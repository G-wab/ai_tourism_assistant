package org.example.traveljavaserver;

import org.example.traveljavaserver.config.RedisConfig;
import org.example.traveljavaserver.service.RateLimitService;
import org.example.traveljavaserver.service.RecommendLockService;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 默认自动测试不依赖本机 Redis：关闭开关时应直接放行/跳过锁，不影响主流程回归。
 */
class RedisFallbackTest {

    @Test
    void disabledRecommendLockBypassesRedis() {
        RecommendLockService service = new RecommendLockService(
                null, null, false, Duration.ofSeconds(5), 100);
        RecommendLockService.LockHandle handle = service.tryAcquire("杭州:1:800.0");
        assertEquals(RecommendLockService.AcquireResult.BYPASS, handle.result());
        assertNull(handle.token());
        assertDoesNotThrow(() -> service.release("杭州:1:800.0", null));
    }

    @Test
    void disabledRateLimitAllowsAllRequests() {
        RedisConfig config = new RedisConfig();
        RateLimitService service = new RateLimitService(
                null, config.rateLimitScript(), false, 1, Duration.ofSeconds(1), 1, Duration.ofSeconds(1));
        assertTrue(service.tryAcquire("travel:ratelimit:test", 1, Duration.ofSeconds(1)));
        assertDoesNotThrow(() -> service.checkChat("session-a"));
        assertDoesNotThrow(() -> service.checkRecommend("user-a", "127.0.0.1"));
    }
}
