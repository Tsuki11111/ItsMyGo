package com.tsuk1.itsmygo.pojo.dto.agent;

/**
 * agent 的工具入参。**没有 userId** —— 用户身份只从票据解析，
 * 模型即使被注入也传不了别人的身份。
 *
 * <p>{@code keyword}：按商品名在自己的订单里找（顾客说「打印机订单」时用）。</p>
 */
public record AgentOrderQueryRequest(String orderNo, String status, String keyword, Integer limit) {
}
