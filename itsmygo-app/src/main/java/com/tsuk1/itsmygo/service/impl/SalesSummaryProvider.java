package com.tsuk1.itsmygo.service.impl;

import com.tsuk1.itsmygo.dto.DayAmountRow;
import com.tsuk1.itsmygo.dto.ReportData;
import com.tsuk1.itsmygo.dto.ReportQuery;
import com.tsuk1.itsmygo.dto.ReportScope;
import com.tsuk1.itsmygo.enums.ReportType;
import com.tsuk1.itsmygo.mapper.DataReportMapper;
import com.tsuk1.itsmygo.common.constants.ReportConstants;
import com.tsuk1.itsmygo.service.ReportProvider;
import com.tsuk1.itsmygo.util.ReportFormatUtils;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 销售汇总（按日）：下单 / 支付 / 成交额 / 退款额 / 客单价。
 *
 * <p>区间内每一天都输出一行（无数据补 0），方便直接做趋势图或透视表。</p>
 */
@Component
public class SalesSummaryProvider implements ReportProvider {

    private final DataReportMapper reportMapper;

    public SalesSummaryProvider(DataReportMapper reportMapper) {
        this.reportMapper = reportMapper;
    }

    @Override
    public ReportType type() {
        return ReportType.SALES_SUMMARY;
    }

    @Override
    public ReportData data(ReportScope scope, ReportQuery query, int limit) {
        Map<LocalDate, DayAmountRow> paid = ReportFormatUtils.byDay(reportMapper.dailyPaidSales(
                query.start(), query.endExclusive(), query.merchantId()));
        Map<LocalDate, DayAmountRow> created = ReportFormatUtils.byDay(reportMapper.dailyCreatedOrders(
                query.start(), query.endExclusive(), query.merchantId()));
        Map<LocalDate, DayAmountRow> refunds = ReportFormatUtils.byDay(reportMapper.dailyRefunds(
                query.start(), query.endExclusive(), query.merchantId()));

        List<List<Object>> rows = new ArrayList<>();
        for (LocalDate day = query.dateFrom(); !day.isAfter(query.dateTo()); day = day.plusDays(1)) {
            DayAmountRow paidRow = paid.get(day);
            DayAmountRow createdRow = created.get(day);
            DayAmountRow refundRow = refunds.get(day);

            BigDecimal gmv = ReportFormatUtils.money(paidRow == null ? null : paidRow.getAmount());
            BigDecimal refund = ReportFormatUtils.money(
                    refundRow == null ? null : refundRow.getAmount());
            long paidCount = ReportFormatUtils.count(paidRow == null ? null : paidRow.getCount());
            long orderCount = ReportFormatUtils.count(createdRow == null ? null : createdRow.getCount());
            BigDecimal avg = paidCount == 0 ? ReportFormatUtils.money(null)
                    : gmv.divide(BigDecimal.valueOf(paidCount), 2, java.math.RoundingMode.HALF_UP);

            rows.add(List.of(day.toString(), orderCount, paidCount, gmv, refund,
                    gmv.subtract(refund), avg));
            if (rows.size() >= limit) {
                break;
            }
        }
        return new ReportData(type().title(), ReportConstants.SALES_SUMMARY_HEADERS, rows);
    }
}
