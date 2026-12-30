package org.example.traveljavaserver.common;

import org.springframework.http.HttpStatus;

/** 认证/注册业务异常：携带明确的 HTTP 状态码，由 GlobalExceptionHandler 转为统一 Result JSON。 */
public class AuthException extends RuntimeException {
    private final HttpStatus status;

    public AuthException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
