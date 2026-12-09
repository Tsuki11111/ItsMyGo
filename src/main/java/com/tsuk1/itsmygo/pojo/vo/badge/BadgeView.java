package com.tsuk1.itsmygo.pojo.vo.badge;

import com.tsuk1.itsmygo.pojo.vo.chat.ChatUnreadView;

/**
 * 顶栏角标聚合视图：前端一次轮询拿到全部计数。
 *
 * <p>聚合的是「读」，不是「计算」：购物车计数走 Redis 缓存，聊天未读是会话表
 * 物化列的汇总，可领券数量复用领券中心列表——各域语义不同，接口只负责拼装。</p>
 */
public record BadgeView(long cartCount, ChatUnreadView chat, long claimableCoupons) {
}
