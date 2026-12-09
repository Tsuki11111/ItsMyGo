package com.tsuk1.itsmygo.controller.report;

import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.common.identity.CurrentUser;
import com.tsuk1.itsmygo.pojo.dto.report.ReportExport;
import com.tsuk1.itsmygo.pojo.dto.report.ReportQuery;
import com.tsuk1.itsmygo.pojo.dto.report.ReportScope;
import com.tsuk1.itsmygo.pojo.vo.report.ReportView;
import com.tsuk1.itsmygo.service.report.ReportService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.time.LocalDate;

/** 商家后台数据报表：只统计当前登录商家，merchantId 不接受请求参数。 */
@RestController
@RequestMapping("/api/merchant/reports")
public class MerchantReportController {

    private final ReportService reportService;

    public MerchantReportController(ReportService reportService) {
        this.reportService = reportService;
    }

    @GetMapping("/{type}")
    public Result<ReportView> preview(
            @AuthenticationPrincipal CurrentUser user,
            @PathVariable String type,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(required = false) String groupBy) {
        return Result.ok(reportService.preview(scope(user), type,
                new ReportQuery(dateFrom, dateTo, null, groupBy)));
    }

    @GetMapping("/{type}/export")
    public void export(
            @AuthenticationPrincipal CurrentUser user,
            @PathVariable String type,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo,
            @RequestParam(required = false) String groupBy,
            @RequestParam(defaultValue = "csv") String format,
            HttpServletResponse response) throws IOException {
        ReportExport export = reportService.export(scope(user), type,
                new ReportQuery(dateFrom, dateTo, null, groupBy), format);
        response.setContentType(export.contentType());
        response.setHeader("Content-Disposition",
                "attachment; filename=\"" + export.filename() + "\"");
        response.setContentLength(export.content().length);
        response.getOutputStream().write(export.content());
        response.flushBuffer();
    }

    private ReportScope scope(CurrentUser user) {
        if (user == null || !user.isMerchant()) {
            throw new BizException(ResultCode.FORBIDDEN, "需要商家权限");
        }
        return ReportScope.merchant(user.merchantId());
    }
}
