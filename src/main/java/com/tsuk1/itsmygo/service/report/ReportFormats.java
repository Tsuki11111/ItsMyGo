package com.tsuk1.itsmygo.service.report;

import com.tsuk1.itsmygo.pojo.dto.report.DayAmountRow;
import com.tsuk1.itsmygo.pojo.dto.report.MerchantAmountRow;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 报表提供者共用的金额 / 空值处理。 */
final class ReportFormats {

    private ReportFormats() {
    }

    static BigDecimal money(BigDecimal value) {
        return value == null ? BigDecimal.ZERO.setScale(2) : value.setScale(2, RoundingMode.HALF_UP);
    }

    static long count(Long value) {
        return value == null ? 0L : value;
    }

    static String text(String value) {
        return value == null ? "" : value;
    }

    static String date(LocalDate value) {
        return value == null ? "" : value.toString();
    }

    static Map<LocalDate, DayAmountRow> byDay(List<DayAmountRow> rows) {
        return rows.stream().collect(Collectors.toMap(DayAmountRow::getDay, Function.identity()));
    }

    static Map<Long, MerchantAmountRow> byMerchant(List<MerchantAmountRow> rows) {
        return rows.stream().collect(Collectors.toMap(MerchantAmountRow::getMerchantId,
                Function.identity()));
    }
}
