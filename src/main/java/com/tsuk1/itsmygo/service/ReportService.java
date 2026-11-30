package com.tsuk1.itsmygo.service;

import com.tsuk1.itsmygo.dto.report.ReportExport;
import com.tsuk1.itsmygo.dto.report.ReportQuery;
import com.tsuk1.itsmygo.dto.report.ReportScope;
import com.tsuk1.itsmygo.dto.report.ReportView;

/** 数据报表：预览与导出。 */
public interface ReportService {

    ReportView preview(ReportScope scope, String type, ReportQuery query);

    ReportExport export(ReportScope scope, String type, ReportQuery query, String format);
}
