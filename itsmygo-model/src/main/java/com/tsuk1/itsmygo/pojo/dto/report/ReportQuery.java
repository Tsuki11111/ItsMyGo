package com.tsuk1.itsmygo.pojo.dto.report;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 报表查询条件。
 *
 * <p>校验放在 {@code ReportServiceImpl}，这里只提供日期换算，
 * 避免 DTO 里抛异常导致参数绑定阶段报错难以定位。</p>
 */
public record ReportQuery(LocalDate dateFrom, LocalDate dateTo, Long merchantId, String groupBy) {

    public LocalDateTime start() {
        return dateFrom.atStartOfDay();
    }

    /** 右开区间：dateTo 当天也要包含进来 */
    public LocalDateTime endExclusive() {
        return dateTo.plusDays(1).atStartOfDay();
    }

    /** 空值默认按日；只接受 day / merchant */
    public String groupByOrDefault() {
        return groupBy == null || groupBy.isBlank() ? "day" : groupBy.trim().toLowerCase();
    }
}
