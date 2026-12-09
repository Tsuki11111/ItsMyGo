package com.tsuk1.itsmygo.service.auth.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.Roles;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.auth.LoginRequest;
import com.tsuk1.itsmygo.pojo.dto.auth.LoginResponse;
import com.tsuk1.itsmygo.pojo.dto.auth.RegisterRequest;
import com.tsuk1.itsmygo.pojo.dto.auth.SmsCodeRequest;
import com.tsuk1.itsmygo.pojo.vo.auth.SmsCodeView;
import com.tsuk1.itsmygo.pojo.dto.auth.SmsLoginRequest;
import com.tsuk1.itsmygo.pojo.entity.user.User;
import com.tsuk1.itsmygo.pojo.entity.merchant.Merchant;
import com.tsuk1.itsmygo.mapper.merchant.MerchantMapper;
import com.tsuk1.itsmygo.mapper.user.UserMapper;
import com.tsuk1.itsmygo.common.security.TokenIssuer;
import com.tsuk1.itsmygo.service.auth.AuthService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
public class AuthServiceImpl implements AuthService {

    private static final String SMS_CODE_KEY = "its-my-go:auth:sms-code:";
    private static final String SMS_COOLDOWN_KEY = "its-my-go:auth:sms-cooldown:";
    private static final String SMS_FAIL_KEY = "its-my-go:auth:sms-fail:";
    private static final Duration SMS_CODE_TTL = Duration.ofMinutes(2);
    private static final Duration SMS_SEND_COOLDOWN = Duration.ofSeconds(60);
    private static final int SMS_MAX_ATTEMPTS = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * 「比对 + 删除」必须原子：先 GET 再 DEL 的话，同一个验证码的并发登录会都读到旧值、
     * 各发一个 token。返回 1 表示通过（已删码），0 表示失败（同时累计失败次数）。
     */
    private static final RedisScript<Long> SMS_VERIFY_SCRIPT = new DefaultRedisScript<>("""
            local cached = redis.call('GET', KEYS[1])
            if cached and cached == ARGV[1] then
                redis.call('DEL', KEYS[1])
                redis.call('DEL', KEYS[2])
                return 1
            end
            local fails = redis.call('INCR', KEYS[2])
            redis.call('EXPIRE', KEYS[2], ARGV[2])
            if fails >= tonumber(ARGV[3]) then
                redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final UserMapper userMapper;
    private final MerchantMapper merchantMapper;
    private final PasswordEncoder passwordEncoder;
    private final TokenIssuer tokenIssuer;
    private final StringRedisTemplate redisTemplate;

    public AuthServiceImpl(UserMapper userMapper, MerchantMapper merchantMapper,
                           PasswordEncoder passwordEncoder, TokenIssuer tokenIssuer,
                           StringRedisTemplate redisTemplate) {
        this.userMapper = userMapper;
        this.merchantMapper = merchantMapper;
        this.passwordEncoder = passwordEncoder;
        this.tokenIssuer = tokenIssuer;
        this.redisTemplate = redisTemplate;
    }

    @Override
    public LoginResponse register(RegisterRequest request) {
        User user = new User();
        user.setUsername(request.username());
        user.setPassword(passwordEncoder.encode(request.password()));
        user.setNickname(request.nickname() == null || request.nickname().isBlank()
                ? request.username() : request.nickname());
        user.setPhone("");
        user.setStatus(1);
        // 注册一律是顾客；管理员由数据库直接授予，不开放自助注册
        user.setRole(Roles.CUSTOMER);

        try {
            userMapper.insert(user);
        } catch (DuplicateKeyException e) {
            // 靠 users.uk_username 兜底，而不是「先查再插」——那中间有竞态窗口
            throw new BizException(ResultCode.BAD_REQUEST, "用户名已被占用");
        }
        return toResponse(user);
    }

    @Override
    public LoginResponse login(LoginRequest request) {
        User user = userMapper.selectOne(
                Wrappers.<User>lambdaQuery().eq(User::getUsername, request.username()));

        // 用户不存在与密码错误给同一句提示，不泄露账号是否已注册
        if (user == null || !passwordEncoder.matches(request.password(), user.getPassword())) {
            throw new BizException(ResultCode.UNAUTHORIZED, "用户名或密码错误");
        }
        if (Integer.valueOf(0).equals(user.getStatus())) {
            throw new BizException(ResultCode.FORBIDDEN, "账号已被禁用");
        }
        return toResponse(user);
    }

    @Override
    public SmsCodeView sendSmsCode(SmsCodeRequest request) {
        String phone = request.phone();
        // SETNX 成功才拿到这次发送机会：同一手机号 60 秒内并发重复发送也只有一次能过
        Boolean acquired = redisTemplate.opsForValue()
                .setIfAbsent(SMS_COOLDOWN_KEY + phone, "1", SMS_SEND_COOLDOWN);
        if (!Boolean.TRUE.equals(acquired)) {
            throw new BizException(ResultCode.TOO_MANY_REQUESTS, "发送太频繁，请 60 秒后再试");
        }
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        redisTemplate.opsForValue().set(SMS_CODE_KEY + phone, code, SMS_CODE_TTL);
        redisTemplate.delete(SMS_FAIL_KEY + phone); // 新码重置错误次数
        // 演示项目没有短信通道：验证码打日志并随响应回显（真实上线应删掉回显，改走短信下发）
        log.info("短信验证码（演示）：phone={} code={}", maskPhone(phone), code);
        return new SmsCodeView(code, SMS_CODE_TTL.toSeconds());
    }

    @Override
    public LoginResponse smsLogin(SmsLoginRequest request) {
        String phone = request.phone();
        Long verified = redisTemplate.execute(SMS_VERIFY_SCRIPT,
                List.of(SMS_CODE_KEY + phone, SMS_FAIL_KEY + phone),
                request.code(),
                String.valueOf(SMS_CODE_TTL.toSeconds()),
                String.valueOf(SMS_MAX_ATTEMPTS));
        if (verified == null || verified != 1L) {
            throw new BizException(ResultCode.BAD_REQUEST, "验证码错误或已过期");
        }

        User user = findByPhone(phone);
        if (user == null) {
            user = createCustomerByPhone(phone);
        }
        if (Integer.valueOf(0).equals(user.getStatus())) {
            throw new BizException(ResultCode.FORBIDDEN, "账号已被禁用");
        }
        return toResponse(user);
    }

    /** 手机号没有唯一索引：同一手机号有多条时取最早注册的一条（已知限制）。 */
    private User findByPhone(String phone) {
        return userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getPhone, phone)
                .orderByAsc(User::getId)
                .last("LIMIT 1"));
    }

    private User createCustomerByPhone(String phone) {
        User user = new User();
        user.setUsername("u" + phone);
        // 随机密码：验证码注册的账号没有可用密码，避免空口令；后续可走改密
        user.setPassword(passwordEncoder.encode(UUID.randomUUID().toString()));
        user.setNickname("手机用户" + phone.substring(phone.length() - 4));
        user.setPhone(phone);
        user.setStatus(1);
        user.setRole(Roles.CUSTOMER);
        try {
            userMapper.insert(user);
            return user;
        } catch (DuplicateKeyException e) {
            // 并发首登同一手机号：uk_username 兜底，回头用先插进去的那条
            User existing = findByPhone(phone);
            if (existing != null) {
                return existing;
            }
            throw new BizException(ResultCode.BAD_REQUEST, "手机号已被占用，请重试");
        }
    }

    private String maskPhone(String phone) {
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    private LoginResponse toResponse(User user) {
        String token = tokenIssuer.issue(user.getId(), user.getUsername(), user.getRole());
        Merchant merchant = user.getMerchantId() == null ? null
                : merchantMapper.selectById(user.getMerchantId());
        return new LoginResponse(token, user.getId(), user.getUsername(), user.getNickname(),
                user.getAvatar() == null ? "" : user.getAvatar(), user.getRole(),
                user.getMerchantId(),
                merchant == null ? "" : merchant.getName(),
                merchant == null ? "" : merchant.getStatus());
    }
}
