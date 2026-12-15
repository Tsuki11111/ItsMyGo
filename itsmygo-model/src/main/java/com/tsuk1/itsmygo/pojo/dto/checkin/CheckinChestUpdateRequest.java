package com.tsuk1.itsmygo.pojo.dto.checkin;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 管理端修改宝箱：门槛、启用状态与奖励组合整体替换 */
public record CheckinChestUpdateRequest(
        @NotNull(message = "能量门槛不能为空")
        @Min(value = 1, message = "能量门槛必须大于 0")
        Integer energyThreshold,

        @NotNull(message = "启用状态不能为空")
        Boolean enabled,

        @NotEmpty(message = "至少配置一条奖励")
        @Size(max = 5, message = "一个宝箱最多 5 条奖励")
        List<@Valid CheckinChestRewardRequest> rewards
) {
}
