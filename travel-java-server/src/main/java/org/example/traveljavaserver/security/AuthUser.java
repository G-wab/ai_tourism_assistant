package org.example.traveljavaserver.security;

/** 认证通过后的当前用户主体，放入 SecurityContext，供 Controller 与业务层使用。 */
public record AuthUser(Long id, String username, String role) {
}
