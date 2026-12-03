package com.jeang.courselendbackend.security;

/**
 * 登录态用户，来自 JWT 载荷。
 */
public record UserPrincipal(Long id, String username, String role) {
}
