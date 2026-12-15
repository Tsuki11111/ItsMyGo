package com.tsuk1.itsmygo.service.agent.impl;

import com.tsuk1.itsmygo.common.order.OrderStatusChangedEvent;
import com.tsuk1.itsmygo.service.agent.AgentOrderWatchService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;

/**
 * 订单状态提交后触发订单关注投递（M32）。
 *
 * <p>为什么放在 AFTER_COMMIT：订单状态是事务里改的，事务没提交就告诉用户
 * 「已发货」会出现“消息发出去了、订单却回滚了”。</p>
 *
 * <p>为什么再丢给线程池：投递要等 agent 的 gRPC 长请求，不能占住订单请求线程；
 * 队列满时任务会被拒绝，关注仍是 PENDING，由定时扫描兜底。</p>
 */
@Slf4j
@Component
public class AgentOrderWatchListener {

    private final AgentOrderWatchService watchService;
    private final ExecutorService watchExecutor;

    public AgentOrderWatchListener(AgentOrderWatchService watchService,
                                   @Qualifier("agentWatchExecutor") ExecutorService watchExecutor) {
        this.watchService = watchService;
        this.watchExecutor = watchExecutor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderStatusChanged(OrderStatusChangedEvent event) {
        try {
            watchExecutor.execute(() -> {
                try {
                    watchService.onOrderStatusChanged(event);
                } catch (Exception e) {
                    // 事件投递失败不能让线程池线程死掉；关注仍是 PENDING，扫描会重试
                    log.warn("订单 {} 状态事件投递失败: {}", event.orderId(), e.getMessage());
                }
            });
        } catch (RejectedExecutionException e) {
            log.warn("订单关注线程池已满，订单 {} 的状态事件留给扫描任务",
                    event.orderId());
        }
    }
}
