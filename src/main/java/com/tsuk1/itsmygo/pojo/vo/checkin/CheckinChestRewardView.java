package com.tsuk1.itsmygo.pojo.vo.checkin;

/** 签到宝箱奖励展示项（顾客端只读） */
public record CheckinChestRewardView(
        /** COUPON / LOTTERY_CHANCE */
        String rewardType,
        /** 展示文案：券名或「抽奖机会」 */
        String label,
        int amount
) {
}
