package com.tsuk1.itsmygo.common.cache;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisLockTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RedisLock lock = new RedisLock(redis);

    @Test
    void acquiredLockCanBeReleasedOnce() {
        // 抢锁脚本传 2 个参数（持有者、TTL），返回 1 表示抢到
        when(redis.execute(any(), anyList(), any(), any())).thenReturn(1L);

        RedisLock.Handle handle = lock.tryLock("lock:k", Duration.ofSeconds(5));

        assertThat(handle).isNotNull();
        handle.unlock();
        handle.unlock();
        // 抢锁脚本执行 1 次；释放脚本（1 个参数：持有者）也只执行 1 次，
        // 同一句柄重复 unlock 不再执行
        verify(redis, times(1)).execute(any(), anyList(), any(), any());
        verify(redis, times(1)).execute(any(), anyList(), any());
    }

    @Test
    void returnsNullWhenKeyAlreadyHeld() {
        when(redis.execute(any(), anyList(), any(), any())).thenReturn(0L);

        assertThat(lock.tryLock("lock:k", Duration.ofSeconds(5))).isNull();
        // 只执行了抢锁脚本，没有释放调用
        verify(redis, times(1)).execute(any(), anyList(), any(), any());
        verify(redis, never()).execute(any(), anyList(), any());
    }

    @Test
    void releaseFailureIsSwallowed() {
        when(redis.execute(any(), anyList(), any(), any())).thenReturn(1L);
        doThrow(new RuntimeException("redis down"))
                .when(redis).execute(any(), anyList(), any());

        RedisLock.Handle handle = lock.tryLock("lock:k", Duration.ofSeconds(5));

        assertThatCode(handle::unlock).doesNotThrowAnyException();
    }
}
