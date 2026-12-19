package com.tsuk1.itsmygo.common.constants;

import java.time.Duration;

/** 认证、JWT 与 RBAC 权限缓存相关常量。 */
public final class SecurityConstants {

    public static final String AUTH_HEADER = "Authorization";
    public static final String BEARER_PREFIX = "Bearer ";

    public static final String RBAC_PERM_PREFIX = "its-my-go:rbac:perm:";
    public static final String RBAC_ROLE_PREFIX = "its-my-go:rbac:roles:";
    public static final String RBAC_ALL_KEY = "its-my-go:rbac:all-permissions";
    public static final Duration RBAC_TTL = Duration.ofSeconds(60);

    private SecurityConstants() {
    }
}
