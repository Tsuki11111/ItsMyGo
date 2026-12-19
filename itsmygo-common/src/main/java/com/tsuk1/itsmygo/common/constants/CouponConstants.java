package com.tsuk1.itsmygo.common.constants;

/** 优惠券模板与用户券常量。 */
public final class CouponConstants {

    /** 满减：满足门槛后减固定金额 */
    public static final String TYPE_AMOUNT = "AMOUNT";
    /** 折扣：满足门槛后按折扣率打折，例如 0.70 表示 7 折 */
    public static final String TYPE_RATE = "RATE";

    public static final String UNUSED = "UNUSED";
    public static final String USED = "USED";
    public static final String EXPIRED = "EXPIRED";

    /** 领券中心领取 */
    public static final String SOURCE_CLAIM = "CLAIM";
    /** 抽奖中奖发放 */
    public static final String SOURCE_LOTTERY = "LOTTERY";
    /** 签到宝箱发放 */
    public static final String SOURCE_CHECKIN = "CHECKIN";

    /** 优惠券模板启用状态：1 启用 / 0 停用 */
    public static final int ENABLED = 1;
    public static final int DISABLED = 0;

    private CouponConstants() {
    }
}
