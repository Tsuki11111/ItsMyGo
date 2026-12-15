package com.tsuk1.itsmygo.pojo.entity.order;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("orders")
public class Order {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String orderNo;

    private Long userId;

    /** 所属商户；按店拆单后一个订单只属于一个商户 */
    private Long merchantId;

    /** 店铺名快照，列表展示用；不是数据库列 */
    @TableField(exist = false)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String merchantName;

    /** 状态中文名，管理端/商家端列表由后端填充；不是数据库列 */
    @TableField(exist = false)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String statusLabel;

    private BigDecimal totalAmount;

    /** 优惠前的商品总额；存量订单等于 totalAmount */
    private BigDecimal originalAmount;

    /** 优惠金额；没使用优惠券为 0 */
    private BigDecimal discountAmount;

    /** 累计已退金额：等于 totalAmount 表示整单退完；部分退款时订单继续履约 */
    private BigDecimal refundedAmount;

    /** 使用的用户券 ID；仅作追溯，展示优惠读 couponName / discountAmount 快照 */
    private Long userCouponId;

    /** 券名称快照：券退回后可能被新订单复用，历史订单不能去 join user_coupons */
    private String couponName;

    /** 见 {@link OrderStatus}，库里存枚举名字符串 */
    private String status;

    /** 下单异步补账失败原因：仅 CREATE_FAILED 时有值 */
    private String createError;

    /** CREATING 超时扫描重投次数（M31）；正常情况恒为 0 */
    private Integer createAttempts;

    /** 以下是下单时的收货信息快照，用户改地址不影响历史订单 */
    private String receiver;

    private String phone;

    private String address;

    private String trackingNo;

    /** 申请退款/售后前的状态，仅 REFUNDING / AFTER_SALE 期间有值；驳回、撤销或部分退款结束时回退到它 */
    private String statusBeforeRefund;

    /** 退款原因（用户填写；空串表示未填写） */
    private String refundReason;

    /** 退款申请时间 */
    private LocalDateTime refundAppliedAt;

    /** 退款处理时间（同意 / 驳回） */
    private LocalDateTime refundHandledAt;

    private LocalDateTime paidAt;

    private LocalDateTime shippedAt;

    private LocalDateTime completedAt;

    private LocalDateTime cancelledAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
