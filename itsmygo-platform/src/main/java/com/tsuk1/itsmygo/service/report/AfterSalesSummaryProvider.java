package com.tsuk1.itsmygo.service.report;

import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.report.AfterSaleSummaryRow;
import com.tsuk1.itsmygo.pojo.dto.report.ReportData;
import com.tsuk1.itsmygo.pojo.dto.report.ReportQuery;
import com.tsuk1.itsmygo.pojo.dto.report.ReportScope;
import com.tsuk1.itsmygo.pojo.dto.report.ReportType;
import com.tsuk1.itsmygo.mapper.report.DataReportMapper;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 售后汇总：按申请日期或按店铺统计售后单、金额与状态分布。
 *
 * <p>「已退款金额」是这批申请里已经退掉的金额（按申请日期归集），
 * 不是按退款完成日期归集 —— 这样单行能直接看出「申请了多少、退了/处理中多少」。</p>
 */
@Component
public class AfterSalesSummaryProvider implements ReportProvider {

    private static final List<String> DAY_HEADERS = List.of(
            "日期", "售后单数", "申请金额", "已退款金额",
            "仅退款单数", "退货退款单数", "处理中单数", "已驳回单数", "已取消单数");
    private static final List<String> MERCHANT_HEADERS = List.of(
            "店铺ID", "店铺名", "售后单数", "申请金额", "已退款金额",
            "仅退款单数", "退货退款单数", "处理中单数", "已驳回单数", "已取消单数");

    private final DataReportMapper reportMapper;

    public AfterSalesSummaryProvider(DataReportMapper reportMapper) {
        this.reportMapper = reportMapper;
    }

    @Override
    public ReportType type() {
        return ReportType.AFTER_SALES_SUMMARY;
    }

    @Override
    public ReportData data(ReportScope scope, ReportQuery query, int limit) {
        String groupBy = query.groupByOrDefault();
        if ("merchant".equals(groupBy)) {
            if (!scope.admin()) {
                throw new BizException(ResultCode.BAD_REQUEST, "商家端只支持按日汇总售后数据");
            }
            List<AfterSaleSummaryRow> data = reportMapper.afterSaleSummaryByMerchant(
                    query.start(), query.endExclusive(), query.merchantId());
            List<List<Object>> rows = toMerchantRows(data, limit);
            return new ReportData(type().title(), MERCHANT_HEADERS, rows);
        }
        if (!"day".equals(groupBy)) {
            throw new BizException(ResultCode.BAD_REQUEST, "groupBy 只支持 day 或 merchant");
        }

        Map<LocalDate, AfterSaleSummaryRow> byDay = dataByDay(reportMapper.afterSaleSummaryByDay(
                query.start(), query.endExclusive(), query.merchantId()));
        List<List<Object>> rows = new ArrayList<>();
        for (LocalDate day = query.dateFrom(); !day.isAfter(query.dateTo()); day = day.plusDays(1)) {
            List<Object> values = new ArrayList<>();
            values.add(day.toString());
            addMetrics(values, byDay.get(day));
            rows.add(values);
            if (rows.size() >= limit) {
                break;
            }
        }
        return new ReportData(type().title(), DAY_HEADERS, rows);
    }

    private List<List<Object>> toMerchantRows(List<AfterSaleSummaryRow> data, int limit) {
        List<List<Object>> rows = new ArrayList<>(data.size());
        for (AfterSaleSummaryRow row : data) {
            List<Object> values = new ArrayList<>();
            values.add(row.getMerchantId());
            values.add(ReportFormats.text(row.getMerchantName()));
            addMetrics(values, row);
            rows.add(values);
            if (rows.size() >= limit) {
                break;
            }
        }
        return rows;
    }

    private void addMetrics(List<Object> values, AfterSaleSummaryRow row) {
        values.add(ReportFormats.count(row == null ? null : row.getAfterSaleCount()));
        values.add(ReportFormats.money(row == null ? null : row.getApplyAmount()));
        values.add(ReportFormats.money(row == null ? null : row.getRefundAmount()));
        values.add(ReportFormats.count(row == null ? null : row.getRefundOnlyCount()));
        values.add(ReportFormats.count(row == null ? null : row.getReturnRefundCount()));
        values.add(ReportFormats.count(row == null ? null : row.getProcessingCount()));
        values.add(ReportFormats.count(row == null ? null : row.getRejectedCount()));
        values.add(ReportFormats.count(row == null ? null : row.getCancelledCount()));
    }

    private Map<LocalDate, AfterSaleSummaryRow> dataByDay(List<AfterSaleSummaryRow> rows) {
        return rows.stream().collect(java.util.stream.Collectors.toMap(
                AfterSaleSummaryRow::getDay, java.util.function.Function.identity()));
    }
}
