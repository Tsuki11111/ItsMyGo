package com.tsuk1.itsmygo.pojo.entity.lottery;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 每次抽奖一条记录，包括「谢谢参与」。
 *
 * <p>{@code uk_activity_user_day_no (activity_id, user_id, draw_date, draw_no)}
 * 是并发兜底：同一天第一次抽奖 draw_no = 1（基础机会），之后每次加 1
 * （消耗签到宝箱发放的额外次数）。Redis 的资格 Set 只表示「基础机会已用」。</p>
 */
@Data
@TableName("lottery_draw_records")
public class LotteryDrawRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long activityId;

    private Long userId;

    /** 抽奖日期；按天计算基础机会 */
    private LocalDate drawDate;

    /** 当天第几次抽奖：1 = 基础机会，之后为额外次数 */
    private Integer drawNo;

    /** 中奖项；谢谢参与时为 null */
    private Long prizeId;

    /** 奖券码；谢谢参与时为 null（唯一键允许多个 NULL） */
    private String prizeCode;

    /** 见 {@link LotteryDrawResult} */
    private String result;

    private LocalDateTime createdAt;
}
