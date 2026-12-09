package com.tsuk1.itsmygo.controller.checkin;

import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.identity.CurrentUser;
import com.tsuk1.itsmygo.pojo.vo.checkin.CheckinOverviewView;
import com.tsuk1.itsmygo.service.checkin.CheckinService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 顾客端签到：都需要登录（SecurityConfig 默认放行名单里没有 /api/checkin/**） */
@RestController
@RequestMapping("/api/checkin")
public class CheckinController {

    private final CheckinService checkinService;

    public CheckinController(CheckinService checkinService) {
        this.checkinService = checkinService;
    }

    @GetMapping
    public Result<CheckinOverviewView> overview(@AuthenticationPrincipal CurrentUser user) {
        return Result.ok(checkinService.overview(user.id()));
    }

    @PostMapping("/sign")
    public Result<CheckinOverviewView> sign(@AuthenticationPrincipal CurrentUser user) {
        return Result.ok(checkinService.sign(user.id()));
    }

    @PostMapping("/chests/{chestId}/open")
    public Result<CheckinOverviewView> openChest(@AuthenticationPrincipal CurrentUser user,
                                                 @PathVariable Long chestId) {
        return Result.ok(checkinService.openChest(user.id(), chestId));
    }
}
