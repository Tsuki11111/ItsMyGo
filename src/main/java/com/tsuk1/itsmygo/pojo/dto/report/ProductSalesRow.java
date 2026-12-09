package com.tsuk1.itsmygo.pojo.dto.report;

import lombok.Data;

import java.math.BigDecimal;

/** 商品销售聚合行（ReportMapper 用）。金额是订单项快照口径，不是当前商品价格。 */
@Data
public class ProductSalesRow {

    private Long merchantId;

    private String merchantName;

    private Long productId;

    private String productName;

    private Long skuId;

    private String specText;

    private Long quantity;

    private BigDecimal salesAmount;

    private Long refundQuantity;

    private BigDecimal refundAmount;

    /** 当前库存；SKU 被删除时为空 */
    private Integer stock;
}
