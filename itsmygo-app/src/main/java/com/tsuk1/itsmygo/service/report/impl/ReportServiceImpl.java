package com.tsuk1.itsmygo.service.report.impl;

import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.report.ExportFormat;
import com.tsuk1.itsmygo.pojo.dto.report.ReportData;
import com.tsuk1.itsmygo.pojo.dto.report.ReportExport;
import com.tsuk1.itsmygo.pojo.dto.report.ReportQuery;
import com.tsuk1.itsmygo.pojo.dto.report.ReportScope;
import com.tsuk1.itsmygo.pojo.dto.report.ReportType;
import com.tsuk1.itsmygo.pojo.vo.report.ReportView;
import com.tsuk1.itsmygo.service.report.ReportService;
import com.tsuk1.itsmygo.service.report.ReportProvider;
import com.tsuk1.itsmygo.service.report.export.ReportExporter;
import org.springframework.stereotype.Service;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 报表编排：类型解析 → 参数校验 → 调 provider 取数 → 预览截断 / 选择导出格式。
 *
 * <p>四类报表的公共规则都集中在这里，provider 只负责「表头 + SQL 聚合」。</p>
 */
@Service
public class ReportServiceImpl implements ReportService {

    /** 单次导出上限，与订单导出一致 */
    static final int MAX_ROWS = 5000;
    /** 页面预览上限 */
    static final int PREVIEW_ROWS = 200;
    /** 日期跨度上限（含首尾） */
    static final int MAX_DAYS = 366;

    private final Map<ReportType, ReportProvider> providers;
    private final Map<ExportFormat, ReportExporter> exporters;

    public ReportServiceImpl(List<ReportProvider> providers, List<ReportExporter> exporters) {
        this.providers = providers.stream().collect(Collectors.toMap(
                ReportProvider::type, Function.identity()));
        this.exporters = exporters.stream().collect(Collectors.toMap(
                ReportExporter::format, Function.identity()));
    }

    @Override
    public ReportView preview(ReportScope scope, String type, ReportQuery query) {
        ReportType reportType = ReportType.fromCode(type);
        ReportQuery normalized = validate(scope, reportType, query);
        ReportData data = provider(reportType).data(scope, normalized, MAX_ROWS);

        int total = data.rows().size();
        List<List<Object>> previewRows = total > PREVIEW_ROWS
                ? new ArrayList<>(data.rows().subList(0, PREVIEW_ROWS))
                : data.rows();
        return new ReportView(reportType.code(), data.title(), data.headers(),
                previewRows, total, total >= MAX_ROWS);
    }

    @Override
    public ReportExport export(ReportScope scope, String type, ReportQuery query, String format) {
        ReportType reportType = ReportType.fromCode(type);
        ReportQuery normalized = validate(scope, reportType, query);
        ExportFormat exportFormat = ExportFormat.fromCode(format);
        ReportData data = provider(reportType).data(scope, normalized, MAX_ROWS);

        ReportExporter exporter = exporters.get(exportFormat);
        if (exporter == null) {
            throw new BizException(ResultCode.INTERNAL_ERROR, "导出格式未实现：" + format);
        }
        byte[] content = exporter.write(data);
        String filename = reportType.code() + "_" + normalized.dateFrom() + "_"
                + normalized.dateTo() + "." + exportFormat.extension();
        return new ReportExport(filename, exportFormat.contentType(), content);
    }

    private ReportProvider provider(ReportType type) {
        ReportProvider provider = providers.get(type);
        if (provider == null) {
            throw new BizException(ResultCode.INTERNAL_ERROR, "报表未实现：" + type.code());
        }
        return provider;
    }

    /** 统一校验并把 merchantId 收敛到「当前请求真正能看的那一个」 */
    private ReportQuery validate(ReportScope scope, ReportType type, ReportQuery query) {
        if (!scope.admin() && scope.merchantId() == null) {
            throw new BizException(ResultCode.FORBIDDEN, "需要商家权限");
        }
        if (!scope.admin() && type.adminOnly()) {
            throw new BizException(ResultCode.FORBIDDEN, "该报表仅平台管理端可用");
        }
        if (query == null || query.dateFrom() == null || query.dateTo() == null) {
            throw new BizException(ResultCode.BAD_REQUEST, "请选择开始日期和结束日期");
        }
        if (query.dateFrom().isAfter(query.dateTo())) {
            throw new BizException(ResultCode.BAD_REQUEST, "开始日期不能晚于结束日期");
        }
        long days = ChronoUnit.DAYS.between(query.dateFrom(), query.dateTo()) + 1;
        if (days > MAX_DAYS) {
            throw new BizException(ResultCode.BAD_REQUEST, "日期跨度不能超过 366 天");
        }

        // 只有售后汇总区分按日 / 按店铺；其它报表忽略 groupBy
        String groupBy = null;
        if (type == ReportType.AFTER_SALES_SUMMARY) {
            groupBy = query.groupByOrDefault();
            if (!"day".equals(groupBy) && !"merchant".equals(groupBy)) {
                throw new BizException(ResultCode.BAD_REQUEST, "groupBy 只支持 day 或 merchant");
            }
            if (!scope.admin() && "merchant".equals(groupBy)) {
                throw new BizException(ResultCode.BAD_REQUEST, "商家端只支持按日汇总售后数据");
            }
        }

        // 商家端强制本店，忽略请求里的 merchantId；管理端保留筛选条件
        Long merchantId = scope.admin() ? query.merchantId() : scope.merchantId();
        return new ReportQuery(query.dateFrom(), query.dateTo(), merchantId, groupBy);
    }
}
