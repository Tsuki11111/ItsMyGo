package com.tsuk1.itsmygo.task.agent;

import com.tsuk1.itsmygo.common.RedisCacheHelper;
import com.tsuk1.itsmygo.service.agent.AgentOrderWatchService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 订单关注扫描（M32）：兜底处理漏发、过期、目标不可达的关注。
 *
 * <p>正常情况下订单状态事件会立即触发投递；扫描只处理“事件没到、进程崩了、
 * 重试次数还没用完”的情况。Redis SETNX 锁保证多实例下同一轮只有一个实例在扫。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "itsmygo.agent", name = "watch-scan-enabled",
        havingValue = "true", matchIfMissing = true)
public class AgentOrderWatchScanJob {

    private static final String LOCK_KEY = RedisCacheHelper.key("agent:watch-scan-lock");
    private static final Duration LOCK_TTL = Duration.ofSeconds(55);

    private final AgentOrderWatchService watchService;
    private final StringRedisTemplate redisTemplate;

    public AgentOrderWatchScanJob(AgentOrderWatchService watchService,
                                  StringRedisTemplate redisTemplate) {
        this.watchService = watchService;
        this.redisTemplate = redisTemplate;
    }

    @Scheduled(fixedDelayString = "${itsmygo.agent.watch-scan-interval-ms:60000}")
    public void scan() {
        Boolean locked = redisTemplate.opsForValue().setIfAbsent(LOCK_KEY, "1", LOCK_TTL);
        if (!Boolean.TRUE.equals(locked)) {
            return;
        }
        try {
            watchService.scan();
        } catch (RuntimeException e) {
            log.warn("订单关注扫描失败: {}", e.getMessage());
        } finally {
            redisTemplate.delete(LOCK_KEY);
        }
    }
}
