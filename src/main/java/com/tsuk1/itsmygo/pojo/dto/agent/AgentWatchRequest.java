package com.tsuk1.itsmygo.pojo.dto.agent;

/**
 * agent 建立订单关注（M32）。
 *
 * @param orderNo 订单号，归属由 Java 按票据用户校验
 * @param event   目标状态：SHIPPED（发货）/ REFUNDED（退款完成）
 */
public record AgentWatchRequest(String orderNo, String event) {
}
