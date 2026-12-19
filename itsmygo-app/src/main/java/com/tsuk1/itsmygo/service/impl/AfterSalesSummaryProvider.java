package com.tsuk1.itsmygo.service.impl;

import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.dto.AfterSaleSummaryRow;
import com.tsuk1.itsmygo.dto.ReportData;
import com.tsuk1.itsmygo.dto.ReportQuery;
import com.tsuk1.itsmygo.dto.ReportScope;
import com.tsuk1.itsmygo.enums.ReportType;
import com.tsuk1.itsmygo.mapper.DataReportMapper;
import com.tsuk1.itsmygo.common.constants.ReportConstants;
import com.tsuk1.itsmygo.service.ReportProvider;
import com.tsuk1.itsmygo.util.ReportFormatUtils;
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
            return new ReportData(type().title(), ReportConstants.AFTER_SALES_MERCHANT_HEADERS, rows);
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
        return new ReportData(type().title(), ReportConstants.AFTER_SALES_DAY_HEADERS, rows);
    }

    private List<List<Object>> toMerchantRows(List<AfterSaleSummaryRow> data, int limit) {
        List<List<Object>> rows = new ArrayList<>(data.size());
        for (AfterSaleSummaryRow row : data) {
            List<Object> values = new ArrayList<>();
            values.add(row.getMerchantId());
            values.add(ReportFormatUtils.text(row.getMerchantName()));
            addMetrics(values, row);
            rows.add(values);
            if (rows.size() >= limit) {
                break;
            }
        }
        return rows;
    }

    private void addMetrics(List<Object> values, AfterSaleSummaryRow row) {
        values.add(ReportFormatUtils.count(row == null ? null : row.getAfterSaleCount()));
        values.add(ReportFormatUtils.money(row == null ? null : row.getApplyAmount()));
        values.add(ReportFormatUtils.money(row == null ? null : row.getRefundAmount()));
        values.add(ReportFormatUtils.count(row == null ? null : row.getRefundOnlyCount()));
        values.add(ReportFormatUtils.count(row == null ? null : row.getReturnRefundCount()));
        values.add(ReportFormatUtils.count(row == null ? null : row.getProcessingCount()));
        values.add(ReportFormatUtils.count(row == null ? null : row.getRejectedCount()));
        values.add(ReportFormatUtils.count(row == null ? null : row.getCancelledCount()));
    }

    private Map<LocalDate, AfterSaleSummaryRow> dataByDay(List<AfterSaleSummaryRow> rows) {
        return rows.stream().collect(java.util.stream.Collectors.toMap(
                AfterSaleSummaryRow::getDay, java.util.function.Function.identity()));
    }
}
