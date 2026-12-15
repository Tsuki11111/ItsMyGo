package com.tsuk1.itsmygo.pojo.dto.report;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 售后汇总行：按日与按店铺两种模式共用。
 *
 * <p>按日模式 day 有值；按店铺模式 merchantId / merchantName 有值。</p>
 */
@Data
public class AfterSaleSummaryRow {

    private LocalDate day;

    private Long merchantId;

    private String merchantName;

    private Long afterSaleCount;

    private BigDecimal applyAmount;

    private BigDecimal refundAmount;

    private Long refundOnlyCount;

    private Long returnRefundCount;

    private Long processingCount;

    private Long rejectedCount;

    private Long cancelledCount;
}
