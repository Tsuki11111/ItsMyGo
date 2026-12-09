package com.tsuk1.itsmygo.pojo.entity.agent;

/** 动作类型。高危动作必须用户确认；催办 / 订单关注这类低危动作可直接落最终状态。 */
public enum AgentActionType {
    CREATE_ORDER,
    APPLY_REFUND,
    /** 催发货：确认后以买小购（AGENT）身份给商家发一条站内消息 */
    URGE_SHIPMENT,
    /** 催退款：确认后以买小购（AGENT）身份提醒商家尽快处理退款 */
    URGE_REFUND,
    /**
     * 订单进展关注（M32）：不是用户确认的动作，而是等待订单状态事件的订阅记录。
     * 状态用 {@link AgentActionStatus#PENDING} 表示等待，触发后转 EXECUTING / SUCCEEDED。
     */
    ORDER_WATCH
}
