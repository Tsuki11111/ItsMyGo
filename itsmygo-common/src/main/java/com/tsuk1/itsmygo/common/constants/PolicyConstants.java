package com.tsuk1.itsmygo.common.constants;

import java.util.Set;
import java.util.regex.Pattern;

/** 平台政策文档解析常量。 */
public final class PolicyConstants {

    public static final Set<String> POLICY_KEYS = Set.of("terms", "privacy", "refund", "merchant");
    public static final Pattern HEADING_PATTERN = Pattern.compile("^(#{2,3})\\s+(.+?)\\s*$");

    private PolicyConstants() {
    }
}
