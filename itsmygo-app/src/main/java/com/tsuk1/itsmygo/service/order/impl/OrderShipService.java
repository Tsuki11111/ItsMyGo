package com.tsuk1.itsmygo.service.order.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.TransactionCallbacks;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.chat.ChatOrderNotice;
import com.tsuk1.itsmygo.pojo.dto.order.ShipRequest;
import com.tsuk1.itsmygo.pojo.entity.address.Address;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderStatus;
import com.tsuk1.itsmygo.pojo.vo.order.OrderView;
import com.tsuk1.itsmygo.mapper.address.AddressMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.service.chat.ChatService;
import com.tsuk1.itsmygo.service.notification.NotificationService;
import com.tsuk1.itsmygo.service.order.ShipmentService;
import com.tsuk1.itsmygo.common.constants.MerchantConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/** 发货、确认收货、发货前修改收货地址。 */
@Slf4j
@Service
public class OrderShipService {

    private final OrderMapper orderMapper;
    private final AddressMapper addressMapper;
    private final OrderStateService stateService;
    private final OrderQueryService queryService;
    private final ShipmentService shipmentService;
    private final ChatService chatService;
    private final NotificationService notificationService;

    public OrderShipService(OrderMapper orderMapper,
                            AddressMapper addressMapper,
                            OrderStateService stateService,
                            OrderQueryService queryService,
                            ShipmentService shipmentService,
                            ChatService chatService,
                            NotificationService notificationService) {
        this.orderMapper = orderMapper;
        this.addressMapper = addressMapper;
        this.stateService = stateService;
        this.queryService = queryService;
        this.shipmentService = shipmentService;
        this.chatService = chatService;
        this.notificationService = notificationService;
    }

    /** 管理端发货：只能代发平台自营店订单 */
    @Transactional
    public OrderView ship(Long orderId, ShipRequest request) {
        Order order = queryService.requireExists(orderId);
        // 发货权归店铺：管理端只代发平台自营店订单，第三方店铺必须由商家自己发
        if (!Objects.equals(order.getMerchantId(), MerchantConstants.PLATFORM_MERCHANT_ID)) {
            throw new BizException(ResultCode.FORBIDDEN, "第三方店铺订单由商家自行发货");
        }
        return doShip(order, request);
    }

    @Transactional
    public OrderView shipForMerchant(Long merchantId, Long orderId, ShipRequest request) {
        return doShip(queryService.requireOwnedByMerchant(merchantId, orderId), request);
    }

    @Transactional
    public OrderView confirmReceipt(Long userId, Long orderId) {
        Order order = queryService.requireOwned(userId, orderId);
        stateService.transition(order, OrderStatus.COMPLETED, order::setCompletedAt);
        return queryService.view(order);
    }

    /**
     * 发货前（仅 PAID）修改订单收货地址：复制所选地址的快照到订单，
     * 并给商家发一条 SYSTEM 消息同步新地址；已发货/已关闭拒绝。
     */
    @Transactional
    public OrderView updateShippingAddress(Long userId, Long orderId, Long addressId) {
        Order order = queryService.requireOwned(userId, orderId);
        if (!OrderStatus.PAID.name().equals(order.getStatus())) {
            // 已发货 / 已完成单独提示；其他状态统一提示
            boolean shippedOrCompleted = OrderStatus.SHIPPED.name().equals(order.getStatus())
                    || OrderStatus.COMPLETED.name().equals(order.getStatus());
            String message;
            if (shippedOrCompleted) {
                message = "订单已发货，不能再修改收货地址";
            } else {
                message = "当前订单状态不允许修改收货地址";
            }
            throw new BizException(ResultCode.BAD_REQUEST, message);
        }
        Address address = addressMapper.selectOne(Wrappers.<Address>lambdaQuery()
                .eq(Address::getId, addressId)
                .eq(Address::getUserId, userId));
        if (address == null) {
            throw new BizException(ResultCode.NOT_FOUND, "收货地址不存在");
        }
        order.setReceiver(address.getReceiver());
        order.setPhone(address.getPhone());
        order.setAddress(address.getProvince() + address.getCity()
                + address.getDistrict() + address.getDetail());
        orderMapper.updateById(order);
        Order updated = orderMapper.selectById(orderId);
        // 提交后再通知商家（失败不影响改地址本身）
        ChatOrderNotice notice = new ChatOrderNotice(
                updated.getId(), updated.getOrderNo(), updated.getUserId(), updated.getMerchantId(),
                updated.getTotalAmount(), 0, null,
                updated.getReceiver(), updated.getPhone(), updated.getAddress());
        TransactionCallbacks.afterCommit(() -> {
            try {
                chatService.notifyOrderAddressChanged(notice);
            } catch (Exception e) {
                log.warn("订单 {} 地址已改但通知商家失败：{}",
                        updated.getOrderNo(), e.getMessage(), e);
            }
        });
        return queryService.view(updated);
    }

    private OrderView doShip(Order order, ShipRequest request) {
        stateService.transition(order, OrderStatus.SHIPPED, order::setShippedAt);
        order.setTrackingNo(request.trackingNo());
        orderMapper.updateById(order);
        shipmentService.createForOrder(order);
        notifyBuyerAfterShipped(order);
        return queryService.view(order);
    }

    /** 发货成功后通知下单顾客；事务提交后再发，失败只记日志、不影响发货 */
    private void notifyBuyerAfterShipped(Order order) {
        TransactionCallbacks.afterCommit(() -> {
            try {
                notificationService.notifyUser(order.getUserId(), "ORDER_SHIPPED", "订单已发货",
                        String.format("订单 %s 已发货，物流单号 %s。",
                                order.getOrderNo(), order.getTrackingNo()),
                        "/order/" + order.getId(),
                        "order-shipped:" + order.getOrderNo());
            } catch (Exception e) {
                log.warn("订单 {} 发货成功但通知买家失败（不影响发货）：{}",
                        order.getOrderNo(), e.getMessage(), e);
            }
        });
    }
}
