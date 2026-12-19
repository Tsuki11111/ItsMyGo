package com.tsuk1.itsmygo.common.event;

/**
 * 购物车内容发生变化（加购 / 改数量 / 删行 / 下单后清空）。
 *
 * <p>各写路径只负责发事件，角标缓存怎么失效由
 * {@code CartBadgeEvictListener} 统一决定，避免每个调用点各写一遍 evict。</p>
 */
public record CartChangedEvent(Long userId) {
}
