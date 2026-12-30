package org.example.traveljavaserver.security;

/** 工具执行线程的用户上下文（异步线程中不会自动继承 SecurityContext）。 */
public final class CurrentUser {
    private static final ThreadLocal<String> HOLDER = new ThreadLocal<>();

    private CurrentUser() {
    }

    public static void set(String username) {
        HOLDER.set(username);
    }

    public static String get() {
        return HOLDER.get();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
