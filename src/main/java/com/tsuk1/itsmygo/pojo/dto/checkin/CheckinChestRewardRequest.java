package com.tsuk1.itsmygo.pojo.dto.checkin;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** 管理端宝箱奖励项 */
public record CheckinChestRewardRequest(
        @NotBlank(message = "奖励类型不能为空")
        @Pattern(regexp = "COUPON|LOTTERY_CHANCE", message = "奖励类型只能是 COUPON 或 LOTTERY_CHANCE")
        String rewardType,

        /** rewardType = COUPON 时必填，必须是平台券 */
        Long couponId,

        @NotNull(message = "奖励数量不能为空")
        @Min(value = 1, message = "奖励数量至少为 1")
        @Max(value = 99, message = "奖励数量最多为 99")
        Integer amount
) {
}
