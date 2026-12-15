package com.tsuk1.itsmygo.pojo.entity.coupon;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 用户券。领取时把券的条款快照下来，模板后续修改不影响已领的券。
 * 状态：UNUSED / USED / EXPIRED（EXPIRED 由查询时按 valid_to 计算，不落库）。
 */
@Data
@TableName("user_coupons")
public class UserCoupon {

    public static final String UNUSED = "UNUSED";
    public static final String USED = "USED";
    public static final String EXPIRED = "EXPIRED";

    /** 领券中心领取 */
    public static final String SOURCE_CLAIM = "CLAIM";

    /** 抽奖中奖发放 */
    public static final String SOURCE_LOTTERY = "LOTTERY";

    /** 签到宝箱发放 */
    public static final String SOURCE_CHECKIN = "CHECKIN";

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long couponId;

    /** 来源：CLAIM 领券中心 / LOTTERY 抽奖 / CHECKIN 签到宝箱 */
    private String source;

    /** 来源业务 id：领券为 0，抽奖为抽奖记录 id，签到为宝箱领取记录 id */
    private Long sourceId;

    /** 领取时的商户快照；NULL 表示平台券 */
    private Long merchantId;

    private String couponName;

    /** 领取时的券类型快照：AMOUNT / RATE */
    private String discountType;

    private BigDecimal thresholdAmount;

    /** 领取时的减免快照；折扣券为 0 */
    private BigDecimal discountAmount;

    /** 领取时的折扣率快照 */
    private BigDecimal discountRate;

    private LocalDateTime validFrom;

    private LocalDateTime validTo;

    private String status;

    private Long usedOrderId;

    private LocalDateTime usedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /** 查询时按数据库 NOW() 计算的展示状态（EXPIRED 不入库） */
    @TableField(exist = false)
    private String displayStatus;
}
