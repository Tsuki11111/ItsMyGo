package com.tsuk1.itsmygo.controller.checkin;

import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.audit.AdminAudit;
import com.tsuk1.itsmygo.pojo.vo.checkin.CheckinChestAdminView;
import com.tsuk1.itsmygo.pojo.dto.checkin.CheckinChestUpdateRequest;
import com.tsuk1.itsmygo.service.checkin.CheckinAdminService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 管理端签到宝箱配置。
 *
 * <p>路径在 /api/admin/** 下，SecurityConfig 已限制 ADMIN；
 * 权限码：查看用 admin:checkin:view，修改用 admin:checkin:manage。</p>
 */
@RestController
@RequestMapping("/api/admin/checkin")
@PreAuthorize("hasAuthority('admin:checkin:view')")
public class AdminCheckinController {

    private final CheckinAdminService checkinAdminService;

    public AdminCheckinController(CheckinAdminService checkinAdminService) {
        this.checkinAdminService = checkinAdminService;
    }

    @GetMapping("/chests")
    public Result<List<CheckinChestAdminView>> listChests() {
        return Result.ok(checkinAdminService.list());
    }

    @PutMapping("/chests/{chestId}")
    @PreAuthorize("hasAuthority('admin:checkin:manage')")
    @AdminAudit(action = "CHECKIN_CHEST_UPDATE", label = "修改签到宝箱", targetType = "CHECKIN_CHEST")
    public Result<CheckinChestAdminView> updateChest(
            @PathVariable Long chestId,
            @Valid @RequestBody CheckinChestUpdateRequest request) {
        return Result.ok(checkinAdminService.update(chestId, request));
    }
}
