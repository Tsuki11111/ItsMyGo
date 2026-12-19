package com.tsuk1.itsmygo.service.aftersale.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.mapper.aftersale.AfterSaleItemMapper;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.pojo.dto.aftersale.AfterSaleItemRequest;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSaleItem;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;
import com.tsuk1.itsmygo.common.constants.AfterSaleConstants;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 售后金额计算：申请时估算、执行退款时按库里已存的明细重算。
 *
 * <p>口径（docs/requirements.md §2.5）：项金额 = 单价 × 退款数量，
 * 优惠按订单比例分摊；本次若把整单退完，尾差补齐到最后一项，
 * 保证「各次退款之和 = 实付金额」。</p>
 *
 * <p>申请和执行各算一次是故意的：申请到商家审核之间，同一订单可能还有别的售后单退款，
 * 执行时必须以最新的「已退金额 / 已占数量」重算。</p>
 */
@Service
public class AfterSalePricingService {

    private final AfterSaleItemMapper afterSaleItemMapper;
    private final OrderItemMapper orderItemMapper;

    public AfterSalePricingService(AfterSaleItemMapper afterSaleItemMapper,
                                   OrderItemMapper orderItemMapper) {
        this.afterSaleItemMapper = afterSaleItemMapper;
        this.orderItemMapper = orderItemMapper;
    }

    /** 申请时的金额估算（含「本次退完整单」的尾差补齐）。 */
    public Plan plan(Order order, List<OrderItem> orderItems, List<AfterSaleItemRequest> requests) {
        Map<Long, OrderItem> byId = new LinkedHashMap<>();
        for (OrderItem item : orderItems) {
            byId.put(item.getId(), item);
        }
        Set<Long> seen = new LinkedHashSet<>();
        List<Line> lines = new ArrayList<>();
        for (AfterSaleItemRequest req : requests) {
            OrderItem orderItem = byId.get(req.orderItemId());
            if (orderItem == null) {
                throw new BizException(ResultCode.BAD_REQUEST, "订单里没有这个商品");
            }
            if (!seen.add(req.orderItemId())) {
                throw new BizException(ResultCode.BAD_REQUEST, "同一个商品只能提交一次");
            }
            int occupied = afterSaleItemMapper.occupiedQuantity(orderItem.getId());
            if (occupied + req.quantity() > orderItem.getQuantity()) {
                throw new BizException(ResultCode.BAD_REQUEST,
                        "「" + orderItem.getProductName() + "」最多还能退 "
                                + (orderItem.getQuantity() - occupied) + " 件");
            }
            lines.add(new Line(orderItem, req.quantity()));
        }

        BigDecimal ratio = refundRatio(order);
        BigDecimal total = AfterSaleConstants.ZERO;
        List<AfterSaleItem> items = new ArrayList<>();
        for (Line line : lines) {
            BigDecimal refund = line.price().multiply(BigDecimal.valueOf(line.quantity()))
                    .multiply(ratio).setScale(2, RoundingMode.HALF_UP);
            total = total.add(refund);
            items.add(toAfterSaleItem(line, refund));
        }
        boolean full = isFullRefund(orderItems, requests);
        if (full) {
            BigDecimal target = AfterSaleConstants.nz(order.getTotalAmount())
                    .subtract(AfterSaleConstants.nz(order.getRefundedAmount()));
            if (target.signum() < 0) {
                target = AfterSaleConstants.ZERO;
            }
            BigDecimal diff = target.subtract(total);
            if (!items.isEmpty()) {
                AfterSaleItem last = items.get(items.size() - 1);
                last.setRefundAmount(last.getRefundAmount().add(diff));
            }
            total = target;
        }
        return new Plan(items, total, full);
    }

    /** 执行退款时按库里已存的售后项重新算（订单累计已退可能已被别的售后单改过）。 */
    public Plan planByStoredItems(Order order, List<AfterSaleItem> storedItems) {
        BigDecimal ratio = refundRatio(order);
        BigDecimal total = AfterSaleConstants.ZERO;
        List<AfterSaleItem> items = new ArrayList<>();
        for (AfterSaleItem stored : storedItems) {
            AfterSaleItem item = new AfterSaleItem();
            item.setOrderItemId(stored.getOrderItemId());
            item.setProductId(stored.getProductId());
            item.setSkuId(stored.getSkuId());
            item.setProductName(stored.getProductName());
            item.setProductImage(stored.getProductImage());
            item.setSpecText(stored.getSpecText());
            item.setUnitPrice(stored.getUnitPrice());
            item.setQuantity(stored.getQuantity());
            BigDecimal refund = stored.getUnitPrice().multiply(BigDecimal.valueOf(stored.getQuantity()))
                    .multiply(ratio).setScale(2, RoundingMode.HALF_UP);
            item.setRefundAmount(refund);
            total = total.add(refund);
            items.add(item);
        }
        // 本次是否把整单退完：按「订单项累计已退数量」判断
        BigDecimal target = AfterSaleConstants.nz(order.getTotalAmount())
                .subtract(AfterSaleConstants.nz(order.getRefundedAmount()));
        if (target.signum() < 0) {
            target = AfterSaleConstants.ZERO;
        }
        if (willCompleteOrder(order)) {
            BigDecimal diff = target.subtract(total);
            if (!items.isEmpty()) {
                AfterSaleItem last = items.get(items.size() - 1);
                last.setRefundAmount(last.getRefundAmount().add(diff));
            }
            total = target;
            return new Plan(items, total, true);
        }
        return new Plan(items, total, false);
    }

    /** 判断「本次售后加上历史已退，是否把订单所有商品都退完」。 */
    private boolean isFullRefund(List<OrderItem> orderItems, List<AfterSaleItemRequest> requests) {
        Map<Long, Integer> planQty = new LinkedHashMap<>();
        for (AfterSaleItemRequest req : requests) {
            planQty.merge(req.orderItemId(), req.quantity(), Integer::sum);
        }
        for (OrderItem item : orderItems) {
            int occupied = afterSaleItemMapper.occupiedQuantity(item.getId());
            int planned = planQty.getOrDefault(item.getId(), 0);
            if (occupied + planned < item.getQuantity()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 执行时判断「是否把订单所有商品都退完」。
     * 调用前当前售后单状态已 CAS 成 REFUNDED，所以 {@code occupiedQuantity} 已经把本次算进去了。
     */
    private boolean willCompleteOrder(Order order) {
        List<OrderItem> orderItems = orderItemMapper.selectList(Wrappers.<OrderItem>lambdaQuery()
                .eq(OrderItem::getOrderId, order.getId()));
        for (OrderItem item : orderItems) {
            if (afterSaleItemMapper.occupiedQuantity(item.getId()) < item.getQuantity()) {
                return false;
            }
        }
        return true;
    }

    /** 优惠按订单维度的比例分摊：比例 = 实付 / 原价。 */
    private BigDecimal refundRatio(Order order) {
        BigDecimal total = AfterSaleConstants.nz(order.getTotalAmount());
        BigDecimal original = AfterSaleConstants.nz(order.getOriginalAmount());
        if (original.signum() <= 0) {
            return BigDecimal.ONE;
        }
        return total.divide(original, 8, RoundingMode.HALF_UP);
    }

    private AfterSaleItem toAfterSaleItem(Line line, BigDecimal refund) {
        AfterSaleItem item = new AfterSaleItem();
        item.setOrderItemId(line.item().getId());
        item.setProductId(line.item().getProductId());
        item.setSkuId(line.item().getSkuId());
        item.setProductName(line.item().getProductName());
        item.setProductImage(AfterSaleConstants.nullToEmpty(line.item().getProductImage()));
        item.setSpecText(AfterSaleConstants.nullToEmpty(line.item().getSpecText()));
        item.setUnitPrice(line.item().getUnitPrice());
        item.setQuantity(line.quantity());
        item.setRefundAmount(refund);
        return item;
    }

    /** 申请 / 执行时的一行售后商品：订单项 + 本次退的数量 */
    public record Line(OrderItem item, int quantity) {
        BigDecimal price() {
            return item.getUnitPrice() == null ? AfterSaleConstants.ZERO : item.getUnitPrice();
        }
    }

    /** 一次退款计算的汇总：明细、总额、是否把整单退完（record 会自动生成构造器和字段读取方法） */
    public record Plan(List<AfterSaleItem> items, BigDecimal total, boolean fullRefund) {
    }
}
