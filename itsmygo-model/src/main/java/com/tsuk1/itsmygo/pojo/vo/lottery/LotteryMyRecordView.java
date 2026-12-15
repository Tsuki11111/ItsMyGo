package com.tsuk1.itsmygo.pojo.vo.lottery;

import java.time.LocalDateTime;

/** 顾客在某个抽奖活动下**今天**的记录；没抽过时 drawn=false，额外次数仍会返回 */
public record LotteryMyRecordView(
        boolean drawn,
        String result,
        Long prizeId,
        String prizeName,
        String prizeType,
        String prizeCode,
        LocalDateTime drawnAt,
        /** 额外抽奖次数余额（签到宝箱发放，所有抽奖活动通用） */
        int extraChances
) {
}
