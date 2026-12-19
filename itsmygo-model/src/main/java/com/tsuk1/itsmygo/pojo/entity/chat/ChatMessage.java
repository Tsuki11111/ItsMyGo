package com.tsuk1.itsmygo.pojo.entity.chat;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 只追加的聊天消息；卡片内容存冻结快照，不回查商品/订单当前值。 */
@Data
@TableName("messages")
public class ChatMessage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long conversationId;

    private Long senderUserId;

    private String senderType;

    private String contentType;

    private String content;

    /** 商品/订单卡片 JSON 快照；非卡片为 null */
    private String cardData;

    private LocalDateTime createdAt;
}
