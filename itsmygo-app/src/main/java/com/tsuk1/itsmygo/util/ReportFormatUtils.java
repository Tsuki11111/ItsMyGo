package com.tsuk1.itsmygo.util;

import com.tsuk1.itsmygo.dto.DayAmountRow;
import com.tsuk1.itsmygo.dto.MerchantAmountRow;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 报表提供者共用的金额 / 空值处理。 */
public final class ReportFormatUtils {

    private ReportFormatUtils() {
    }

    public static BigDecimal money(BigDecimal value) {
        return value == null ? BigDecimal.ZERO.setScale(2) : value.setScale(2, RoundingMode.HALF_UP);
    }

    public static long count(Long value) {
        return value == null ? 0L : value;
    }

    public static String text(String value) {
        return value == null ? "" : value;
    }

    public static String date(LocalDate value) {
        return value == null ? "" : value.toString();
    }

    public static Map<LocalDate, DayAmountRow> byDay(List<DayAmountRow> rows) {
        return rows.stream().collect(Collectors.toMap(DayAmountRow::getDay, Function.identity()));
    }

    public static Map<Long, MerchantAmountRow> byMerchant(List<MerchantAmountRow> rows) {
        return rows.stream().collect(Collectors.toMap(MerchantAmountRow::getMerchantId,
                Function.identity()));
    }
}
