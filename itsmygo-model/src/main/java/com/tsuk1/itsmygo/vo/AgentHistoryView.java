package com.tsuk1.itsmygo.vo;

import com.tsuk1.itsmygo.dto.AgentHistoryMessage;

import java.util.List;

public record AgentHistoryView(List<AgentHistoryMessage> messages) {
}
