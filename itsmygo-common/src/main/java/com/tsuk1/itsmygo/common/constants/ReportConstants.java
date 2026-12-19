package com.tsuk1.itsmygo.common.constants;

import java.time.ZoneId;
import java.util.List;
import java.util.regex.Pattern;

/** 报表常量：导出上限、表头、CSV / Excel 细节与统计口径。 */
public final class ReportConstants {

    /** 单次导出上限，与订单导出一致 */
    public static final int MAX_ROWS = 5000;
    /** 页面预览上限 */
    public static final int PREVIEW_ROWS = 200;
    /** 日期跨度上限（含首尾） */
    public static final int MAX_DAYS = 366;

    public static final List<String> AFTER_SALES_DAY_HEADERS = List.of(
            "日期", "售后单数", "申请金额", "已退款金额", "仅退款单数", "退货退款单数", "处理中单数", "已驳回单数", "已取消单数");

    public static final List<String> AFTER_SALES_MERCHANT_HEADERS = List.of(
            "店铺ID", "店铺名", "售后单数", "申请金额", "已退款金额", "仅退款单数", "退货退款单数", "处理中单数", "已驳回单数", "已取消单数");

    public static final List<String> MERCHANT_SUMMARY_HEADERS = List.of(
            "店铺ID", "店铺名", "店铺状态", "下单数", "支付订单数", "成交额", "退款额", "净成交额", "售后单数", "在售商品数");

    public static final List<String> PRODUCT_SALES_ADMIN_HEADERS = List.of(
            "店铺", "商品ID", "商品名", "SKU ID", "规格", "销量", "销售额", "退款件数", "退款金额", "当前库存");

    public static final List<String> PRODUCT_SALES_MERCHANT_HEADERS = List.of(
            "商品ID", "商品名", "SKU ID", "规格", "销量", "销售额", "退款件数", "退款金额", "当前库存");

    public static final List<String> SALES_SUMMARY_HEADERS = List.of(
            "日期", "下单数", "支付订单数", "成交额", "退款额", "净成交额", "客单价");

    public static final byte[] CSV_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    public static final String CSV_LINE_END = "\r\n";
    public static final int SHEET_NAME_MAX = 31;

    public static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    public static final int TOP_N = 3;
    public static final Pattern MONTH_PATTERN = Pattern.compile("\\d{4}-\\d{2}");
    public static final Pattern YEAR_PATTERN = Pattern.compile("\\d{4}");
    public static final int LOW_STOCK_LIMIT = 6;

    private ReportConstants() {
    }
}
