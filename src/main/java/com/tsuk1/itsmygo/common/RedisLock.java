package com.tsuk1.itsmygo.common;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * 基于 Redis 的互斥锁：SET NX + TTL 抢锁，Lua 比对 token 后释放。
 *
 * <p>为什么释放必须比对 token：锁可能先因 TTL 到期被 Redis 删掉、又被别人抢到，
 * 这时直接 DEL 会把别人的锁删掉；Lua 把「读 + 删」做成原子操作就不会误删。</p>
 */
@Slf4j
@Component
public class RedisLock {

    private static final RedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] "
                    + "then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redis;

    public RedisLock(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * 尝试抢锁。
     *
     * @return 抢到返回句柄，没抢到返回 null；Redis 异常直接抛出，由调用方决定跳过还是降级
     */
    public Handle tryLock(String key, Duration ttl) {
        String token = UUID.randomUUID().toString();
        Boolean acquired = redis.opsForValue().setIfAbsent(key, token, ttl);
        return Boolean.TRUE.equals(acquired) ? new Handle(key, token) : null;
    }

    /** 一次抢锁的凭证；只能由抢到锁的调用方释放 */
    public final class Handle {

        private final String key;
        private final String token;
        private boolean released;

        private Handle(String key, String token) {
            this.key = key;
            this.token = token;
        }

        public void unlock() {
            if (released) {
                return;
            }
            released = true;
            try {
                redis.execute(UNLOCK_SCRIPT, List.of(key), token);
            } catch (RuntimeException e) {
                // 删不掉也会被 TTL 收走，不能因为释放失败盖住业务异常
                log.debug("释放 Redis 锁失败（TTL 会自动过期）: key={}", key);
            }
        }
    }
}
