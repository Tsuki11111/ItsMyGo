package com.tsuk1.itsmygo.service.report;

import com.tsuk1.itsmygo.pojo.dto.report.ProductSalesRow;
import com.tsuk1.itsmygo.pojo.dto.report.ReportData;
import com.tsuk1.itsmygo.pojo.dto.report.ReportQuery;
import com.tsuk1.itsmygo.pojo.dto.report.ReportScope;
import com.tsuk1.itsmygo.pojo.dto.report.ReportType;
import com.tsuk1.itsmygo.mapper.report.DataReportMapper;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 商品销售（按商品 / SKU）：销量、销售额、退款与当前库存。
 *
 * <p>平台版多一列「店铺」；商家版只查本店，不显示店铺列。</p>
 */
@Component
public class ProductSalesProvider implements ReportProvider {

    private static final List<String> ADMIN_HEADERS = List.of(
            "店铺", "商品ID", "商品名", "SKU ID", "规格",
            "销量", "销售额", "退款件数", "退款金额", "当前库存");
    private static final List<String> MERCHANT_HEADERS = List.of(
            "商品ID", "商品名", "SKU ID", "规格",
            "销量", "销售额", "退款件数", "退款金额", "当前库存");

    private final DataReportMapper reportMapper;

    public ProductSalesProvider(DataReportMapper reportMapper) {
        this.reportMapper = reportMapper;
    }

    @Override
    public ReportType type() {
        return ReportType.PRODUCT_SALES;
    }

    @Override
    public ReportData data(ReportScope scope, ReportQuery query, int limit) {
        List<ProductSalesRow> data = reportMapper.productSales(
                query.start(), query.endExclusive(), query.merchantId(), limit);
        List<List<Object>> rows = new ArrayList<>(data.size());
        for (ProductSalesRow row : data) {
            List<Object> values = new ArrayList<>();
            if (scope.admin()) {
                values.add(ReportFormats.text(row.getMerchantName()));
            }
            values.add(row.getProductId());
            values.add(ReportFormats.text(row.getProductName()));
            values.add(row.getSkuId());
            values.add(ReportFormats.text(row.getSpecText()));
            values.add(ReportFormats.count(row.getQuantity()));
            values.add(ReportFormats.money(row.getSalesAmount()));
            values.add(ReportFormats.count(row.getRefundQuantity()));
            values.add(ReportFormats.money(row.getRefundAmount()));
            values.add(row.getStock() == null ? "" : row.getStock());
            rows.add(values);
        }
        return new ReportData(type().title(), scope.admin() ? ADMIN_HEADERS : MERCHANT_HEADERS, rows);
    }
}
