package com.tsuk1.itsmygo.pojo.vo.auth;

/**
 * 发码响应。
 *
 * <p>演示模式直接把验证码回显给前端（顶部通知展示）；真实短信通道上线后
 * 应去掉 {@code code} 字段，只保留有效期。</p>
 *
 * @param code             6 位验证码
 * @param expiresInSeconds 有效期（秒）
 */
public record SmsCodeView(String code, long expiresInSeconds) {
}
