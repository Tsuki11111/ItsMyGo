package com.tsuk1.itsmygo.pojo.vo.report;

import java.util.List;

/**
 * 报表预览视图。
 *
 * @param type      报表类型 code，如 sales-summary
 * @param title     报表名，如 销售汇总
 * @param headers   表头
 * @param rows      预览行（最多 200 行）
 * @param totalRows 实际查询到的行数（最多 5000）
 * @param truncated 是否触发了 5000 行导出上限
 */
public record ReportView(String type, String title, List<String> headers,
                         List<List<Object>> rows, int totalRows, boolean truncated) {
}
