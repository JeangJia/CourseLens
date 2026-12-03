package com.jeang.courselendbackend.security;

/**
 * 当前请求的登录用户（线程绑定，请求结束由拦截器清理）。
 */
public final class UserContext {

    private static final ThreadLocal<UserPrincipal> HOLDER = new ThreadLocal<>();

    private UserContext() {
    }

    public static void set(UserPrincipal principal) {
        HOLDER.set(principal);
    }

    public static UserPrincipal get() {
        return HOLDER.get();
    }

    public static Long currentUserId() {
        UserPrincipal principal = HOLDER.get();
        return principal == null ? null : principal.id();
    }

    public static String currentRole() {
        UserPrincipal principal = HOLDER.get();
        return principal == null ? null : principal.role();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
