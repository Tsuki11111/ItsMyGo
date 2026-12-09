package com.tsuk1.itsmygo.pojo.entity.checkin;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** 宝箱奖励：一个宝箱可以有多条奖励（例如券 + 抽奖机会） */
@Data
@TableName("checkin_chest_rewards")
public class CheckinChestReward {

    public static final String TYPE_COUPON = "COUPON";
    public static final String TYPE_LOTTERY_CHANCE = "LOTTERY_CHANCE";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long chestId;

    /** COUPON / LOTTERY_CHANCE */
    private String rewardType;

    /** rewardType = COUPON 时的券模板 ID */
    private Long couponId;

    /** 券张数或抽奖次数 */
    private Integer amount;
}
