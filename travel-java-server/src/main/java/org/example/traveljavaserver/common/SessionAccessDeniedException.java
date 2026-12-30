package org.example.traveljavaserver.common;

/** 试图访问不属于当前用户的会话时抛出，返回 HTTP 403。 */
public class SessionAccessDeniedException extends RuntimeException {
    public SessionAccessDeniedException(String message) {
        super(message);
    }
}
