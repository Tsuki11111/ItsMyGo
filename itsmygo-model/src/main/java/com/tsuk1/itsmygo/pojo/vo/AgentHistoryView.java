package com.tsuk1.itsmygo.pojo.vo;

import com.tsuk1.itsmygo.pojo.dto.AgentHistoryMessage;

import java.util.List;

public record AgentHistoryView(List<AgentHistoryMessage> messages) {
}
