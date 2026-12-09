package com.tsuk1.itsmygo.controller.admin;

import org.springframework.security.access.prepost.PreAuthorize;
import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.pojo.vo.admin.AdminDashboardView;
import com.tsuk1.itsmygo.service.admin.AdminDashboardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 管理后台：数据概览与待办 */
@PreAuthorize("hasAuthority('admin:dashboard:view')")
@RestController
@RequestMapping("/api/admin/dashboard")
public class AdminDashboardController {

    private final AdminDashboardService dashboardService;

    public AdminDashboardController(AdminDashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping
    public Result<AdminDashboardView> dashboard() {
        return Result.ok(dashboardService.dashboard());
    }
}
