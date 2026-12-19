package com.tsuk1.itsmygo.common.constants;

import java.time.Duration;

/** 聊天会话、消息与 SSE 事件常量。 */
public final class ChatConstants {

    public static final String SENDER_CUSTOMER = "CUSTOMER";
    public static final String SENDER_MERCHANT = "MERCHANT";
    /** 买小购客服消息（催发货等）；sender_user_id 仍记发起顾客 */
    public static final String SENDER_AGENT = "AGENT";
    /** 平台系统通知（如实付款后提醒商家发货）；sender_user_id 记订单归属顾客 */
    public static final String SENDER_SYSTEM = "SYSTEM";

    public static final String TYPE_TEXT = "TEXT";
    public static final String TYPE_IMAGE = "IMAGE";
    public static final String TYPE_PRODUCT = "PRODUCT";
    public static final String TYPE_ORDER = "ORDER";
    /** 商家自动发起的“请核对订单”卡片；发货前可改收货地址 */
    public static final String TYPE_ORDER_CONFIRM = "ORDER_CONFIRM";

    public static final String SIDE_CUSTOMER = "CUSTOMER";
    public static final String SIDE_MERCHANT = "MERCHANT";

    public static final String CONNECTED = "connected";
    public static final String MESSAGE = "message";
    public static final String READ = "read";
    public static final String PRESENCE = "presence";

    public static final String TICKET_KEY_PREFIX = "its-my-go:chat:ticket:";
    public static final Duration TICKET_TTL = Duration.ofSeconds(60);

    public static final int DEFAULT_MESSAGE_SIZE = 30;
    public static final int MAX_TEXT_LENGTH = 2000;
    public static final int PREVIEW_LENGTH = 60;

    private ChatConstants() {
    }
}
