package com.tsuk1.itsmygo.service.aftersale.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.common.order.OrderStatusChangedEvent;
import com.tsuk1.itsmygo.mapper.aftersale.AfterSaleMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSale;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.common.constants.OrderConstants;
import com.tsuk1.itsmygo.common.constants.AfterSaleConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * 售后单状态与订单状态的联动。
 *
 * <p>售后单自己的状态一律走 {@link #cas}（条件更新）；
 * 订单维度维护「售后中」这个单值状态：申请时进入 AFTER_SALE，
 * 售后结束且没有其他进行中售后单时恢复申请前状态。</p>
 */
@Slf4j
@Service
public class AfterSaleStateService {

    private final AfterSaleMapper afterSaleMapper;
    private final OrderMapper orderMapper;
    private final ApplicationEventPublisher eventPublisher;

    public AfterSaleStateService(AfterSaleMapper afterSaleMapper,
                                 OrderMapper orderMapper,
                                 ApplicationEventPublisher eventPublisher) {
        this.afterSaleMapper = afterSaleMapper;
        this.orderMapper = orderMapper;
        this.eventPublisher = eventPublisher;
    }

    /**
     * 售后单状态 CAS：条件更新影响行数为 0，说明别人已经改过状态，直接报「请刷新」。
     * 两个并发的「同意」只有一个能成功，另一个在这里被挡住。
     */
    public void cas(AfterSale afterSale, String from, String to) {
        if (afterSaleMapper.compareAndSetStatus(afterSale.getId(), from, to) == 0) {
            throw new BizException(ResultCode.BAD_REQUEST, "售后单状态已变化，请刷新后重试");
        }
    }

    /**
     * 售后申请后订单进入「售后中」：记录申请前状态，并把订单状态从单值切换过去。
     * 同一订单已有进行中售后单时保持 AFTER_SALE，不覆盖最初的申请前状态。
     */
    public void markOrderAfterSale(Order order) {
        String current = order.getStatus();
        if (OrderConstants.AFTER_SALE.equals(current)) {
            return;
        }
        if (orderMapper.compareAndSetStatus(order.getId(), current, OrderConstants.AFTER_SALE) == 0) {
            throw new BizException(ResultCode.BAD_REQUEST, "订单状态已变化，请刷新后重试");
        }
        orderMapper.update(null, Wrappers.<Order>lambdaUpdate()
                .eq(Order::getId, order.getId())
                .set(Order::getStatusBeforeRefund, current));
        order.setStatus(OrderConstants.AFTER_SALE);
        order.setStatusBeforeRefund(current);
        eventPublisher.publishEvent(new OrderStatusChangedEvent(
                order.getId(), order.getUserId(), current, OrderConstants.AFTER_SALE));
    }

    /**
     * 售后单结束后恢复订单状态：还有进行中的售后单就保持「售后中」，
     * 否则回到申请前状态；整单退完由审核服务直接走「已退款」。
     */
    public void restoreOrderStatusAfterSale(Order order) {
        if (order == null || !OrderConstants.AFTER_SALE.equals(order.getStatus())) {
            return;
        }
        Long open = afterSaleMapper.selectCount(Wrappers.<AfterSale>lambdaQuery()
                .eq(AfterSale::getOrderId, order.getId())
                .in(AfterSale::getStatus, AfterSaleConstants.OPEN_STATUSES));
        if (open != null && open > 0) {
            return;
        }
        String target = order.getStatusBeforeRefund();
        if (!OrderConstants.isRefundable(target)) {
            log.warn("订单 {} 缺少售后前状态，保持售后中", order.getId());
            return;
        }
        if (orderMapper.compareAndSetStatus(order.getId(), OrderConstants.AFTER_SALE, target) == 0) {
            return;
        }
        orderMapper.update(null, Wrappers.<Order>lambdaUpdate()
                .eq(Order::getId, order.getId())
                .set(Order::getStatusBeforeRefund, null));
        order.setStatus(target);
        order.setStatusBeforeRefund(null);
        eventPublisher.publishEvent(new OrderStatusChangedEvent(
                order.getId(), order.getUserId(), OrderConstants.AFTER_SALE, target));
    }
}
