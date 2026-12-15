package com.tsuk1.itsmygo.pojo.dto.agent;

/**
 * agent 查售后的入参。**没有 userId** —— 用户身份只从票据解析。
 *
 * <p>售后单号（`AS` 开头）与订单号是两套编号：顾客给哪个就查哪个，
 * 都为空时返回最近的售后单。</p>
 */
public record AgentAfterSaleQueryRequest(String afterSaleNo, String orderNo,
                                         String status, Integer limit) {
}
