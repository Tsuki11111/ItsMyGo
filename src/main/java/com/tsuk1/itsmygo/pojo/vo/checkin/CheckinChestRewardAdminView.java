package com.tsuk1.itsmygo.pojo.vo.checkin;

/** 管理端宝箱奖励：券模板可以选已有平台券 */
public record CheckinChestRewardAdminView(
        Long id,
        /** COUPON / LOTTERY_CHANCE */
        String rewardType,
        Long couponId,
        String couponName,
        int amount
) {
}
