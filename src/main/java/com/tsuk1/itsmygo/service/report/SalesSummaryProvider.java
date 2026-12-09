package com.tsuk1.itsmygo.service.report;

import com.tsuk1.itsmygo.pojo.dto.report.DayAmountRow;
import com.tsuk1.itsmygo.pojo.dto.report.ReportData;
import com.tsuk1.itsmygo.pojo.dto.report.ReportQuery;
import com.tsuk1.itsmygo.pojo.dto.report.ReportScope;
import com.tsuk1.itsmygo.pojo.dto.report.ReportType;
import com.tsuk1.itsmygo.mapper.report.DataReportMapper;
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

    private static final List<String> HEADERS = List.of(
            "日期", "下单数", "支付订单数", "成交额", "退款额", "净成交额", "客单价");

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
        Map<LocalDate, DayAmountRow> paid = ReportFormats.byDay(reportMapper.dailyPaidSales(
                query.start(), query.endExclusive(), query.merchantId()));
        Map<LocalDate, DayAmountRow> created = ReportFormats.byDay(reportMapper.dailyCreatedOrders(
                query.start(), query.endExclusive(), query.merchantId()));
        Map<LocalDate, DayAmountRow> refunds = ReportFormats.byDay(reportMapper.dailyRefunds(
                query.start(), query.endExclusive(), query.merchantId()));

        List<List<Object>> rows = new ArrayList<>();
        for (LocalDate day = query.dateFrom(); !day.isAfter(query.dateTo()); day = day.plusDays(1)) {
            DayAmountRow paidRow = paid.get(day);
            DayAmountRow createdRow = created.get(day);
            DayAmountRow refundRow = refunds.get(day);

            BigDecimal gmv = ReportFormats.money(paidRow == null ? null : paidRow.getAmount());
            BigDecimal refund = ReportFormats.money(
                    refundRow == null ? null : refundRow.getAmount());
            long paidCount = ReportFormats.count(paidRow == null ? null : paidRow.getCount());
            long orderCount = ReportFormats.count(createdRow == null ? null : createdRow.getCount());
            BigDecimal avg = paidCount == 0 ? ReportFormats.money(null)
                    : gmv.divide(BigDecimal.valueOf(paidCount), 2, java.math.RoundingMode.HALF_UP);

            rows.add(List.of(day.toString(), orderCount, paidCount, gmv, refund,
                    gmv.subtract(refund), avg));
            if (rows.size() >= limit) {
                break;
            }
        }
        return new ReportData(type().title(), HEADERS, rows);
    }
}
