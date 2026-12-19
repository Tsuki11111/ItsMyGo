package com.tsuk1.itsmygo.common.constants;

import com.tsuk1.itsmygo.common.cache.RedisCacheHelper;

import java.time.Duration;
import java.util.List;

/** 订单、支付、发货与订单消息队列常量。 */
public final class OrderConstants {

    public static final String PAID = "PAID";
    public static final String SHIPPED = "SHIPPED";
    public static final String COMPLETED = "COMPLETED";
    public static final String AFTER_SALE = "AFTER_SALE";
    public static final String REFUNDED = "REFUNDED";

    /** 可以退款的订单状态；AFTER_SALE 不算，它表示这张订单已有售后在进行 */
    public static boolean isRefundable(String status) {
        return PAID.equals(status) || SHIPPED.equals(status) || COMPLETED.equals(status);
    }

    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_REFUNDED = "REFUNDED";

    /** 超时未支付自动取消的默认时长（分钟） */
    public static final int DEFAULT_CANCEL_EXPIRED_MINUTES = 30;
    public static final String PAYMENT_PREFIX = "PAY";
    /** 管理端 CSV 导出的最大行数，避免一次拉爆内存 */
    public static final int MAX_EXPORT_ROWS = 5000;
    /** 顾客端订单列表的「退款/售后」范围：订单状态 REFUNDING/REFUNDED 或存在有效售后单 */
    public static final String SCOPE_AFTER_SALE = "after-sale";

    public static final String TOKEN_PREFIX = "its-my-go:order-token:";
    public static final Duration TOKEN_TTL = Duration.ofMinutes(10);

    public static final List<String> CARRIERS = List.of("买够速运", "云达快递", "极速物流");

    /** 下单异步补账 MQ 拓扑（M31 / D1）：普通直连交换机 + 一个持久化队列 */
    public static final String ORDER_CREATED_EXCHANGE = "its-my-go-order-created-exchange";
    public static final String ORDER_CREATED_QUEUE = "its-my-go-order-created-queue";
    public static final String ORDER_CREATED_ROUTING_KEY = "order-created";

    /** RabbitMQ 超时关单拓扑：延迟队列到期后死信到工作队列 */
    public static final String ORDER_TIMEOUT_EXCHANGE = "its-my-go-order-timeout-exchange";
    public static final String ORDER_TIMEOUT_DELAY_QUEUE = "its-my-go-order-timeout-delay-queue";
    public static final String ORDER_TIMEOUT_WORK_QUEUE = "its-my-go-order-timeout-work-queue";
    public static final String ORDER_TIMEOUT_DELAY_ROUTING_KEY = "order-timeout-delay";
    public static final String ORDER_TIMEOUT_WORK_ROUTING_KEY = "order-timeout-work";

    public static final String ORDER_CREATE_SCAN_LOCK_KEY = RedisCacheHelper.key("order-create:scan-lock");
    public static final int ORDER_CREATE_SCAN_BATCH = 50;
    public static final String ORDER_TIMEOUT_SCAN_LOCK_KEY = RedisCacheHelper.key("order-timeout:scan-lock");

    private OrderConstants() {
    }
}
