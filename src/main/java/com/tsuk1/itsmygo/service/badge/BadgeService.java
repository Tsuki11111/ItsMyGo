package com.tsuk1.itsmygo.service.badge;

import com.tsuk1.itsmygo.common.identity.CurrentUser;
import com.tsuk1.itsmygo.pojo.vo.badge.BadgeView;

/** 顶栏角标聚合：一次请求返回购物车 / 消息未读 / 可领券三类计数 */
public interface BadgeService {

    BadgeView badges(CurrentUser user);
}
