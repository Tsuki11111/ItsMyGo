package com.tsuk1.itsmygo.common.checkin;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 签到 Redis Bitmap 封装。
 *
 * <p>key 形如 {@code its-my-go:checkin:{yyyyMM}:{userId}}，第 1 天对应 bit 0、
 * 第 31 天对应 bit 30。MySQL 的 {@code checkin_records} 才是签到事实源，
 * 位图丢失或写失败时从 MySQL 重建。</p>
 *
 * <p>共用 Redis 是 volatile-lru，所有 key 必须带 TTL：写位统一走
 * {@code SETBIT + EXPIRE} 的 Lua，避免「刚 SETBIT 还没 EXPIRE 就崩溃」留下永久 key。</p>
 */
@Component
public class CheckinRedisStore {

    private static final String PREFIX = "its-my-go:checkin:";

    private static final DateTimeFormatter MONTH_FORMAT = DateTimeFormatter.ofPattern("yyyyMM");

    /** 写入一个或多个 bit，然后统一刷新 TTL。ARGV[1] = TTL 秒，ARGV[2..] = bit 偏移量 */
    private static final RedisScript<Long> MARK_WITH_TTL = new DefaultRedisScript<>("""
            local key = KEYS[1]
            local ttl = tonumber(ARGV[1])
            -- 每个参数是一个「第几天 - 1」的 bit 偏移，逐个置 1
            for i = 2, #ARGV do
                redis.call('SETBIT', key, tonumber(ARGV[i]), 1)
            end
            -- 写完再刷新过期时间，保证 key 不会永不过期
            redis.call('EXPIRE', key, ttl)
            return #ARGV - 1
            """, Long.class);

    /**
     * 读出当月每一天的签到位，拼成 "0101..." 字符串；key 不存在时全是 0。
     * ARGV[1] = 当月天数。
     */
    private static final RedisScript<String> READ_SIGNED_DAYS = new DefaultRedisScript<>("""
            local key = KEYS[1]
            local days = tonumber(ARGV[1])
            local out = {}
            -- 从 bit 0（1 号）读到 bit days-1，每天一个 '0' 或 '1'
            for i = 0, days - 1 do
                out[i + 1] = tostring(redis.call('GETBIT', key, i))
            end
            return table.concat(out)
            """, String.class);

    private final StringRedisTemplate redisTemplate;

    public CheckinRedisStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /** 标记某天已签到（单日） */
    public void mark(Long userId, LocalDate date) {
        markMany(userId, YearMonth.from(date), List.of(date.getDayOfMonth()));
    }

    /** 批量标记当月已签到的日期（1-31），用于从 MySQL 重建位图 */
    public void markMany(Long userId, YearMonth month, List<Integer> days) {
        if (days.isEmpty()) {
            return;
        }
        Object[] args = new Object[days.size() + 1];
        args[0] = String.valueOf(ttlSeconds(month));
        for (int i = 0; i < days.size(); i++) {
            args[i + 1] = String.valueOf(days.get(i) - 1);
        }
        redisTemplate.execute(MARK_WITH_TTL, List.of(key(userId, month)), args);
    }

    /** 当月已签到的日期（1-31）；key 不存在时返回空列表，由调用方决定是否重建 */
    public List<Integer> signedDays(Long userId, YearMonth month) {
        String bits = redisTemplate.execute(READ_SIGNED_DAYS, List.of(key(userId, month)),
                String.valueOf(month.lengthOfMonth()));
        List<Integer> days = new ArrayList<>();
        if (bits == null) {
            return days;
        }
        for (int i = 0; i < bits.length(); i++) {
            if (bits.charAt(i) == '1') {
                days.add(i + 1);
            }
        }
        return days;
    }

    /** 位图 key 是否存在；不存在说明需要从 MySQL 重建 */
    public boolean exists(Long userId, YearMonth month) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(key(userId, month)));
    }

    /** 位图保留到次月 8 号，覆盖月初几天的跨月对账；至少 60 秒保证 TTL 永远为正 */
    public long ttlSeconds(YearMonth month) {
        LocalDateTime expireAt = month.plusMonths(1).atDay(8).atStartOfDay();
        long seconds = Duration.between(LocalDateTime.now(), expireAt).toSeconds();
        return Math.max(60, seconds);
    }

    private String key(Long userId, YearMonth month) {
        return PREFIX + MONTH_FORMAT.format(month) + ":" + userId;
    }
}
