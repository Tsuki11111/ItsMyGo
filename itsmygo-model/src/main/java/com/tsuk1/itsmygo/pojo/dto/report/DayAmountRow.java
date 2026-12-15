package com.tsuk1.itsmygo.pojo.dto.report;

import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/** 按日聚合行：订单数 / 成交额 / 退款额都复用它，没用到的字段留空。 */
@Data
public class DayAmountRow {

    private LocalDate day;

    private BigDecimal amount;

    private Long count;
}
