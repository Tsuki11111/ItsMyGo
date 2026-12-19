package com.tsuk1.itsmygo.common.constants;

import com.tsuk1.itsmygo.common.cache.RedisCacheHelper;

import java.time.Duration;

/** 客服智能体「买小购」相关常量：事件流、表单、提醒、订阅扫描、工具票据与偏好默认值。 */
public final class AgentConstants {

    /** SSE 连接最长保持 30 分钟；超时后前端会自动重连 */
    public static final long EMITTER_TIMEOUT_MS = 30 * 60 * 1000L;
    public static final String TOKEN_PREFIX = "its-my-go:agent:action-token:";
    public static final int MAX_HISTORY = 50;
    public static final String FORM_TYPE_REFUND_REASON = "refund_reason";
    public static final String FORM_FIELD_REASON = "reason";

    public static final String WATCH_LOCK_PREFIX = "its-my-go:agent:watch:";
    public static final Duration WATCH_TTL = Duration.ofDays(7);
    public static final Duration DELIVERY_LOCK_TTL = Duration.ofSeconds(30);
    public static final int MAX_DELIVERY_ATTEMPTS = 3;
    public static final int SCAN_BATCH = 200;
    public static final Duration STALE_EXECUTING = Duration.ofMinutes(5);
    public static final String EVENT_SHIPPED = "SHIPPED";
    public static final String EVENT_REFUNDED = "REFUNDED";

    // 与 V33 建表默认值保持一致：联网开、流式关
    public static final boolean DEFAULT_WEB_SEARCH_ENABLED = true;
    public static final boolean DEFAULT_STREAM_ENABLED = false;

    public static final String URGE_SEND_LOCK_PREFIX = "its-my-go:agent:urge-send:";
    public static final String URGE_REFUND_SEND_LOCK_PREFIX = "its-my-go:agent:urge-refund-send:";
    public static final String URGE_PREPARE_LOCK_PREFIX = "its-my-go:agent:urge-prepare:";
    public static final int URGE_COOLDOWN_MINUTES = 10;

    public static final String FORM_KEY_PREFIX = "its-my-go:agent:form:";
    public static final long FORM_TTL_SECONDS = 660;
    public static final Duration FORM_TTL = Duration.ofSeconds(FORM_TTL_SECONDS);

    public static final Duration SHORT_RPC_DEADLINE = Duration.ofSeconds(15);
    public static final long HEARTBEAT_SECONDS = 20;
    public static final String TOOL_TICKET_KEY_PREFIX = "its-my-go:agent:tool-ticket:";
    public static final Duration TOOL_TICKET_TTL = Duration.ofMinutes(10);
    public static final String TOOL_TICKET_SEP = "|";
    public static final int DEFAULT_LIMIT = 5;

    public static final String WATCH_SCAN_LOCK_KEY = RedisCacheHelper.key("agent:watch-scan-lock");
    public static final Duration WATCH_SCAN_LOCK_TTL = Duration.ofSeconds(55);

    private AgentConstants() {
    }
}
