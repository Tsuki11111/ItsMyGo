package com.tsuk1.itsmygo.controller.admin;

import org.springframework.security.access.prepost.PreAuthorize;
import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.audit.AdminAudit;
import com.tsuk1.itsmygo.common.ratelimit.RateLimit;
import com.tsuk1.itsmygo.service.common.StorageService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** 管理端：上传商品图，需 ADMIN */
@PreAuthorize("hasAnyAuthority('admin:product:manage', 'admin:knowledge:import')")
@RestController
@RequestMapping("/api/admin/files")
public class AdminFileController {

    private final StorageService storageService;

    public AdminFileController(StorageService storageService) {
        this.storageService = storageService;
    }

    /** 按用户限流：防刷存储 */
    @RateLimit(scene = "upload", limit = 20, windowSeconds = 60, byUser = true)
    @PostMapping("/upload")
    @AdminAudit(action = "FILE_UPLOAD", label = "上传文件", targetType = "FILE")
    public Result<String> upload(@RequestParam("file") MultipartFile file) {
        return Result.ok(storageService.uploadProductImage(file));
    }
}
