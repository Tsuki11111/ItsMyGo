package com.tsuk1.itsmygo.common.constants;

import java.time.Duration;

/** 抽奖模块常量。 */
public final class LotteryConstants {

    /** 一次 SADD 不要塞太多参数，避免单条 Redis 命令过大 */
    public static final int SEED_BATCH_SIZE = 500;
    public static final Duration INIT_LOCK_TTL = Duration.ofSeconds(10);
    public static final int MAX_WAIT_ROUNDS = 20;

    public static final String KEY_PREFIX = "its-my-go:lottery:";
    /** 资格 Set 按天分 key，保留 2 天足够覆盖跨天对账，也避免活动期无限堆积 */
    public static final long PARTICIPANT_TTL_SECONDS = 2 * 24 * 3600L;
    /** 无限期活动没有结束时间，缓存 TTL 给固定上限；奖池过期后可从容重建 */
    public static final long UNLIMITED_TTL_SECONDS = Duration.ofDays(365).toSeconds();
    public static final int COUPON_ENABLED = 1;

    private LotteryConstants() {
    }
}
