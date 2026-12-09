package com.tsuk1.itsmygo.pojo.entity.checkin;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 签到宝箱配置：全局 5 档，管理端可改门槛与启用状态 */
@Data
@TableName("checkin_chests")
public class CheckinChest {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 档位 1-5 */
    private Integer level;

    /** 解锁所需本月能量 */
    private Integer energyThreshold;

    /** 1 启用 / 0 停用 */
    private Integer enabled;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
