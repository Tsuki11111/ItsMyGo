package com.tsuk1.itsmygo.service.order.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderStatus;
import com.tsuk1.itsmygo.pojo.entity.order.Payment;
import com.tsuk1.itsmygo.pojo.vo.order.OrderView;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.mapper.order.PaymentMapper;
import com.tsuk1.itsmygo.service.order.ShipmentService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 申请 / 同意 / 驳回退款（顾客、商家、管理端共用同一套流转）。 */
@Service
public class OrderRefundService {

    private final OrderMapper orderMapper;
    private final PaymentMapper paymentMapper;
    private final OrderStateService stateService;
    private final ShipmentService shipmentService;
    private final OrderQueryService queryService;

    public OrderRefundService(OrderMapper orderMapper,
                              PaymentMapper paymentMapper,
                              OrderStateService stateService,
                              ShipmentService shipmentService,
                              OrderQueryService queryService) {
        this.orderMapper = orderMapper;
        this.paymentMapper = paymentMapper;
        this.stateService = stateService;
        this.shipmentService = shipmentService;
        this.queryService = queryService;
    }

    @Transactional
    public OrderView applyRefund(Long userId, Long orderId) {
        return applyRefund(userId, orderId, "");
    }

    @Transactional
    public OrderView applyRefund(Long userId, Long orderId, String reason) {
        Order order = queryService.requireOwned(userId, orderId);
        OrderStatus current = OrderStatus.valueOf(order.getStatus());
        if (!current.refundable()) {
            throw new BizException(ResultCode.BAD_REQUEST,
                    "订单当前是「" + current.label() + "」，不能申请退款");
        }

        // 先记下申请前的状态 —— 管理员驳回时要回退到它。
        // 必须在 transition 之前设置：transition 内部的 updateById 会一并写进去。
        order.setStatusBeforeRefund(current.name());
        order.setRefundReason(reason == null ? "" : reason.trim());
        order.setRefundAppliedAt(LocalDateTime.now());
        stateService.transition(order, OrderStatus.REFUNDING, t -> { });
        // updateById 不会把字段写成 null；重新申请时显式清掉上一次的处理时间
        orderMapper.update(null, Wrappers.<Order>lambdaUpdate()
                .eq(Order::getId, order.getId())
                .set(Order::getRefundHandledAt, null));
        order.setRefundHandledAt(null);
        return queryService.view(order);
    }

    @Transactional
    public OrderView approveRefund(Long orderId) {
        return doApproveRefund(queryService.requireExists(orderId));
    }

    @Transactional
    public OrderView approveRefundForMerchant(Long merchantId, Long orderId) {
        return doApproveRefund(queryService.requireOwnedByMerchant(merchantId, orderId));
    }

    private OrderView doApproveRefund(Order order) {
        if (OrderStatus.valueOf(order.getStatus()) != OrderStatus.REFUNDING) {
            throw new BizException(ResultCode.BAD_REQUEST, "该订单没有待处理的退款申请");
        }

        order.setRefundHandledAt(LocalDateTime.now());
        stateService.transition(order, OrderStatus.REFUNDED, t -> { });

        // 钱退回去了，货也要退回来
        stateService.restoreStock(order);
        stateService.restoreCoupon(order);

        // 支付流水同步置为已退款（这是退款真正的凭据）
        Payment payment = paymentMapper.selectOne(
                Wrappers.<Payment>lambdaQuery().eq(Payment::getOrderId, order.getId()));
        if (payment != null) {
            payment.setStatus(Payment.STATUS_REFUNDED);
            payment.setRefundedAt(LocalDateTime.now());
            paymentMapper.updateById(payment);
        }

        order.setStatusBeforeRefund(null);
        // updateById 不会写 null：显式清掉申请前状态，同时落处理时间
        orderMapper.update(null, Wrappers.<Order>lambdaUpdate()
                .eq(Order::getId, order.getId())
                .set(Order::getStatusBeforeRefund, null)
                .set(Order::getRefundHandledAt, order.getRefundHandledAt()));
        // 退款通过后，物流模拟停止（已送达的保持已送达）
        shipmentService.cancelForOrder(order.getId());
        return queryService.view(order);
    }

    @Transactional
    public OrderView rejectRefund(Long orderId) {
        return doRejectRefund(queryService.requireExists(orderId));
    }

    @Transactional
    public OrderView rejectRefundForMerchant(Long merchantId, Long orderId) {
        return doRejectRefund(queryService.requireOwnedByMerchant(merchantId, orderId));
    }

    private OrderView doRejectRefund(Order order) {
        if (OrderStatus.valueOf(order.getStatus()) != OrderStatus.REFUNDING) {
            throw new BizException(ResultCode.BAD_REQUEST, "该订单没有待处理的退款申请");
        }
        String before = order.getStatusBeforeRefund();
        if (before == null) {
            // 理论上不会发生；真发生了说明数据坏了，别猜，直接拒绝
            throw new BizException(ResultCode.INTERNAL_ERROR, "订单缺少退款前的状态，无法驳回");
        }

        order.setRefundHandledAt(LocalDateTime.now());
        stateService.transition(order, OrderStatus.valueOf(before), t -> { });
        order.setStatusBeforeRefund(null);
        orderMapper.update(null, Wrappers.<Order>lambdaUpdate()
                .eq(Order::getId, order.getId())
                .set(Order::getStatusBeforeRefund, null)
                .set(Order::getRefundHandledAt, order.getRefundHandledAt()));
        return queryService.view(order);
    }
}
