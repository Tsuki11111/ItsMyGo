package com.tsuk1.itsmygo.controller.report;

import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.pojo.dto.report.ReportExport;
import com.tsuk1.itsmygo.pojo.dto.report.ReportQuery;
import com.tsuk1.itsmygo.pojo.dto.report.ReportScope;
import com.tsuk1.itsmygo.pojo.vo.report.ReportView;
import com.tsuk1.itsmygo.service.report.ReportService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.LocalDate;

/** 平台管理端数据报表：预览与 CSV / Excel 导出。 */
@PreAuthorize("hasAuthority('admin:report:view')")
@RestController
@RequestMapping("/api/admin/reports")
public class AdminReportController {

    private final ReportService reportService;

    public AdminReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/{type}")
    public Result<ReportView> preview(
            @PathVariable String type,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(required = false) Long merchantId,
            @RequestParam(required = false) String groupBy) {
        return Result.ok(reportService.preview(ReportScope.platform(), type,
                new ReportQuery(dateFrom, dateTo, merchantId, groupBy)));
    }

    /** 导出只要求 export 权限（方法级注解覆盖类级）；角色映射里两个权限总是成对分配。 */
    @PreAuthorize("hasAuthority('admin:report:export')")
    @GetMapping("/{type}/export")
    public void export(
            @PathVariable String type,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(required = false) Long merchantId,
            @RequestParam(required = false) String groupBy,
            @RequestParam(defaultValue = "csv") String format,
            HttpServletResponse response) throws IOException {
        ReportExport export = reportService.export(ReportScope.platform(), type,
                new ReportQuery(dateFrom, dateTo, merchantId, groupBy), format);
        write(response, export);
    }

    private void write(HttpServletResponse response, ReportExport export) throws IOException {
        response.setContentType(export.contentType());
        response.setHeader("Content-Disposition",
                "attachment; filename=\"" + export.filename() + "\"");
        response.setContentLength(export.content().length);
        response.getOutputStream().write(export.content());
        response.flushBuffer();
    }
}
