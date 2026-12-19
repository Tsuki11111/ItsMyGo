package com.tsuk1.itsmygo.service.impl;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.write.style.column.LongestMatchColumnWidthStyleStrategy;
import com.tsuk1.itsmygo.pojo.dto.ExportFormat;
import com.tsuk1.itsmygo.pojo.dto.ReportData;
import com.tsuk1.itsmygo.common.constants.ReportConstants;
import com.tsuk1.itsmygo.service.ReportExporter;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.util.List;

/**
 * Excel 导出：EasyExcel 写 xlsx。
 *
 * <p>行值保留原始类型（Long / BigDecimal），Excel 里金额和数量是数字，
 * 可以直接求和 / 排序；列宽按内容自适应。</p>
 */
@Component
public class ExcelReportExporter implements ReportExporter {

    @Override
    public ExportFormat format() {
        return ExportFormat.XLSX;
    }

    @Override
    public byte[] write(ReportData data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<List<String>> head = data.headers().stream().map(List::of).toList();
        EasyExcel.write(out)
                .head(head)
                .registerWriteHandler(new LongestMatchColumnWidthStyleStrategy())
                .sheet(sheetName(data.title()))
                .doWrite(data.rows());
        return out.toByteArray();
    }

    private String sheetName(String title) {
        if (title == null || title.isBlank()) {
            return "报表";
        }
        return title.length() > ReportConstants.SHEET_NAME_MAX ? title.substring(0, ReportConstants.SHEET_NAME_MAX) : title;
    }
}
