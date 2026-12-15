package com.tsuk1.itsmygo.pojo.vo.agent;

import com.tsuk1.itsmygo.pojo.vo.aftersale.AfterSaleView;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSaleItem;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 给 agent 看的售后单快照。**刻意不含用户 / 地址 / 电话等 PII** ——
 * agent 只需要回答售后状态、商品与进度时间。
 */
public record AgentAfterSaleView(
        String afterSaleNo,
        String status,
        String statusLabel,
        String type,
        String typeLabel,
        String applyAmount,
        String refundAmount,
        String orderNo,
        String merchantName,
        String createdAt,
        String reviewedAt,
        String refundedAt,
        String rejectReason,
        String returnTrackingNo,
        List<Item> items) {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public record Item(String productName, String specText, Integer quantity, String refundAmount) {
    }

    public static AgentAfterSaleView from(AfterSaleView view) {
        List<Item> items = (view.items() == null ? List.<AfterSaleItem>of() : view.items()).stream()
                .map(item -> new Item(
                        nullToEmpty(item.getProductName()),
                        nullToEmpty(item.getSpecText()),
                        item.getQuantity(),
                        money(item.getRefundAmount())))
                .toList();
        return new AgentAfterSaleView(
                nullToEmpty(view.afterSaleNo()),
                nullToEmpty(view.status()),
                nullToEmpty(view.statusLabel()),
                nullToEmpty(view.type()),
                nullToEmpty(view.typeLabel()),
                money(view.applyAmount()),
                money(view.refundAmount()),
                nullToEmpty(view.orderNo()),
                nullToEmpty(view.merchantName()),
                format(view.createdAt()),
                format(view.reviewedAt()),
                format(view.refundedAt()),
                nullToEmpty(view.rejectReason()),
                nullToEmpty(view.returnTrackingNo()),
                items);
    }

    private static String money(BigDecimal value) {
        return value == null ? "" : value.toPlainString();
    }

    private static String format(LocalDateTime time) {
        return time == null ? "" : time.format(TIME);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
