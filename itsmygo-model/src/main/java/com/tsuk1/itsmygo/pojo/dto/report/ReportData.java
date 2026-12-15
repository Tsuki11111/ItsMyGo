package com.tsuk1.itsmygo.pojo.dto.report;

import java.util.List;

/**
 * 一份报表的完整数据：表头 + 行。
 *
 * <p>行值用 {@code Object}：计数是 Long、金额是 BigDecimal、日期和文本是 String。
 * CSV 和 Excel 共用这一份数据，Excel 里金额才是数字而不是文本。</p>
 */
public record ReportData(String title, List<String> headers, List<List<Object>> rows) {
}
