package com.tsuk1.itsmygo.service.order.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.TransactionCallbacks;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.chat.ChatOrderNotice;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;
import com.tsuk1.itsmygo.pojo.entity.order.OrderStatus;
import com.tsuk1.itsmygo.pojo.entity.order.Payment;
import com.tsuk1.itsmygo.pojo.vo.order.OrderView;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.mapper.order.PaymentMapper;
import com.tsuk1.itsmygo.service.chat.ChatService;
import com.tsuk1.itsmygo.service.notification.NotificationService;
import com.tsuk1.itsmygo.common.constants.OrderConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 模拟支付：状态转 PAID、落支付流水、提交后通知商家。 */
@Slf4j
@Service
public class OrderPaymentService {

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final PaymentMapper paymentMapper;
    private final OrderStateService stateService;
    private final OrderQueryService queryService;
    private final ChatService chatService;
    private final NotificationService notificationService;
    private final OrderNoGenerator orderNoGenerator;

    public OrderPaymentService(OrderMapper orderMapper,
                               OrderItemMapper orderItemMapper,
                               PaymentMapper paymentMapper,
                               OrderStateService stateService,
                               OrderQueryService queryService,
                               ChatService chatService,
                               NotificationService notificationService,
                               OrderNoGenerator orderNoGenerator) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.paymentMapper = paymentMapper;
        this.stateService = stateService;
        this.queryService = queryService;
        this.chatService = chatService;
        this.notificationService = notificationService;
        this.orderNoGenerator = orderNoGenerator;
    }

    @Transactional
    public OrderView pay(Long userId, Long orderId) {
        Order order = queryService.requireOwned(userId, orderId);
        if (OrderStatus.CREATING.name().equals(order.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "订单创建中，请稍后支付");
        }
        if (OrderStatus.CREATE_FAILED.name().equals(order.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "订单创建失败，请重新下单");
        }
        stateService.transition(order, OrderStatus.PAID, order::setPaidAt);

        // 落支付流水。uk_order_id 是数据库层兜底：即使有并发请求绕过了状态机，
        // 第二条也会撞唯一索引，绝不会出现「一个订单两条成功支付记录」。
        Payment payment = new Payment();
        payment.setPaymentNo(orderNoGenerator.nextPaymentNo());
        payment.setOrderId(order.getId());
        payment.setOrderNo(order.getOrderNo());
        payment.setUserId(userId);
        payment.setAmount(order.getTotalAmount());
        payment.setMethod("MOCK");
        payment.setStatus(OrderConstants.STATUS_SUCCESS);
        payment.setPaidAt(order.getPaidAt());
        paymentMapper.insert(payment);

        // 支付成功后通知商家发货：事务提交后再发（失败不能影响支付结果）
        notifyMerchantAfterPaid(order);

        return queryService.view(order);
    }

    /** 提交后通知商家 + 给顾客发订单确认卡；失败只记日志、不影响支付 */
    private void notifyMerchantAfterPaid(Order order) {
        List<OrderItem> items = orderItemMapper.selectList(Wrappers.<OrderItem>lambdaQuery()
                .eq(OrderItem::getOrderId, order.getId())
                .orderByAsc(OrderItem::getId));
        ChatOrderNotice notice = new ChatOrderNotice(
                order.getId(), order.getOrderNo(), order.getUserId(), order.getMerchantId(),
                order.getTotalAmount(), items.size(),
                items.isEmpty() ? null : items.get(0).getProductName(),
                order.getReceiver(), order.getPhone(), order.getAddress());
        TransactionCallbacks.afterCommit(() -> {
            try {
                chatService.notifyOrderPaid(notice);
            } catch (Exception e) {
                log.warn("订单 {} 支付成功但通知商家失败（不影响支付）：{}",
                        order.getOrderNo(), e.getMessage(), e);
            }
            try {
                chatService.sendOrderConfirmRequest(notice);
            } catch (Exception e) {
                log.warn("订单 {} 支付成功但发送订单确认卡失败（不影响支付）：{}",
                        order.getOrderNo(), e.getMessage(), e);
            }
            try {
                notificationService.notifyMerchant(order.getMerchantId(), "ORDER_PAID", "新订单待发货",
                        String.format("订单 %s 已支付，金额 ¥%s，请及时发货。",
                                order.getOrderNo(), order.getTotalAmount()),
                        "/merchant/orders?orderId=" + order.getId(),
                        "/admin/orders?orderId=" + order.getId(),
                        "order-paid:" + order.getOrderNo());
            } catch (Exception e) {
                log.warn("订单 {} 支付成功但写通知失败（不影响支付）：{}",
                        order.getOrderNo(), e.getMessage(), e);
            }
        });
    }
}
