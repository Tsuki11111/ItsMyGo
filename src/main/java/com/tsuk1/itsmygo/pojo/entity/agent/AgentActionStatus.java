package com.tsuk1.itsmygo.pojo.entity.agent;

/**
 * 动作状态机。
 *
 * <pre>
 * PENDING_CONFIRM ──确认──> EXECUTING ──成功──> SUCCEEDED
 *        │                      └────失败──> FAILED
 *        ├──用户取消──> CANCELLED
 *        └──超时──────> EXPIRED
 *
 * PENDING ──事件触发──> EXECUTING ──成功──> SUCCEEDED
 *    │                       └────失败──> FAILED
 *    ├──用户删会话 / 状态不可达──> CANCELLED
 *    └──7 天未触发──────────────> EXPIRED
 * </pre>
 *
 * PENDING 只用于 ORDER_WATCH（等待订单状态事件），不参与确认卡片。
 */
public enum AgentActionStatus {
    /** 等待外部事件（订单关注）；不是待用户确认 */
    PENDING,
    PENDING_CONFIRM,
    EXECUTING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    EXPIRED
}
