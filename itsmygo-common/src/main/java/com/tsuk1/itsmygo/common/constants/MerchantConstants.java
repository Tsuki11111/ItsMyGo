package com.tsuk1.itsmygo.common.constants;

/** 商户常量。 */
public final class MerchantConstants {

    public static final String PENDING = "PENDING";
    public static final String ACTIVE = "ACTIVE";
    public static final String REJECTED = "REJECTED";
    public static final String DISABLED = "DISABLED";

    /** 平台自营默认商户 */
    public static final long PLATFORM_MERCHANT_ID = 1L;

    public static final int TOP_PRODUCT_LIMIT = 5;
    public static final int RECENT_ORDER_LIMIT = 5;

    private MerchantConstants() {
    }
}
