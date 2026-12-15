package com.tsuk1.itsmygo.common;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Cache-Aside 的通用实现（先查缓存，没有才查库并写回）。
 *
 * <p>读：命中直接返回；未命中时**只放一个线程去查库**（互斥锁防击穿），
 * 其余线程等它写好缓存。</p>
 *
 * <p>写：调用方在**更新数据库之后**调 {@link #evict} 删缓存 —— 是删不是更新，
 * 因为并发更新时「写缓存的顺序」可能和「写库的顺序」相反，更新缓存会留下永久脏数据。</p>
 *
 * <p>只有 TTL 是最终兜底：删缓存那一步失败时，最多脏一个 TTL 周期。</p>
 *
 * <p>⚠️ 只用于**共享的、非用户私有**的数据（商品详情、分类树）。
 * 购物车、订单这类用户私有且频繁变动的数据不该进缓存。</p>
 */
@Slf4j
@Component
public class RedisCacheHelper {

    /** 加载锁的存活时间：只防「持有者崩了导致死锁」，要远小于一次业务耗时 */
    private static final Duration LOAD_LOCK_TTL = Duration.ofSeconds(5);
    private static final long WAIT_INTERVAL_MILLIS = 50;
    private static final int MAX_WAIT_ROUNDS = 10;

    private final StringRedisTemplate redisTemplate;
    private final RedisLock redisLock;
    private final ObjectMapper objectMapper;

    public RedisCacheHelper(StringRedisTemplate redisTemplate, RedisLock redisLock,
                            ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.redisLock = redisLock;
        this.objectMapper = objectMapper;
    }

    /**
     * 读缓存；没有就回源并写回。
     *
     * @param key     缓存 key
     * @param baseTtl 基础过期时间（实际会加随机抖动，防同批 key 一起过期）
     * @param type    返回类型，反序列化用
     * @param loader  回源方法（通常是查数据库）
     */
    public <T> T getOrLoad(String key, Duration baseTtl, Class<T> type, Supplier<T> loader) {
        // ① 先读缓存，命中直接返回
        String cached = redisTemplate.opsForValue().get(key);
        if (cached != null) {
            T value = readCache(cached, type, key);
            if (value != null) {
                return value;
            }
        }

        // ② 没命中：抢到锁的线程去查库，其余线程不查库，等缓存出现
        RedisLock.Handle lock = redisLock.tryLock(key + ":loading", LOAD_LOCK_TTL);
        if (lock != null) {
            try {
                // 双重检查：从「发现没命中」到「抢到锁」之间，可能已经有人写好了
                String loaded = redisTemplate.opsForValue().get(key);
                if (loaded != null) {
                    T value = readCache(loaded, type, key);
                    if (value != null) {
                        return value;
                    }
                }
                T value = loader.get();
                if (value != null) {
                    redisTemplate.opsForValue().set(key,
                            objectMapper.writeValueAsString(value), ttlWithJitter(baseTtl));
                }
                return value;
            } finally {
                lock.unlock();
            }
        }

        // ③ 没抢到锁：别人正在回源，自旋等缓存出现，绝不能也去查库
        for (int round = 0; round < MAX_WAIT_ROUNDS; round++) {
            sleep();
            String loaded = redisTemplate.opsForValue().get(key);
            if (loaded != null) {
                T value = readCache(loaded, type, key);
                if (value != null) {
                    return value;
                }
            }
        }
        // 等不到（Redis 或数据库可能有问题）：本次直接回源，保证功能可用，不把请求打挂
        log.warn("等待缓存加载超时，本次直接回源: {}", key);
        return loader.get();
    }

    /** 数据变更后调用 —— 删缓存而不是更新缓存 */
    public void evict(String key) {
        redisTemplate.delete(key);
    }

    /**
     * 读缓存并反序列化；内容坏了（格式变更、人工改坏）就删掉，按「未命中」处理，
     * 别让一条脏缓存把整个请求打失败。
     */
    private <T> T readCache(String json, Class<T> type, String key) {
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            log.warn("缓存反序列化失败，将删除重建: {}", key);
            redisTemplate.delete(key);
            return null;
        }
    }

    /**
     * TTL 加随机抖动（±20%）。
     * 如果一批 key 的过期时间都一样，它们会在同一秒集体过期，
     * 那一瞬间大量请求同时回源 —— 这就是**缓存雪崩**。
     */
    private Duration ttlWithJitter(Duration base) {
        long baseSeconds = base.toSeconds();
        long jitter = ThreadLocalRandom.current().nextLong(-baseSeconds / 5, baseSeconds / 5 + 1);
        return Duration.ofSeconds(baseSeconds + jitter);
    }

    private void sleep() {
        try {
            Thread.sleep(WAIT_INTERVAL_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 缓存 key 统一前缀，与共用 Redis 上其他项目隔离 */
    public static String key(String suffix) {
        return "its-my-go:" + suffix;
    }
}
