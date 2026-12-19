package com.tsuk1.itsmygo.listener;

import com.tsuk1.itsmygo.common.event.CartChangedEvent;
import com.tsuk1.itsmygo.common.cache.CartCountCache;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 购物车角标缓存的统一失效入口。
 *
 * <p>用 Spring 的事务事件监听，而不是在每个写方法后面手写 evict：</p>
 * <ul>
 *   <li>有事务的写路径（如下单补账）在**提交后**才删缓存，提交前读到的旧缓存
 *       仍对应旧库状态，不会出现「缓存比库新」的窗口；</li>
 *   <li>没有事务的写路径（加购 / 改数量 / 删行是单条 SQL 自动提交）靠
 *       {@code fallbackExecution = true} 立即执行，否则事件会被静默丢弃。</li>
 * </ul>
 */
@Component
public class CartBadgeEvictListener {

    private final CartCountCache cartCountCache;

    public CartBadgeEvictListener(CartCountCache cartCountCache) {
        this.cartCountCache = cartCountCache;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT,
            fallbackExecution = true)
    public void onCartChanged(CartChangedEvent event) {
        cartCountCache.evict(event.userId());
    }
}
