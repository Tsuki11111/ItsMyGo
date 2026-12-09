package com.tsuk1.itsmygo.pojo.entity.lottery;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 用户额外抽奖次数：签到宝箱发放，长期有效 */
@Data
@TableName("user_lottery_chances")
public class UserLotteryChance {

    @TableId(type = IdType.INPUT)
    private Long userId;

    private Integer balance;

    private LocalDateTime updatedAt;
}
