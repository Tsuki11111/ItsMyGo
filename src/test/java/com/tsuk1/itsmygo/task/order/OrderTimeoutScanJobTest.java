package com.tsuk1.itsmygo.task.order;

import com.tsuk1.itsmygo.common.RedisLock;
import com.tsuk1.itsmygo.common.order.OrderTimeoutProperties;
import com.tsuk1.itsmygo.service.order.OrderService;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderTimeoutScanJobTest {

    private final OrderService orderService = mock(OrderService.class);
    private final StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);

    @Test
    void scansOnlyWhenLockAcquired() {
        // 抢锁脚本返回 1 表示抢到
        when(redisTemplate.execute(any(), anyList(), any(), any())).thenReturn(1L);

        job().scan();

        verify(orderService).cancelExpired(30);
    }

    @Test
    void skipsWhenAnotherInstanceHoldsLock() {
        when(redisTemplate.execute(any(), anyList(), any(), any())).thenReturn(0L);

        job().scan();

        verify(orderService, never()).cancelExpired(anyInt());
    }

    @Test
    void skipsWhenRedisIsUnavailable() {
        when(redisTemplate.execute(any(), anyList(), any(), any()))
                .thenThrow(new RuntimeException("redis down"));

        job().scan();

        verify(orderService, never()).cancelExpired(anyInt());
    }

    private OrderTimeoutScanJob job() {
        return new OrderTimeoutScanJob(orderService, new RedisLock(redisTemplate),
                new OrderTimeoutProperties(30, true, true, 300_000L, 240L));
    }
}
