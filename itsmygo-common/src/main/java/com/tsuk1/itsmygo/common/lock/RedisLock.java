package com.tsuk1.itsmygo.common.lock;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

/**
 * 可重入的 Redis 分布式锁（通用并发原语，不属于缓存）。
 *
 * <p>除缓存回源外，定时任务互斥、库存、Agent 动作、幂等去重等场景都复用它；
 * 缓存包只负责 Cache-Aside，锁统一放在 {@code common.lock}。</p>
 *
 * <p>Redis 里存的是一个 Hash：</p>
 * <pre>
 * key   = 锁的名字
 * field = 持有者（"本实例ID:线程ID"）
 * value = 这个持有者重入了几次
 * </pre>
 *
 * <p>同一线程可以重复抢同一把锁（重入）：每抢一次计数 +1，每 unlock 一次计数 -1，
 * 减到 0 才真正删除锁。别的线程、别的实例来抢会失败。</p>
 *
 * <p>没有自动续期（看门狗）：TTL 必须远大于一次业务耗时，到期锁自动消失。</p>
 */
@Slf4j
@Component
public class RedisLock {

    /** 本 JVM 的实例标识；同实例内再用线程 id 区分线程，两者拼起来就是持有者 */
    private final String instanceId = UUID.randomUUID().toString();

    /**
     * 抢锁。KEYS[1] = 锁 key，ARGV[1] = 持有者，ARGV[2] = TTL 毫秒。
     * 返回 1 = 抢到（含重入），0 = 被别人占着。
     */
    private static final RedisScript<Long> ACQUIRE_SCRIPT = new DefaultRedisScript<>("""
            -- 锁还不存在：建一个 Hash，重入计数记为 1
            if redis.call('EXISTS', KEYS[1]) == 0 then
                redis.call('HSET', KEYS[1], ARGV[1], 1)
                redis.call('PEXPIRE', KEYS[1], ARGV[2])
                return 1
            end
            -- 锁是我自己的：重入，计数 +1，并把过期时间续上
            if redis.call('HEXISTS', KEYS[1], ARGV[1]) == 1 then
                redis.call('HINCRBY', KEYS[1], ARGV[1], 1)
                redis.call('PEXPIRE', KEYS[1], ARGV[2])
                return 1
            end
            -- 锁被别的线程 / 实例占着
            return 0
            """, Long.class);

    /**
     * 释放锁。KEYS[1] = 锁 key，ARGV[1] = 持有者。
     * 重入计数 -1，减到 0 才删除锁；不是自己持有的锁什么都不做。
     */
    private static final RedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>("""
            -- 不是我的锁（或已过期被别人抢走）：不动
            if redis.call('HEXISTS', KEYS[1], ARGV[1]) == 0 then
                return 0
            end
            local remain = redis.call('HINCRBY', KEYS[1], ARGV[1], -1)
            -- 重入次数减到 0，才真正删除这把锁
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
     * @return 抢到返回句柄（每次 tryLock 都要对应一次 unlock），没抢到返回 null；
     *         Redis 异常直接抛出，由调用方决定跳过还是降级
     */
    public Handle tryLock(String key, Duration ttl) {
        String owner = currentOwner();
        Long acquired = redis.execute(ACQUIRE_SCRIPT, List.of(key),
                owner, String.valueOf(ttl.toMillis()));
        return Long.valueOf(1L).equals(acquired) ? new Handle(key, owner) : null;
    }

    private String currentOwner() {
        return instanceId + ":" + Thread.currentThread().getId();
    }

    /** 一次抢锁的凭证；同一句柄重复 unlock 只生效一次 */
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
