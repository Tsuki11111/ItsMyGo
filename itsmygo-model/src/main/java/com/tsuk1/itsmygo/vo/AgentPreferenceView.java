package com.tsuk1.itsmygo.vo;

/** 客服设置（浏览器可见的两个开关）。 */
public record AgentPreferenceView(
        boolean webSearchEnabled,
        boolean streamEnabled) {
}
