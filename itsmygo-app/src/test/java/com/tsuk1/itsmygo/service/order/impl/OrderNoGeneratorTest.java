package com.tsuk1.itsmygo.service.order.impl;

import com.baomidou.mybatisplus.core.toolkit.Sequence;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 雪花 ID 生成：格式、并发唯一性、时钟回拨处理。 */
class OrderNoGeneratorTest {

    private final OrderNoGenerator generator = new OrderNoGenerator(0, 0);

    @Test
    void orderNoIs19DigitSnowflakeId() {
        long before = System.currentTimeMillis();
        String orderNo = generator.nextOrderNo();
        long after = System.currentTimeMillis();

        assertThat(orderNo).matches("\\d{19}");
        long timestamp = Sequence.parseIdTimestamp(Long.parseLong(orderNo));
        assertThat(timestamp).isBetween(before - 1000, after + 1000);
    }

    @Test
    void paymentNoHasPayPrefix() {
        String paymentNo = generator.nextPaymentNo();

        assertThat(paymentNo).startsWith("PAY");
        assertThat(paymentNo.substring(3)).matches("\\d{19}");
    }

    @Test
    void concurrentGenerationProducesUniqueIds() throws Exception {
        int threadCount = 16;
        int perThread = 500;
        // 所有线程先在同一闸门前等待，再同时开始生成，尽可能制造同毫秒竞争
        CountDownLatch startGate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threadCount);
        Set<String> orderNos = ConcurrentHashMap.newKeySet();
        Set<String> paymentNos = ConcurrentHashMap.newKeySet();
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threadCount; t++) {
                futures.add(pool.submit(() -> {
                    startGate.await();
                    for (int i = 0; i < perThread; i++) {
                        orderNos.add(generator.nextOrderNo());
                        paymentNos.add(generator.nextPaymentNo());
                    }
                    return null;
                }));
            }
            startGate.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(orderNos).hasSize(threadCount * perThread)
                .allMatch(no -> no.matches("\\d{19}"));
        assertThat(paymentNos).hasSize(threadCount * perThread)
                .allMatch(no -> no.matches("PAY\\d{19}"));
    }

    @Test
    void smallClockRollbackWaitsAndRetries() {
        // 第一次取到 1000ms，第二次时钟回拨 2ms（≤5ms）→ 等待后重试回到 1000ms
        OrderNoGenerator rolledBack = new OrderNoGenerator(new FakeClockSequence(1000L, 998L, 1000L));

        String first = rolledBack.nextOrderNo();
        String second = rolledBack.nextOrderNo();

        assertThat(second).isNotEqualTo(first);
        assertThat(Sequence.parseIdTimestamp(Long.parseLong(first)))
                .isEqualTo(Sequence.parseIdTimestamp(Long.parseLong(second)));
    }

    @Test
    void largeClockRollbackThrows() {
        // 第二次时钟回拨 10ms（>5ms）→ 直接拒绝生成，避免产生重复 ID
        OrderNoGenerator rolledBack = new OrderNoGenerator(new FakeClockSequence(1000L, 990L));

        rolledBack.nextOrderNo();

        assertThatThrownBy(rolledBack::nextOrderNo)
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Clock moved backwards");
    }

    /** 可控时钟：按给定顺序返回毫秒时间戳，用来稳定复现时钟回拨。 */
    private static class FakeClockSequence extends Sequence {

        private final Deque<Long> times;

        FakeClockSequence(Long... times) {
            super(1, 1);
            this.times = new ArrayDeque<>(List.of(times));
        }

        @Override
        protected long timeGen() {
            return times.removeFirst();
        }
    }
}
