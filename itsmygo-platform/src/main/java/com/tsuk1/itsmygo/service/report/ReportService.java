package com.tsuk1.itsmygo.service.report;

import com.tsuk1.itsmygo.pojo.dto.report.ReportExport;
import com.tsuk1.itsmygo.pojo.dto.report.ReportQuery;
import com.tsuk1.itsmygo.pojo.dto.report.ReportScope;
import com.tsuk1.itsmygo.pojo.vo.report.ReportView;

/** 数据报表：预览与导出。 */
public interface ReportService {

    ReportView preview(ReportScope scope, String type, ReportQuery query);

    ReportExport export(ReportScope scope, String type, ReportQuery query, String format);
}
