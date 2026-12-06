package com.tsuk1.itsmygo.common.order;

/**
 * 订单状态变化事件（M32）。
 *
 * <p>由 {@code OrderServiceImpl.transition} 在状态条件更新之后发布；监听方
 * 用 {@code @TransactionalEventListener(AFTER_COMMIT)} 在事务提交后再处理，
 * 避免“订单状态还没落库就通知用户”。</p>
 *
 * @param orderId 订单 id
 * @param userId  下单用户
 * @param from    变更前状态
 * @param to      变更后状态
 */
public record OrderStatusChangedEvent(Long orderId, Long userId, String from, String to) {
}
