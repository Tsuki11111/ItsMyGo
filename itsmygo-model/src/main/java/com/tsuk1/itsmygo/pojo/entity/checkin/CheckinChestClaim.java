package com.tsuk1.itsmygo.pojo.entity.checkin;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 宝箱领取记录：唯一键 (user_id, claim_month, chest_id) 防止同月重复领取 */
@Data
@TableName("checkin_chest_claims")
public class CheckinChestClaim {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    /** 所属月份 yyyy-MM */
    private String claimMonth;

    private Long chestId;

    private LocalDateTime createdAt;
}
