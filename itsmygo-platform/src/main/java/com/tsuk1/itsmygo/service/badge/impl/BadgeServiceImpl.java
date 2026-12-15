package com.tsuk1.itsmygo.service.badge.impl;

import com.tsuk1.itsmygo.common.identity.CurrentUser;
import com.tsuk1.itsmygo.pojo.vo.badge.BadgeView;
import com.tsuk1.itsmygo.service.badge.BadgeService;
import com.tsuk1.itsmygo.service.cart.CartService;
import com.tsuk1.itsmygo.service.chat.ChatService;
import com.tsuk1.itsmygo.service.coupon.CouponService;
import org.springframework.stereotype.Service;

/**
 * 顶栏角标聚合实现：只调各域已有的公开查询，不跨模块查表。
 *
 * <p>三个计数分别来自：购物车角标缓存（Redis）、会话表未读列汇总（MySQL）、
 * 领券中心列表（平台券模板量级很小，直接数未领取的条数）。</p>
 */
@Service
public class BadgeServiceImpl implements BadgeService {

    private final CartService cartService;
    private final ChatService chatService;
    private final CouponService couponService;

    public BadgeServiceImpl(CartService cartService, ChatService chatService,
                            CouponService couponService) {
        this.cartService = cartService;
        this.chatService = chatService;
        this.couponService = couponService;
    }

    @Override
    public BadgeView badges(CurrentUser user) {
        long cartCount = cartService.count(user.id()).count();
        long claimableCoupons = couponService.claimable(user.id()).stream()
                .filter(item -> !item.claimed())
                .count();
        return new BadgeView(cartCount, chatService.unread(user), claimableCoupons);
    }
}
