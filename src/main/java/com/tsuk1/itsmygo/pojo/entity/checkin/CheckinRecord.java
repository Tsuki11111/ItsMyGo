package com.tsuk1.itsmygo.pojo.entity.checkin;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 签到记录：每天一条，MySQL 是签到事实源，Redis Bitmap 只是缓存 */
@Data
@TableName("checkin_records")
public class CheckinRecord {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private LocalDate signDate;

    /** 当次签到获得的能量：工作日 10 / 周末 20 */
    private Integer energy;

    private LocalDateTime createdAt;
}
