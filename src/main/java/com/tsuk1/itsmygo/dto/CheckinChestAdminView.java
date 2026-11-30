package com.tsuk1.itsmygo.dto;

import java.util.List;

/** 管理端宝箱配置 */
public record CheckinChestAdminView(
        Long id,
        int level,
        int energyThreshold,
        boolean enabled,
        List<CheckinChestRewardAdminView> rewards
) {
}
