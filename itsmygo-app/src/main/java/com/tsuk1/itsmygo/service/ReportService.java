package com.tsuk1.itsmygo.service;

import com.tsuk1.itsmygo.pojo.dto.ReportExport;
import com.tsuk1.itsmygo.pojo.dto.ReportQuery;
import com.tsuk1.itsmygo.pojo.dto.ReportScope;
import com.tsuk1.itsmygo.pojo.vo.ReportView;

/** 数据报表：预览与导出。 */
public interface ReportService {

    ReportView preview(ReportScope scope, String type, ReportQuery query);

    ReportExport export(ReportScope scope, String type, ReportQuery query, String format);
}
