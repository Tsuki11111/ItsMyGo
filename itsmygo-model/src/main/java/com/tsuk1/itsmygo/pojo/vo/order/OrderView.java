package com.tsuk1.itsmygo.pojo.vo.order;

import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;

import java.util.List;

/**
 * 订单视图：订单头 + 明细 + 状态中文名。
 * 明细是**下单时的快照**，不查商品表。
 *
 * @param items     明细。列表场景会按 previewLimit 截断（卡片上只显示前几件）
 * @param itemCount 该订单的**总件数**（不受截断影响）—— 前端显示「共 N 件」用
 * @param afterSale 订单列表附带的售后信息；详情 / 结算等场景为 null（详情页已有「售后记录」区块）
 */
public record OrderView(Order order, String statusLabel, List<OrderItem> items, int itemCount,
                        AfterSaleBrief afterSale) {

    /**
     * 售后单状态摘要。**订单状态只有单值**（orders.status），售后状态单独放在这里，
     * 前端在订单状态旁辅助展示，不写回订单。
     *
     * @param status      售后单状态名（进行中优先，其次已退款）
     * @param statusLabel 售后单状态中文名
     */
    public record AfterSaleBrief(String status, String statusLabel) {
    }

    /** 详情场景：明细不截断，itemCount 就是 items 的长度 */
    public static OrderView full(Order order, String statusLabel, List<OrderItem> items) {
        return new OrderView(order, statusLabel, items, items.size(), null);
    }
}
