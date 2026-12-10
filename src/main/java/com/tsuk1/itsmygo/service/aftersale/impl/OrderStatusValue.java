package com.tsuk1.itsmygo.service.aftersale.impl;

/**
 * 订单状态字符串常量（避免与 entity 的枚举耦合出循环依赖）。
 * 售后流程只判断这几个状态，不做完整的订单状态机流转。
 */
final class OrderStatusValue {

    static final String PAID = "PAID";
    static final String SHIPPED = "SHIPPED";
    static final String COMPLETED = "COMPLETED";
    static final String AFTER_SALE = "AFTER_SALE";
    static final String REFUNDED = "REFUNDED";

    /** 可以退款的订单状态；AFTER_SALE 不算，它表示这张订单已有售后在进行 */
    static boolean isRefundable(String status) {
        return PAID.equals(status) || SHIPPED.equals(status) || COMPLETED.equals(status);
    }

    private OrderStatusValue() {
    }
}
