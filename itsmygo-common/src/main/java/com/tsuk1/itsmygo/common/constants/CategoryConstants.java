package com.tsuk1.itsmygo.common.constants;

import com.tsuk1.itsmygo.common.cache.RedisCacheHelper;

import java.time.Duration;

/** 商品分类常量。 */
public final class CategoryConstants {

    public static final long TOP_LEVEL = 0L;
    /** 分类树是「极热点 + 极少变」，缓存收益最高；变更时主动删，TTL 只是兜底 */
    public static final Duration TREE_CACHE_TTL = Duration.ofMinutes(30);
    public static final String TREE_CACHE_KEY = RedisCacheHelper.key("category:tree");

    private CategoryConstants() {
    }
}
