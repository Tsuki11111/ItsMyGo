package com.tsuk1.itsmygo.pojo.vo.checkin;

import java.util.List;

/** 签到页总览：本月签到位图、能量与宝箱状态 */
public record CheckinOverviewView(
        /** yyyy-MM */
        String month,
        /** 本月已签到日期（1-31） */
        List<Integer> signedDays,
        boolean signedToday,
        /** 今日签到能量：已签到时为今天已获得的，未签到时为今天可获得的 */
        int todayEnergy,
        /** 本月累计能量 */
        int energy,
        List<CheckinChestView> chests
) {
}
