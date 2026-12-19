package com.tsuk1.itsmygo.common.constants;

/** 浏览足迹常量。 */
public final class FootprintConstants {

    /** 每个用户最多保留多少条足迹 */
    public static final int KEEP = 100;
    /** 超过这个数才清理，避免每次浏览都全表扫该用户的行 */
    public static final int TRIM_THRESHOLD = KEEP + 10;

    private FootprintConstants() {
    }
}
