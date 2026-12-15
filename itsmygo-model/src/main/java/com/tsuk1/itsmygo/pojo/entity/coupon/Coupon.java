package com.tsuk1.itsmygo.pojo.entity.coupon;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 优惠券模板：满减券或折扣券，全场通用 */
@Data
@TableName("coupons")
public class Coupon {

    /** 满减：满足门槛后减固定金额 */
    public static final String TYPE_AMOUNT = "AMOUNT";

    /** 折扣：满足门槛后按折扣率打折，例如 0.70 表示 7 折 */
    public static final String TYPE_RATE = "RATE";

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属商户；NULL 表示平台券 */
    private Long merchantId;

    private String name;

    /** 见 {@link #TYPE_AMOUNT} / {@link #TYPE_RATE} */
    private String discountType;

    /** 满多少可用 */
    private BigDecimal thresholdAmount;

    /** 减免金额；折扣券为 0 */
    private BigDecimal discountAmount;

    /** 折扣率；仅折扣券有效，如 0.70 表示 7 折 */
    private BigDecimal discountRate;

    /** 发放总量 */
    private Integer totalCount;

    /** 已领取数 */
    private Integer claimedCount;

    private LocalDateTime validFrom;

    private LocalDateTime validTo;

    /** 1 可领 / 0 停用 */
    private Integer status;

    /** 1 领券中心展示 / 0 内部券（签到宝箱等专用，不允许直接领取） */
    private Integer visible;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
