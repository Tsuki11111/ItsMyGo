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
 * 可重入的 Redis 分布式锁：Hash 存「持有者 → 重入次数」，Lua 原子加锁 / 释放。
 *
 * <p>持有者身份 = 本 JVM 实例 id + 当前线程 id：同一线程对同一把锁再次 tryLock 会把
 * 次数 +1 并刷新 TTL，每次 tryLock 都要一次对应的 {@link Handle#unlock()}，次数归零
 * 才真正删除锁；不同线程 / 不同实例之间互斥。这是 Redisson 可重入锁的同一思路。</p>
 *
 * <p>没有看门狗续期，TTL 必须远大于单次业务耗时。锁因 TTL 到期被删后再释放，
 * 不会误删别人后来抢到的锁 —— Lua 里按持有者比对。</p>
 */
@Slf4j
@Component
public class RedisLock {

    /** 本 JVM 的实例标识，用于区分多实例；同实例内再用线程 id 区分线程 */
    private final String instanceId = UUID.randomUUID().toString();

    /**
     * KEYS[1] = 锁 key，ARGV[1] = 持有者，ARGV[2] = TTL 毫秒。
     * 返回：1 抢到（含重入），0 被其他持有者占用。
     * 旧版本的锁是 String 类型，重启后残留的旧锁直接清掉，避免 HSET 报 WRONGTYPE。
     */
    private static final RedisScript<Long> ACQUIRE_SCRIPT = new DefaultRedisScript<>("""
            local kind = redis.call('TYPE', KEYS[1])['ok']
            if kind ~= 'none' and kind ~= 'hash' then
                redis.call('DEL', KEYS[1])
            end
            if redis.call('EXISTS', KEYS[1]) == 0 then
                redis.call('HSET', KEYS[1], ARGV[1], 1)
                redis.call('PEXPIRE', KEYS[1], ARGV[2])
                return 1
            end
            if redis.call('HEXISTS', KEYS[1], ARGV[1]) == 1 then
                redis.call('HINCRBY', KEYS[1], ARGV[1], 1)
                redis.call('PEXPIRE', KEYS[1], ARGV[2])
                return 1
            end
            return 0
            """, Long.class);

    /**
     * KEYS[1] = 锁 key，ARGV[1] = 持有者。
     * 重入次数 -1，减到 0 时删除锁；不是自己的锁什么都不做。
     */
    private static final RedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('HEXISTS', KEYS[1], ARGV[1]) == 0 then
                return 0
            end
            local remain = redis.call('HINCRBY', KEYS[1], ARGV[1], -1)
            if remain <= 0 then
                redis.call('DEL', KEYS[1])
            end
            return remain
            """, Long.class);

    private final StringRedisTemplate redis;

    public RedisLock(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /**
     * 尝试抢锁；同一线程重复抢同一把锁算重入。
     *
     * @return 抢到返回句柄，没抢到返回 null；Redis 异常直接抛出，由调用方决定跳过还是降级
     */
    public Handle tryLock(String key, Duration ttl) {
        String owner = owner();
        Long acquired = redis.execute(ACQUIRE_SCRIPT, List.of(key),
                owner, String.valueOf(ttl.toMillis()));
        return Long.valueOf(1L).equals(acquired) ? new Handle(key, owner) : null;
    }

    private String owner() {
        return instanceId + ":" + Thread.currentThread().getId();
    }

    /** 一次抢锁的凭证；每次 tryLock 对应一次 unlock，同一句柄重复调用只生效一次 */
    public final class Handle {

        private final String key;
        private final String owner;
        private boolean released;

        private Handle(String key, String owner) {
            this.key = key;
            this.owner = owner;
        }

        public void unlock() {
            if (released) {
                return;
            }
            released = true;
            try {
                redis.execute(RELEASE_SCRIPT, List.of(key), owner);
            } catch (RuntimeException e) {
                // 删不掉也会被 TTL 收走，不能因为释放失败盖住业务异常
                log.debug("释放 Redis 锁失败（TTL 会自动过期）: key={}", key);
            }
        }
    }
}
