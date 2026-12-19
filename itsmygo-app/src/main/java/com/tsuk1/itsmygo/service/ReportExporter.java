package com.tsuk1.itsmygo.service;

import com.tsuk1.itsmygo.pojo.dto.ExportFormat;
import com.tsuk1.itsmygo.pojo.dto.ReportData;

/** 一种导出格式的写出器；CSV / Excel 共用同一份 {@link ReportData}。 */
public interface ReportExporter {

    ExportFormat format();

    byte[] write(ReportData data);
}
