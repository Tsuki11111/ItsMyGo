package com.tsuk1.itsmygo.common.util;

import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * 加载项目根目录 {@code lua/} 下、由 common 打包到 classpath {@code lua/} 的 Redis Lua 脚本。
 */
public final class RedisScriptUtils {

    private static final String SCRIPT_DIR = "lua/";

    private RedisScriptUtils() {
    }

    public static <T> RedisScript<T> load(String fileName, Class<T> resultType) {
        DefaultRedisScript<T> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(SCRIPT_DIR + fileName));
        script.setResultType(resultType);
        return script;
    }
}
