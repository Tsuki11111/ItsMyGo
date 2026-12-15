package com.tsuk1.itsmygo.service.chat;

import com.tsuk1.itsmygo.pojo.dto.chat.ChatCard;

/**
 * 聊天域获取商品 / 订单卡片的端口。
 * 实现放在交易域，避免基础域（聊天）反向依赖交易域的 mapper 与实体。
 */
public interface ChatCardProvider {

    ChatCard.Product productCard(Long productId, Long merchantId);

    ChatCard.Order orderCard(Long orderId, Long merchantId, Long customerUserId);
}
