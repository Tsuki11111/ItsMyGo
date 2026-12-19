package com.tsuk1.itsmygo.task;

import com.tsuk1.itsmygo.service.support.AgentSessionEventService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class AgentSessionHeartbeatJob {

    private final AgentSessionEventService sessionEventService;

    public AgentSessionHeartbeatJob(AgentSessionEventService sessionEventService) {
        this.sessionEventService = sessionEventService;
    }

    /** 心跳：防止代理 / 浏览器把空闲连接当成断开 */
    @Scheduled(fixedDelay = 30_000)
    public void heartbeat() {
        sessionEventService.heartbeat();
    }
}
