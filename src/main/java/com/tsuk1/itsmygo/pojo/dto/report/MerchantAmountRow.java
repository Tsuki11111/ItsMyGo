package com.tsuk1.itsmygo.pojo.dto.report;

import lombok.Data;

import java.math.BigDecimal;

/** 按店铺聚合行：订单数 / 成交额 / 退款额 / 售后单数 / 在售商品数共用。 */
@Data
public class MerchantAmountRow {

    private Long merchantId;

    private BigDecimal amount;

    private Long count;
}
