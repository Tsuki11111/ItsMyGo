package com.tsuk1.itsmygo.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 客服智能体的线程池。
 *
 * 每条 Converse 流会阻塞一个线程最长 deadline 秒，所以流线程池必须有界；
 * 满了直接拒绝（429），不能 CallerRuns，否则会占住 Tomcat 线程。
 * Stop / SSE 心跳放在独立小池里，避免被长流拖住。
 */
@Configuration
public class AgentExecutorConfig {

    @Bean(name = "agentExecutor", destroyMethod = "shutdown")
    public ExecutorService agentExecutor() {
        return new ThreadPoolExecutor(
                8, 32, 60, TimeUnit.SECONDS,
                new SynchronousQueue<>(),
                threadFactory("agent-stream-"),
                new ThreadPoolExecutor.AbortPolicy());
    }

    @Bean(name = "agentAuxExecutor", destroyMethod = "shutdown")
    public ScheduledThreadPoolExecutor agentAuxExecutor() {
        ScheduledThreadPoolExecutor executor =
                new ScheduledThreadPoolExecutor(2, threadFactory("agent-aux-"));
        executor.setRemoveOnCancelPolicy(true);
        return executor;
    }

    /**
     * 订单关注投递专用池（M32）：投递要等 agent 的 gRPC 流写完回访消息，
     * 不能让订单请求线程或扫描线程被 20 秒的 agent 调用拖住。
     * 队列满时拒绝，关注仍是 PENDING，由扫描任务兜底重试。
     */
    @Bean(name = "agentWatchExecutor", destroyMethod = "shutdown")
    public ExecutorService agentWatchExecutor() {
        return new ThreadPoolExecutor(
                1, 2, 60, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(200),
                threadFactory("agent-watch-"),
                new ThreadPoolExecutor.AbortPolicy());
    }

    private ThreadFactory threadFactory(String prefix) {
        AtomicInteger sequence = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + sequence.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
