package com.tsuk1.itsmygo.pojo.dto.chat;

import java.math.BigDecimal;

/** 订单域发给聊天域的通知快照，聊天域不直接依赖订单实体与订单 mapper。 */
public record ChatOrderNotice(
        Long orderId,
        String orderNo,
        Long userId,
        Long merchantId,
        BigDecimal totalAmount,
        int itemCount,
        String firstProductName,
        String receiver,
        String phone,
        String address) {
}
