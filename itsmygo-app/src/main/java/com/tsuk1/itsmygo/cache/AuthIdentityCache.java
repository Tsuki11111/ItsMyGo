package com.tsuk1.itsmygo.cache;

import com.tsuk1.itsmygo.common.cache.RedisCacheHelper;
import com.tsuk1.itsmygo.common.constants.AuthConstants;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/** 授权快照缓存：封装 key、TTL 与失效入口；身份解析逻辑仍在 security.AuthIdentityResolver。 */
@Component
public class AuthIdentityCache {

    private final RedisCacheHelper cacheHelper;

    public AuthIdentityCache(RedisCacheHelper cacheHelper) {
        this.cacheHelper = cacheHelper;
    }

    public AuthSnapshot getOrLoad(Long userId, Supplier<AuthSnapshot> loader) {
        return cacheHelper.getOrLoad(AuthConstants.IDENTITY_KEY_PREFIX + userId,
                AuthConstants.IDENTITY_TTL, AuthSnapshot.class, loader);
    }

    public void evict(Long userId) {
        if (userId != null) {
            cacheHelper.evict(AuthConstants.IDENTITY_KEY_PREFIX + userId);
        }
    }

    /** 缓存快照；字段名与 Jackson 序列化一一对应 */
    public record AuthSnapshot(Long userId, String username, Integer status, String role,
                               Long merchantId, String merchantName, String merchantStatus) {
    }
}
