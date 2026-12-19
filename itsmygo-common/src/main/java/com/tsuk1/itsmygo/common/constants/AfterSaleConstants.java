package com.tsuk1.itsmygo.common.constants;

import com.tsuk1.itsmygo.common.cache.RedisCacheHelper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 售后模块共用的常量与小工具。
 *
 * <p>状态 / 类型字符串在数据库、前端、agent 三处都按字面值使用，
 * 集中放一处，避免几个服务各写一套。</p>
 */
public final class AfterSaleConstants {

    public static final String TYPE_REFUND_ONLY = "REFUND_ONLY";
    public static final String TYPE_RETURN_REFUND = "RETURN_REFUND";

    public static final String ST_PENDING_REVIEW = "PENDING_REVIEW";
    public static final String ST_WAITING_RETURN = "WAITING_RETURN";
    public static final String ST_RETURN_SHIPPED = "RETURN_SHIPPED";
    public static final String ST_REFUNDED = "REFUNDED";
    public static final String ST_REJECTED = "REJECTED";
    public static final String ST_CANCELLED = "CANCELLED";

    public static final Map<String, String> TYPE_LABELS = Map.of(
            TYPE_REFUND_ONLY, "仅退款",
            TYPE_RETURN_REFUND, "退货退款");

    public static final Map<String, String> STATUS_LABELS = Map.of(
            ST_PENDING_REVIEW, "待审核",
            ST_WAITING_RETURN, "待买家退货",
            ST_RETURN_SHIPPED, "待商家收货",
            ST_REFUNDED, "已退款",
            ST_REJECTED, "已驳回",
            ST_CANCELLED, "已撤销");

    public static final List<String> ALL_STATUSES = List.of(
            ST_PENDING_REVIEW, ST_WAITING_RETURN, ST_RETURN_SHIPPED, ST_REFUNDED, ST_REJECTED, ST_CANCELLED);

    /** 订单列表「退款/售后」口径的有效售后状态：进行中 + 已退款；驳回 / 撤销表示售后未成立，不算 */
    public static final List<String> EFFECTIVE_STATUSES = List.of(
            ST_PENDING_REVIEW, ST_WAITING_RETURN, ST_RETURN_SHIPPED, ST_REFUNDED);

    /** 还没结束的售后状态：撤销 / 驳回后判断订单要不要从「售后中」恢复时用 */
    public static final List<String> OPEN_STATUSES = List.of(
            ST_PENDING_REVIEW, ST_WAITING_RETURN, ST_RETURN_SHIPPED);

    public static final BigDecimal ZERO = new BigDecimal("0.00");

    public static final String SCAN_LOCK_KEY = RedisCacheHelper.key("after-sale:scan-lock");

    public static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    public static BigDecimal nz(BigDecimal value) {
        return value == null ? ZERO : value;
    }

    private AfterSaleConstants() {
    }
}
