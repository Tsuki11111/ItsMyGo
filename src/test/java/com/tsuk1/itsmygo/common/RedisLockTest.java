package com.tsuk1.itsmygo.common;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisLockTest {

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> valueOperations = mock(ValueOperations.class);

    private final RedisLock lock = new RedisLock(redis);

    @Test
    void acquiredLockCanBeReleasedOnce() {
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenReturn(true);

        RedisLock.Handle handle = lock.tryLock("lock:k", Duration.ofSeconds(5));

        assertThat(handle).isNotNull();
        handle.unlock();
        handle.unlock();
        verify(redis, times(1)).execute(any(), eq(List.of("lock:k")), anyString());
    }

    @Test
    void returnsNullWhenKeyAlreadyHeld() {
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenReturn(false);

        assertThat(lock.tryLock("lock:k", Duration.ofSeconds(5))).isNull();
        verify(redis, never()).execute(any(), anyList(), anyString());
    }

    @Test
    void releaseFailureIsSwallowed() {
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenReturn(true);
        doThrow(new RuntimeException("redis down"))
                .when(redis).execute(any(), anyList(), anyString());

        RedisLock.Handle handle = lock.tryLock("lock:k", Duration.ofSeconds(5));

        assertThatCode(handle::unlock).doesNotThrowAnyException();
    }
}
