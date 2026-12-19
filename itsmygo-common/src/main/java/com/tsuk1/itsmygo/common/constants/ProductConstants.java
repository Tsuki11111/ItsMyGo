package com.tsuk1.itsmygo.common.constants;

import com.tsuk1.itsmygo.common.cache.RedisCacheHelper;

import java.time.Duration;
import java.util.Map;

/** 商品、SKU、库存与品牌相关常量。 */
public final class ProductConstants {

    /** 商品上架状态 */
    public static final int ON_SALE = 1;
    public static final int OFF_SHELF = 0;

    /** 商品详情缓存时长；更新商品时主动删除，这个 TTL 只是删失败时的兜底 */
    public static final Duration PRODUCT_CACHE_TTL = Duration.ofMinutes(10);
    public static final String CACHE_KEY_PREFIX = "product:";

    /** 品牌 Logo 是静态素材，文件名与品牌名的映射留在后端，前端只消费完整 URL */
    public static final Map<String, String> BRAND_LOGO_FILES = Map.of(
            "奔图", "pantum.png",
            "联想", "lenovo.png",
            "至像", "zhixiang.png",
            "兄弟", "brother.png",
            "华为", "huawei.png",
            "H3C", "h3c.png",
            "Aolynk", "aolynk.png",
            "RS PRO", "rspro.png");

    /** 三组已经能盖住绝大多数实物商品（款式 / 颜色 / 尺寸） */
    public static final int MAX_SPECS = 3;
    public static final int MAX_VALUES_PER_SPEC = 20;
    public static final int MAX_SKUS = 100;

    public static final int VISIBLE = 1;
    public static final int PREVIEW_ANSWERS = 2;

    /** 粒度是 SKU —— 按商品建计数器的话，多规格商品的不同款式会共用一个数字 */
    public static final String STOCK_KEY_PREFIX = "its-my-go:stock:sku:";
    /**
     * 库存缓存的基础存活时间。**必须带 TTL**：共用 Redis 是 volatile-lru 策略，
     * 不带 TTL 的 key 在内存打满时会让写入直接失败。
     */
    public static final Duration STOCK_TTL_BASE = Duration.ofMinutes(30);
    /** 抖动范围 ±5 分钟 —— 防止批量加载的键在同一秒集体过期（缓存雪崩） */
    public static final long STOCK_TTL_JITTER_SECONDS = 300;

    public static final int LOW_STOCK_THRESHOLD = 10;

    public static final String BLOOM_KEY = "its-my-go:bloom:product";
    public static final long BLOOM_BIT_SIZE = 1L << 20;
    public static final int BLOOM_HASH_COUNT = 6;
    /** 布隆过滤器本身没 TTL，但共用 Redis 是 volatile-lru；给它一个长 TTL 以防被当成垃圾键淘汰 */
    public static final Duration BLOOM_TTL = Duration.ofDays(7);

    public static final String CLEANUP_SCAN_LOCK_KEY = RedisCacheHelper.key("product-cleanup:scan-lock");

    private ProductConstants() {
    }
}
