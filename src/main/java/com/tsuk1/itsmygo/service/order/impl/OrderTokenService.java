package com.tsuk1.itsmygo.service.order.impl;

import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * 下单提交令牌：进入结算页领一个，下单时消费掉。
 *
 * <p>这是**防重复提交**的核心：用户连点两次「下单」只会成功一次。
 * key 里带 userId，别人的令牌用不了；TTL 让不用的令牌自然消失。</p>
 */
@Component
public class OrderTokenService {

    private static final String TOKEN_PREFIX = "its-my-go:order-token:";
    private static final Duration TOKEN_TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redisTemplate;

    public OrderTokenService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /** 发一个新令牌并返回给前端 */
    public String issue(Long userId) {
        String token = UUID.randomUUID().toString().replace("-", "");
        redisTemplate.opsForValue().set(tokenKey(userId, token), "1", TOKEN_TTL);
        return token;
    }

    /**
     * 消费令牌。DEL 本身是原子的：两个并发请求同时删同一个 key，
     * 只有一个返回 1，所以不需要额外加锁就能保证「只有一个请求能往下走」。
     */
    public void consume(Long userId, String token) {
        if (!Boolean.TRUE.equals(redisTemplate.delete(tokenKey(userId, token)))) {
            throw new BizException(ResultCode.BAD_REQUEST,
                    "订单已提交或令牌已失效，请勿重复提交");
        }
    }

    /** 业务失败时把令牌还回去，让用户可以修正后重试（比如库存不足改数量） */
    public void restore(Long userId, String token) {
        redisTemplate.opsForValue().set(tokenKey(userId, token), "1", TOKEN_TTL);
    }

    private String tokenKey(Long userId, String token) {
        return TOKEN_PREFIX + userId + ":" + token;
    }
}
