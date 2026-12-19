package com.tsuk1.itsmygo.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.entity.User;
import com.tsuk1.itsmygo.service.support.AgentSessionEventService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 会话实时事件（D61）：SSE 订阅、按用户隔离、事件带 sessionId。 */
class AgentSessionEventServiceTest extends ApiTestBase {

    @Autowired
    private AgentSessionEventService eventService;

    private long userId(String username) {
        User user = userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getUsername, username));
        return user.getId();
    }

    private MvcResult subscribe(String token) throws Exception {
        return mockMvc.perform(get("/api/agent/events").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(request().asyncStarted())
                .andReturn();
    }

    @Test
    void subscriberReceivesSessionUpdatedEvent() throws Exception {
        String username = "se" + System.nanoTime();
        String token = customerToken(username);
        long uid = userId(username);

        MvcResult result = subscribe(token);
        assertThat(result.getResponse().getContentAsString()).contains("connected");

        eventService.notifySessionUpdated(uid, "sess-live-1");

        String body = result.getResponse().getContentAsString();
        assertThat(body).contains("session-updated");
        assertThat(body).contains("sess-live-1");
    }

    @Test
    void eventIsDeliveredOnlyToTheTargetUser() throws Exception {
        String aName = "sea" + System.nanoTime();
        String bName = "seb" + System.nanoTime();
        String aToken = customerToken(aName);
        String bToken = customerToken(bName);
        long aId = userId(aName);

        MvcResult aResult = subscribe(aToken);
        MvcResult bResult = subscribe(bToken);

        eventService.notifySessionUpdated(aId, "sess-only-a");

        assertThat(aResult.getResponse().getContentAsString()).contains("sess-only-a");
        assertThat(bResult.getResponse().getContentAsString()).doesNotContain("sess-only-a");
    }

    @Test
    void anonymousSubscriptionIsRejected() throws Exception {
        mockMvc.perform(get("/api/agent/events"))
                .andExpect(status().isUnauthorized());
    }
}
