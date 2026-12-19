package com.tsuk1.itsmygo.common.constants;

import java.util.regex.Pattern;

/** 管理后台常量：管理员邀请状态、密码规则、仪表盘与列表上限、审计路径正则。 */
public final class AdminConstants {

    /** 已发起，等待另一位管理员批准 */
    public static final String PENDING_APPROVAL = "PENDING_APPROVAL";
    /** 已批准，等待被邀请人接受 */
    public static final String APPROVED = "APPROVED";
    public static final String ACCEPTED = "ACCEPTED";
    public static final String REVOKED = "REVOKED";
    public static final String EXPIRED = "EXPIRED";

    public static final Pattern STRONG_PASSWORD_PATTERN =
            Pattern.compile("^(?=.*[A-Za-z])(?=.*\\d).{8,64}$");
    public static final Pattern NUMERIC_SEGMENT = Pattern.compile("/(\\d+)(?=/|$)");

    public static final int PENDING_LIMIT = 5;
    public static final int LIST_LIMIT = 200;

    private AdminConstants() {
    }
}
