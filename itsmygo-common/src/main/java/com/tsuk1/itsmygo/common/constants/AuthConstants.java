package com.tsuk1.itsmygo.common.constants;

import java.time.Duration;

/** 登录、短信验证码与身份快照缓存常量。 */
public final class AuthConstants {

    public static final String SMS_CODE_KEY = "its-my-go:auth:sms-code:";
    public static final String SMS_COOLDOWN_KEY = "its-my-go:auth:sms-cooldown:";
    public static final String SMS_FAIL_KEY = "its-my-go:auth:sms-fail:";
    public static final Duration SMS_CODE_TTL = Duration.ofMinutes(2);
    public static final Duration SMS_SEND_COOLDOWN = Duration.ofSeconds(60);
    public static final int SMS_MAX_ATTEMPTS = 5;

    /** 授权快照缓存 key 前缀与 TTL（角色、店铺、用户状态） */
    public static final String IDENTITY_KEY_PREFIX = CommonConstants.redisKey("auth:user:");
    public static final Duration IDENTITY_TTL = Duration.ofSeconds(60);

    private AuthConstants() {
    }
}
