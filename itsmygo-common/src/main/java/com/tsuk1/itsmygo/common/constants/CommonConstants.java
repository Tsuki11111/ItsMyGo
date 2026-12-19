package com.tsuk1.itsmygo.common.constants;

import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.Set;
import java.util.regex.Pattern;

/** 跨领域通用常量：日志字段、分页上限、Redis key 前缀与缓存等待参数、时间格式。 */
public final class CommonConstants {

    public static final String TRACE_ID = "traceId";
    public static final String USER_ID = "userId";
    public static final String TRACE_HEADER = "X-Trace-Id";
    public static final Pattern TRACE_PATTERN = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    /** 本项目在共用 Redis 上的统一 key 前缀，避免与其他项目冲突 */
    public static final String REDIS_KEY_PREFIX = "its-my-go:";

    /** 拼接带项目统一前缀的 Redis key */
    public static String redisKey(String suffix) {
        return REDIS_KEY_PREFIX + suffix;
    }

    /** 审计切面放行的只读 HTTP 方法 */
    public static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    /** 分页接口每页最大条数 */
    public static final int MAX_PAGE_SIZE = 100;

    /** 加载锁的存活时间：只防「持有者崩了导致死锁」，要远小于一次业务耗时 */
    public static final Duration LOAD_LOCK_TTL = Duration.ofSeconds(5);
    /** 最多等 500ms；超时说明 Redis 或数据库出了问题，宁可快速失败也不放过去打数据库 */
    public static final long WAIT_INTERVAL_MILLIS = 50;
    public static final int MAX_WAIT_ROUNDS = 10;

    public static final DateTimeFormatter DATE_TIME_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final DateTimeFormatter DATE_MINUTE_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    public static final DateTimeFormatter MONTH_FORMATTER = DateTimeFormatter.ofPattern("yyyyMM");
    public static final DateTimeFormatter DAY_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");

    private CommonConstants() {
    }
}
