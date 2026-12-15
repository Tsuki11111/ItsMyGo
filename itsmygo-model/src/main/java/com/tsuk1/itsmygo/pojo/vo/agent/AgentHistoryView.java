package com.tsuk1.itsmygo.pojo.vo.agent;

import com.tsuk1.itsmygo.pojo.dto.agent.AgentHistoryMessage;

import java.util.List;

public record AgentHistoryView(List<AgentHistoryMessage> messages) {
}
