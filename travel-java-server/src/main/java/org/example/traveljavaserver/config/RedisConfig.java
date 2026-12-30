package org.example.traveljavaserver.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * P1 Redis 脚本配置：仅承载 Lua 原子操作，不存放业务数据。
 * 使用 StringRedisTemplate（String 序列化）执行脚本，避免对象序列化差异。
 */
@Configuration
public class RedisConfig {

    /**
     * 释放推荐行程锁：只有 value 与当前请求 token 一致时才删除，防止误删其他请求的锁。
     */
    @Bean
    public RedisScript<Long> recommendUnlockScript() {
        return new DefaultRedisScript<>(
                "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
                Long.class);
    }

    /**
     * 固定窗口限流：INCR 计数，首次计数时设置过期时间；超过阈值返回 0。
     * ARGV[1]=窗口毫秒数，ARGV[2]=窗口内最大次数。
     */
    @Bean
    public RedisScript<Long> rateLimitScript() {
        return new DefaultRedisScript<>(
                "local current = redis.call('INCR', KEYS[1])\n" +
                        "if current == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end\n" +
                        "if current > tonumber(ARGV[2]) then return 0 else return 1 end",
                Long.class);
    }
}
