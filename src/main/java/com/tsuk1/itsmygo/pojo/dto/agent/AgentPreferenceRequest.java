package com.tsuk1.itsmygo.pojo.dto.agent;

import jakarta.validation.constraints.NotNull;

/**
 * 保存客服设置：两个开关**全量必传**（PUT 语义），缺字段直接 400。
 * 用包装类型 + {@code @NotNull}，避免 boolean 缺省成 false 被当成用户选择。
 */
public record AgentPreferenceRequest(
        @NotNull(message = "联网搜索开关不能为空") Boolean webSearchEnabled,
        @NotNull(message = "流式输出开关不能为空") Boolean streamEnabled) {
}
