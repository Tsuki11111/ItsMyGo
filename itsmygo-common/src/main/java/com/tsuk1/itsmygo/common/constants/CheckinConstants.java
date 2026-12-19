package com.tsuk1.itsmygo.common.constants;

/** 每日签到与宝箱常量。 */
public final class CheckinConstants {

    public static final String TYPE_COUPON = "COUPON";
    public static final String TYPE_LOTTERY_CHANCE = "LOTTERY_CHANCE";

    public static final String LOCKED = "LOCKED";
    public static final String CLAIMABLE = "CLAIMABLE";
    public static final String CLAIMED = "CLAIMED";

    public static final String KEY_PREFIX = "its-my-go:checkin:";

    /** 签到活动启用状态：1 启用 / 0 停用 */
    public static final int ENABLED = 1;
    public static final int DISABLED = 0;

    public static final int WEEKDAY_ENERGY = 10;
    public static final int WEEKEND_ENERGY = 20;

    private CheckinConstants() {
    }
}
