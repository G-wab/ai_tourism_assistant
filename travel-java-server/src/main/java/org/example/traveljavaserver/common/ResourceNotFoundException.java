package org.example.traveljavaserver.common;

/** 资源不存在（或对当前用户不可见），由 GlobalExceptionHandler 转为 HTTP 404 + 统一 Result JSON。 */
public class ResourceNotFoundException extends RuntimeException {
    public ResourceNotFoundException(String message) {
        super(message);
    }
}
