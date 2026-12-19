package com.tsuk1.itsmygo.service.impl;

import com.tsuk1.itsmygo.dto.ProductSalesRow;
import com.tsuk1.itsmygo.dto.ReportData;
import com.tsuk1.itsmygo.dto.ReportQuery;
import com.tsuk1.itsmygo.dto.ReportScope;
import com.tsuk1.itsmygo.enums.ReportType;
import com.tsuk1.itsmygo.mapper.DataReportMapper;
import com.tsuk1.itsmygo.common.constants.ReportConstants;
import com.tsuk1.itsmygo.service.ReportProvider;
import com.tsuk1.itsmygo.util.ReportFormatUtils;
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
                values.add(ReportFormatUtils.text(row.getMerchantName()));
            }
            values.add(row.getProductId());
            values.add(ReportFormatUtils.text(row.getProductName()));
            values.add(row.getSkuId());
            values.add(ReportFormatUtils.text(row.getSpecText()));
            values.add(ReportFormatUtils.count(row.getQuantity()));
            values.add(ReportFormatUtils.money(row.getSalesAmount()));
            values.add(ReportFormatUtils.count(row.getRefundQuantity()));
            values.add(ReportFormatUtils.money(row.getRefundAmount()));
            values.add(row.getStock() == null ? "" : row.getStock());
            rows.add(values);
        }
        return new ReportData(type().title(), scope.admin() ? ReportConstants.PRODUCT_SALES_ADMIN_HEADERS : ReportConstants.PRODUCT_SALES_MERCHANT_HEADERS, rows);
    }
}
