package com.tsuk1.itsmygo.pojo.dto.coupon;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 管理端新建/编辑优惠券模板 */
public record CouponRequest(
        @NotBlank(message = "券名称不能为空")
        @Size(max = 64, message = "券名称最长 64 个字符")
        String name,

        @NotNull(message = "使用门槛不能为空")
        @DecimalMin(value = "0.00", message = "使用门槛不能为负数")
        BigDecimal thresholdAmount,

        /** 满减券必填；折扣券可空，服务层会置 0 */
        @DecimalMin(value = "0.00", message = "减免金额不能为负数")
        BigDecimal discountAmount,

        @NotNull(message = "发放总量不能为空")
        @Min(value = 1, message = "发放总量至少为 1")
        Integer totalCount,

        @NotNull(message = "有效期开始时间不能为空")
        LocalDateTime validFrom,

        @NotNull(message = "有效期结束时间不能为空")
        LocalDateTime validTo,

        @NotNull(message = "启用状态不能为空")
        Boolean enabled,

        /** NULL=平台券；非空=指定店铺券 */
        Long merchantId,

        /** AMOUNT 满减 / RATE 折扣；不传按满减处理 */
        String discountType,

        /** 折扣率，如 0.70 表示 7 折；仅折扣券必填 */
        BigDecimal discountRate
) {

    /** 兼容旧调用：未传券类型时按满减处理 */
    public CouponRequest(String name, BigDecimal thresholdAmount, BigDecimal discountAmount,
                         Integer totalCount, LocalDateTime validFrom, LocalDateTime validTo,
                         Boolean enabled, Long merchantId) {
        this(name, thresholdAmount, discountAmount, totalCount, validFrom, validTo,
                enabled, merchantId, null, null);
    }
}
