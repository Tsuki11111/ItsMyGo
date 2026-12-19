package com.tsuk1.itsmygo.service.impl;

import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.dto.MerchantAmountRow;
import com.tsuk1.itsmygo.dto.ReportData;
import com.tsuk1.itsmygo.dto.ReportQuery;
import com.tsuk1.itsmygo.dto.ReportScope;
import com.tsuk1.itsmygo.enums.ReportType;
import com.tsuk1.itsmygo.entity.Merchant;
import com.tsuk1.itsmygo.mapper.MerchantMapper;
import com.tsuk1.itsmygo.mapper.DataReportMapper;
import com.tsuk1.itsmygo.common.constants.ReportConstants;
import com.tsuk1.itsmygo.common.constants.MerchantConstants;
import com.tsuk1.itsmygo.service.ReportProvider;
import com.tsuk1.itsmygo.util.ReportFormatUtils;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 商户经营汇总（仅平台）：按店铺汇总订单、成交、退款、售后与在售商品。
 *
 * <p>包含全部店铺（含未审核 / 已禁用），用「店铺状态」列区分；
 * 没有交易的店铺也会输出 0 值行，便于看到完整商户盘子。</p>
 */
@Component
public class MerchantSummaryProvider implements ReportProvider {

    private final DataReportMapper reportMapper;
    private final MerchantMapper merchantMapper;

    public MerchantSummaryProvider(DataReportMapper reportMapper, MerchantMapper merchantMapper) {
        this.reportMapper = reportMapper;
        this.merchantMapper = merchantMapper;
    }

    @Override
    public ReportType type() {
        return ReportType.MERCHANT_SUMMARY;
    }

    @Override
    public ReportData data(ReportScope scope, ReportQuery query, int limit) {
        if (!scope.admin()) {
            throw new BizException(ResultCode.FORBIDDEN, "商户经营汇总仅平台管理端可用");
        }

        Map<Long, MerchantAmountRow> created = ReportFormatUtils.byMerchant(
                reportMapper.merchantCreatedOrders(query.start(), query.endExclusive()));
        Map<Long, MerchantAmountRow> paid = ReportFormatUtils.byMerchant(
                reportMapper.merchantPaidSales(query.start(), query.endExclusive()));
        Map<Long, MerchantAmountRow> refunds = ReportFormatUtils.byMerchant(
                reportMapper.merchantRefunds(query.start(), query.endExclusive()));
        Map<Long, MerchantAmountRow> afterSales = ReportFormatUtils.byMerchant(
                reportMapper.merchantAfterSaleCounts(query.start(), query.endExclusive()));
        Map<Long, MerchantAmountRow> onSale = ReportFormatUtils.byMerchant(
                reportMapper.merchantOnSaleProducts());

        List<Summary> summaries = new ArrayList<>();
        for (Merchant merchant : merchantMapper.selectList(null)) {
            Long id = merchant.getId();
            BigDecimal gmv = ReportFormatUtils.money(amountOf(paid.get(id)));
            BigDecimal refund = ReportFormatUtils.money(amountOf(refunds.get(id)));
            summaries.add(new Summary(
                    id,
                    ReportFormatUtils.text(merchant.getName()),
                    statusLabel(merchant.getStatus()),
                    ReportFormatUtils.count(countOf(created.get(id))),
                    ReportFormatUtils.count(countOf(paid.get(id))),
                    gmv,
                    refund,
                    gmv.subtract(refund),
                    ReportFormatUtils.count(countOf(afterSales.get(id))),
                    ReportFormatUtils.count(countOf(onSale.get(id)))));
        }

        summaries.sort(Comparator.comparing(Summary::gmv).reversed()
                .thenComparing(Summary::merchantId));

        List<List<Object>> rows = new ArrayList<>(summaries.size());
        for (Summary summary : summaries) {
            rows.add(List.of(summary.merchantId(), summary.name(), summary.status(),
                    summary.orderCount(), summary.paidOrderCount(), summary.gmv(),
                    summary.refundAmount(), summary.netAmount(), summary.afterSaleCount(),
                    summary.onSaleProducts()));
            if (rows.size() >= limit) {
                break;
            }
        }
        return new ReportData(type().title(), ReportConstants.MERCHANT_SUMMARY_HEADERS, rows);
    }

    private BigDecimal amountOf(MerchantAmountRow row) {
        return row == null ? null : row.getAmount();
    }

    private Long countOf(MerchantAmountRow row) {
        return row == null ? null : row.getCount();
    }

    private String statusLabel(String status) {
        if (MerchantConstants.PENDING.equals(status)) {
            return "待审核";
        }
        if (MerchantConstants.ACTIVE.equals(status)) {
            return "营业中";
        }
        if (MerchantConstants.REJECTED.equals(status)) {
            return "已驳回";
        }
        if (MerchantConstants.DISABLED.equals(status)) {
            return "已禁用";
        }
        return ReportFormatUtils.text(status);
    }

    private record Summary(Long merchantId, String name, String status,
                           long orderCount, long paidOrderCount,
                           BigDecimal gmv, BigDecimal refundAmount, BigDecimal netAmount,
                           long afterSaleCount, long onSaleProducts) {
    }
}
