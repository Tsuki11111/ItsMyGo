package com.tsuk1.itsmygo;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.pojo.dto.auth.SmsCodeRequest;
import com.tsuk1.itsmygo.pojo.dto.auth.SmsLoginRequest;
import com.tsuk1.itsmygo.pojo.entity.user.User;
import com.tsuk1.itsmygo.common.constants.RoleConstants;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.concurrent.TimeUnit;

/**
 * 短信验证码登录：发码 / 冷却 / 一次性 / 错 5 次作废 / 自动注册 / 禁用账号。
 * 每个用例用独立手机号，避免 Redis 冷却与失败计数互相污染。
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SmsAuthControllerTest extends ApiTestBase {

    /** 唯一且合法的手机号（139 + 8 位序号），防止用例之间串 Redis key。 */
    private static String newPhone() {
        return "139" + String.format("%08d", Math.abs(System.nanoTime()) % 100_000_000L);
    }

    /** 发码并返回响应里的验证码；先清限流计数（sms-code 有 IP 限流，用例间会累积）。 */
    private String sendCode(String phone) throws Exception {
        resetRateLimits();
        String body = mockMvc.perform(post("/api/auth/sms-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SmsCodeRequest(phone))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).path("data").path("code").asText();
    }

    private ResultActions smsLogin(String phone, String code) throws Exception {
        return mockMvc.perform(post("/api/auth/sms-login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new SmsLoginRequest(phone, code))));
    }

    private User customerWithPhone(String phone, int status) {
        User user = new User();
        user.setUsername("e" + System.nanoTime());
        user.setPassword(passwordEncoder.encode("secret123"));
        user.setNickname("existing");
        user.setPhone(phone);
        user.setStatus(status);
        user.setRole(RoleConstants.CUSTOMER);
        userMapper.insert(user);
        return user;
    }

    @Test
    void sendCodeReturnsCodeAndStoresItInRedisWithTtl() throws Exception {
        String phone = newPhone();
        String code = sendCode(phone);

        assertThat(code).matches("\\d{6}");
        assertThat(redisTemplate.opsForValue().get("its-my-go:auth:sms-code:" + phone)).isEqualTo(code);
        Long ttl = redisTemplate.getExpire("its-my-go:auth:sms-code:" + phone, TimeUnit.SECONDS);
        assertThat(ttl).isNotNull().isBetween(1L, 120L);
    }

    @Test
    void secondSendWithinCooldownIsRejected() throws Exception {
        String phone = newPhone();
        sendCode(phone);

        mockMvc.perform(post("/api/auth/sms-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SmsCodeRequest(phone))))
                .andExpect(jsonPath("$.code").value(429));
    }

    @Test
    void smsLoginCreatesCustomerAndConsumesCode() throws Exception {
        String phone = newPhone();
        String code = sendCode(phone);

        String body = smsLogin(phone, code)
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.username").value("u" + phone))
                .andExpect(jsonPath("$.data.role").value("CUSTOMER"))
                .andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(body).path("data").path("token").asText()).isNotBlank();

        User created = userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getUsername, "u" + phone));
        assertThat(created).isNotNull();
        assertThat(created.getPhone()).isEqualTo(phone);
        assertThat(created.getStatus()).isEqualTo(1);

        // 一次性：同一个验证码第二次使用失败
        smsLogin(phone, code)
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("验证码错误或已过期"));
    }

    @Test
    void wrongCodeIsRejected() throws Exception {
        String phone = newPhone();
        String code = sendCode(phone);
        String wrong = "000000".equals(code) ? "111111" : "000000";

        smsLogin(phone, wrong)
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("验证码错误或已过期"));
    }

    @Test
    void fiveWrongAttemptsInvalidateCode() throws Exception {
        String phone = newPhone();
        String code = sendCode(phone);
        String wrong = "000000".equals(code) ? "111111" : "000000";

        for (int i = 0; i < 5; i++) {
            smsLogin(phone, wrong).andExpect(jsonPath("$.code").value(400));
        }
        // 错满 5 次后验证码作废，正确答案也登不进去
        smsLogin(phone, code).andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void existingPhoneReusesUser() throws Exception {
        String phone = newPhone();
        User existing = customerWithPhone(phone, 1);

        String code = sendCode(phone);
        smsLogin(phone, code)
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.username").value(existing.getUsername()));

        Long count = userMapper.selectCount(Wrappers.<User>lambdaQuery().eq(User::getPhone, phone));
        assertThat(count).isEqualTo(1L);
    }

    @Test
    void disabledAccountIsRejected() throws Exception {
        String phone = newPhone();
        customerWithPhone(phone, 0);

        String code = sendCode(phone);
        smsLogin(phone, code)
                .andExpect(jsonPath("$.code").value(403))
                .andExpect(jsonPath("$.message").value("账号已被禁用"));
    }

    @Test
    void invalidPhoneOrCodeFormatIsRejected() throws Exception {
        mockMvc.perform(post("/api/auth/sms-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SmsCodeRequest("12345"))))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("手机号格式错误"));

        mockMvc.perform(post("/api/auth/sms-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new SmsLoginRequest("13900000000", "abc"))))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("验证码格式错误"));
    }
}
