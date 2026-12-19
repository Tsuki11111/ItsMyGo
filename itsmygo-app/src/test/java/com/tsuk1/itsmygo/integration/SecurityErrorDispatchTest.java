package com.tsuk1.itsmygo.integration;

import jakarta.servlet.DispatcherType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * 错误页分派不能被当成未登录请求拦下。
 *
 * <p>SSE 客户端断开后 Tomcat 会用 <b>INCLUDE</b> 分派渲染 `/error`；此时响应已经提交，
 * 若再走鉴权失败，ExceptionTranslationFilter 无法回写 403，会刷
 * 「Unable to handle the Spring Security Exception because the response is already committed」。
 * `dispatcherTypeMatchers(ASYNC, ERROR)` 不覆盖 INCLUDE，必须显式放行 `/error`。</p>
 */
class SecurityErrorDispatchTest extends ApiTestBase {

    @Test
    void errorPageIncludeDispatchIsNotRejectedBySecurity() throws Exception {
        int status = mockMvc.perform(get("/error").with((request) -> {
            request.setDispatcherType(DispatcherType.INCLUDE);
            return request;
        })).andReturn().getResponse().getStatus();
        assertThat(status).isNotIn(401, 403);
    }
}
