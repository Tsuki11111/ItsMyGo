package com.tsuk1.itsmygo.pojo.dto;

import com.tsuk1.itsmygo.pojo.vo.ChatMessageView;

import java.util.List;

/** 消息分页；peerLastReadMessageId 用于渲染「已读 / 未读」。 */
public record ChatMessagePage(
        List<ChatMessageView> records,
        boolean hasMore,
        Long peerLastReadMessageId) {
}
