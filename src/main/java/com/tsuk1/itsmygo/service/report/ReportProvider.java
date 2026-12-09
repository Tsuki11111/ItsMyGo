package com.tsuk1.itsmygo.service.report;

import com.tsuk1.itsmygo.pojo.dto.report.ReportData;
import com.tsuk1.itsmygo.pojo.dto.report.ReportQuery;
import com.tsuk1.itsmygo.pojo.dto.report.ReportScope;
import com.tsuk1.itsmygo.pojo.dto.report.ReportType;

/**
 * 一类报表的数据提供者。
 *
 * <p>四类报表的筛选、权限、限额与文件写出完全一样，差异只在表头和聚合 SQL；
 * 用这个接口把差异收拢，控制器与导出逻辑不需要知道具体报表。</p>
 */
public interface ReportProvider {

    ReportType type();

    /**
     * 查询报表表头与行。
     *
     * @param limit 最多返回多少行（service 传 5000，预览再截前 200 行）
     */
    ReportData data(ReportScope scope, ReportQuery query, int limit);
}
