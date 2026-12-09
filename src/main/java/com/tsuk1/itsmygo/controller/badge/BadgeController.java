package com.tsuk1.itsmygo.controller.badge;

import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.identity.CurrentUser;
import com.tsuk1.itsmygo.pojo.vo.badge.BadgeView;
import com.tsuk1.itsmygo.service.badge.BadgeService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 顶栏角标：登录后 30 秒轮询一次，一次拿齐所有计数；各域自己的接口保留给明细页 */
@RestController
@RequestMapping("/api/badges")
public class BadgeController {

    private final BadgeService badgeService;

    public BadgeController(BadgeService badgeService) {
        this.badgeService = badgeService;
    }

    @GetMapping
    public Result<BadgeView> badges(@AuthenticationPrincipal CurrentUser user) {
        return Result.ok(badgeService.badges(user));
    }
}
