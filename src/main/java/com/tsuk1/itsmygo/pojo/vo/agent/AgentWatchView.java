package com.tsuk1.itsmygo.pojo.vo.agent;

import java.time.LocalDateTime;

/**
 * 订单关注视图（M32）。actionNo 就是 agent_actions.action_no；
 * status 为 PENDING 表示还在等待订单状态事件。
 */
public record AgentWatchView(
        String actionNo,
        String orderNo,
        String event,
        String status,
        LocalDateTime expiresAt) {
}
