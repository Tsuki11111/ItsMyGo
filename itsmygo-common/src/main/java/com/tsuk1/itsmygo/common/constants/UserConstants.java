package com.tsuk1.itsmygo.common.constants;

import java.time.Duration;

/** 用户状态与用户画像相关常量。 */
public final class UserConstants {

    /** users.status：1 正常 / 0 禁用 */
    public static final int ACTIVE = 1;
    public static final int DISABLED = 0;

    public static final String PROFILE_CACHE_PREFIX = "its-my-go:agent:profile:";
    public static final Duration PROFILE_CACHE_TTL = Duration.ofMinutes(30);
    public static final int CATEGORY_LIMIT = 5;
    public static final int BRAND_LIMIT = 3;
    public static final int RECENT_LIMIT = 3;

    private UserConstants() {
    }
}
