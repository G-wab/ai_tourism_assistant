package org.example.traveljavaserver.common;

/** 接口请求超过限流阈值，由 GlobalExceptionHandler 返回 HTTP 429。 */
public class RateLimitException extends RuntimeException {
    public RateLimitException(String message) {
        super(message);
    }
}
