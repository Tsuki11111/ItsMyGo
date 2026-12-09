package com.tsuk1.itsmygo.pojo.vo.checkin;

import java.util.List;

/** 顾客端宝箱：门槛 + 本月状态 + 奖励 */
public record CheckinChestView(
        Long id,
        int level,
        int energyThreshold,
        /** LOCKED 未达成 / CLAIMABLE 可领取 / CLAIMED 已领取 */
        String state,
        String stateLabel,
        List<CheckinChestRewardView> rewards
) {
    public static final String LOCKED = "LOCKED";
    public static final String CLAIMABLE = "CLAIMABLE";
    public static final String CLAIMED = "CLAIMED";
}
