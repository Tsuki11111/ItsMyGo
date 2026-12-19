package com.tsuk1.itsmygo.service.order.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.mapper.product.ProductMapper;
import com.tsuk1.itsmygo.pojo.dto.chat.ChatCard;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;
import com.tsuk1.itsmygo.pojo.entity.order.OrderStatus;
import com.tsuk1.itsmygo.pojo.entity.product.Product;
import com.tsuk1.itsmygo.service.chat.ChatCardProvider;
import org.springframework.stereotype.Service;

import java.util.Objects;

/** 聊天卡片查询端口的交易域实现。 */
@Service
public class ChatCardProviderImpl implements ChatCardProvider {

    private final ProductMapper productMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;

    public ChatCardProviderImpl(ProductMapper productMapper,
                                OrderMapper orderMapper,
                                OrderItemMapper orderItemMapper) {
        this.productMapper = productMapper;
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
    }

    @Override
    public ChatCard.Product productCard(Long productId, Long merchantId) {
        Product product = productMapper.selectById(productId);
        if (product == null || !Objects.equals(product.getMerchantId(), merchantId)) {
            throw new BizException(ResultCode.NOT_FOUND, "商品不存在");
        }
        return new ChatCard.Product(product.getId(), product.getName(), product.getMainImage(),
                product.getPrice(), product.getMerchantId(), product.getStatus());
    }

    @Override
    public ChatCard.Order orderCard(Long orderId, Long merchantId, Long customerUserId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null
                || !Objects.equals(order.getMerchantId(), merchantId)
                || !Objects.equals(order.getUserId(), customerUserId)) {
            throw new BizException(ResultCode.NOT_FOUND, "订单不存在");
        }
        OrderItem first = orderItemMapper.selectOne(Wrappers.<OrderItem>lambdaQuery()
                .eq(OrderItem::getOrderId, order.getId())
                .orderByAsc(OrderItem::getId)
                .last("LIMIT 1"));
        String statusLabel;
        try {
            statusLabel = OrderStatus.valueOf(order.getStatus()).label();
        } catch (IllegalArgumentException e) {
            statusLabel = order.getStatus();
        }
        return new ChatCard.Order(order.getId(), order.getOrderNo(), order.getStatus(), statusLabel,
                order.getTotalAmount(),
                first == null ? "" : first.getProductName(),
                first == null ? "" : first.getProductImage());
    }
}
