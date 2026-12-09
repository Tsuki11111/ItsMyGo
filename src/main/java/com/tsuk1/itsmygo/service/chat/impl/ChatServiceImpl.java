package com.tsuk1.itsmygo.service.chat.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.Roles;
import com.tsuk1.itsmygo.common.chat.ChatEvent;
import com.tsuk1.itsmygo.common.chat.ChatStreamRegistry;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.chat.ChatCard;
import com.tsuk1.itsmygo.pojo.dto.chat.ChatMessagePage;
import com.tsuk1.itsmygo.pojo.vo.chat.ChatMessageView;
import com.tsuk1.itsmygo.pojo.vo.chat.ChatUnreadView;
import com.tsuk1.itsmygo.pojo.vo.chat.ConversationView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.dto.chat.SendChatMessageRequest;
import com.tsuk1.itsmygo.pojo.dto.chat.StartConversationRequest;
import com.tsuk1.itsmygo.pojo.entity.chat.ChatMessage;
import com.tsuk1.itsmygo.pojo.entity.chat.Conversation;
import com.tsuk1.itsmygo.pojo.entity.merchant.Merchant;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;
import com.tsuk1.itsmygo.pojo.entity.order.OrderStatus;
import com.tsuk1.itsmygo.pojo.entity.product.Product;
import com.tsuk1.itsmygo.pojo.entity.user.User;
import com.tsuk1.itsmygo.mapper.chat.ChatMessageMapper;
import com.tsuk1.itsmygo.mapper.chat.ConversationMapper;
import com.tsuk1.itsmygo.mapper.merchant.MerchantMapper;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.mapper.product.ProductMapper;
import com.tsuk1.itsmygo.mapper.user.UserMapper;
import com.tsuk1.itsmygo.common.identity.CurrentUser;
import com.tsuk1.itsmygo.service.chat.ChatService;
import com.tsuk1.itsmygo.service.common.StorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Slf4j
@Service
public class ChatServiceImpl implements ChatService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int DEFAULT_MESSAGE_SIZE = 30;
    private static final int MAX_TEXT_LENGTH = 2000;
    private static final int PREVIEW_LENGTH = 60;

    private final ConversationMapper conversationMapper;
    private final ChatMessageMapper chatMessageMapper;
    private final UserMapper userMapper;
    private final MerchantMapper merchantMapper;
    private final ProductMapper productMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final StorageService storageService;
    private final ChatStreamRegistry registry;
    private final ObjectMapper objectMapper;

    public ChatServiceImpl(ConversationMapper conversationMapper, ChatMessageMapper chatMessageMapper,
                           UserMapper userMapper, MerchantMapper merchantMapper,
                           ProductMapper productMapper, OrderMapper orderMapper,
                           OrderItemMapper orderItemMapper, StorageService storageService,
                           ChatStreamRegistry registry, ObjectMapper objectMapper) {
        this.conversationMapper = conversationMapper;
        this.chatMessageMapper = chatMessageMapper;
        this.userMapper = userMapper;
        this.merchantMapper = merchantMapper;
        this.productMapper = productMapper;
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.storageService = storageService;
        this.registry = registry;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional
    public ConversationView startConversation(CurrentUser user, StartConversationRequest request) {
        requireNotAdmin(user);
        if (request.productId() != null && request.orderId() != null) {
            throw new BizException(ResultCode.BAD_REQUEST, "一次只能附带一种卡片");
        }

        Merchant merchant = merchantMapper.selectById(request.merchantId());
        if (merchant == null || !Merchant.ACTIVE.equals(merchant.getStatus())) {
            throw new BizException(ResultCode.NOT_FOUND, "店铺不存在或已停用");
        }
        if (merchant.getOwnerUserId() == null
                && merchant.getId() != Merchant.PLATFORM_MERCHANT_ID) {
            throw new BizException(ResultCode.BAD_REQUEST, "店铺暂未绑定商家账号");
        }
        if (user.merchantId() != null && user.merchantId().equals(merchant.getId())) {
            throw new BizException(ResultCode.BAD_REQUEST, "不能联系自己的店铺");
        }

        int inserted = conversationMapper.insertIgnore(user.id(), merchant.getId());
        Conversation conversation = conversationMapper.selectOne(Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getCustomerUserId, user.id())
                .eq(Conversation::getMerchantId, merchant.getId()));
        if (conversation == null) {
            throw new BizException(ResultCode.INTERNAL_ERROR, "会话创建失败");
        }

        // 只在新建会话时附带卡片，避免每次点「联系卖家」都重复发卡片
        if (inserted > 0 && request.productId() != null) {
            ChatCard.Product card = buildProductCard(request.productId(), merchant.getId());
            appendMessage(conversation, user.id(), ChatMessage.SENDER_CUSTOMER,
                    ChatMessage.TYPE_PRODUCT, card.name(), objectMapper.writeValueAsString(card));
        } else if (inserted > 0 && request.orderId() != null) {
            ChatCard.Order card = buildOrderCard(request.orderId(), conversation);
            appendMessage(conversation, user.id(), ChatMessage.SENDER_CUSTOMER,
                    ChatMessage.TYPE_ORDER, card.orderNo(), objectMapper.writeValueAsString(card));
        }

        Conversation fresh = conversationMapper.selectById(conversation.getId());
        User customer = userMapper.selectById(fresh.getCustomerUserId());
        return toConversationView(fresh, Conversation.SIDE_CUSTOMER,
                registry.isMerchantOnline(fresh.getMerchantId()), merchant, customer);
    }

    @Override
    public PageResponse<ConversationView> customerConversations(CurrentUser user, int page, int size) {
        requireNotAdmin(user);
        Page<Conversation> result = conversationMapper.selectPage(page(page, size),
                Wrappers.<Conversation>lambdaQuery()
                        .eq(Conversation::getCustomerUserId, user.id())
                        .isNotNull(Conversation::getLastMessageId)
                        .orderByDesc(Conversation::getLastMessageAt)
                        .orderByDesc(Conversation::getId));
        return toConversationPage(result, Conversation.SIDE_CUSTOMER);
    }

    @Override
    public ConversationView customerConversation(CurrentUser user, Long conversationId) {
        requireNotAdmin(user);
        Conversation conversation = requireCustomerConversation(conversationId, user.id());
        return detailView(conversation, Conversation.SIDE_CUSTOMER);
    }

    @Override
    public ChatMessagePage customerMessages(CurrentUser user, Long conversationId,
                                            Long beforeId, Long afterId, int size) {
        requireNotAdmin(user);
        Conversation conversation = requireCustomerConversation(conversationId, user.id());
        return messagePage(conversation, Conversation.SIDE_CUSTOMER, beforeId, afterId, size);
    }

    @Override
    @Transactional
    public ChatMessageView customerSend(CurrentUser user, Long conversationId,
                                        SendChatMessageRequest request) {
        requireNotAdmin(user);
        Conversation conversation = requireCustomerConversation(conversationId, user.id());
        return send(conversation, Conversation.SIDE_CUSTOMER, user.id(), request);
    }

    @Override
    @Transactional
    public ChatMessageView sendAgentText(long customerUserId, long merchantId, String text) {
        if (!StringUtils.hasText(text)) {
            throw new BizException(ResultCode.BAD_REQUEST, "消息内容不能为空");
        }
        Merchant merchant = merchantMapper.selectById(merchantId);
        if (merchant == null || !Merchant.ACTIVE.equals(merchant.getStatus())) {
            throw new BizException(ResultCode.NOT_FOUND, "店铺不存在或已停用");
        }
        if (merchant.getOwnerUserId() == null
                && merchant.getId() != Merchant.PLATFORM_MERCHANT_ID) {
            throw new BizException(ResultCode.BAD_REQUEST, "店铺暂未绑定商家账号");
        }
        conversationMapper.insertIgnore(customerUserId, merchantId);
        Conversation conversation = conversationMapper.selectOne(Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getCustomerUserId, customerUserId)
                .eq(Conversation::getMerchantId, merchantId));
        if (conversation == null) {
            throw new BizException(ResultCode.INTERNAL_ERROR, "会话创建失败");
        }
        String content = text.trim();
        if (content.length() > MAX_TEXT_LENGTH) {
            content = content.substring(0, MAX_TEXT_LENGTH);
        }
        // sender_user_id 仍记发起顾客（表非空），展示与未读由 sender_type=AGENT 决定
        ChatMessage message = appendMessage(conversation, customerUserId,
                ChatMessage.SENDER_AGENT, ChatMessage.TYPE_TEXT, content, null);
        return toMessageView(message);
    }

    @Override
    @Transactional
    public void notifyOrderPaid(Order order) {
        if (order == null || order.getUserId() == null || order.getMerchantId() == null) {
            return;
        }
        Merchant merchant = merchantMapper.selectById(order.getMerchantId());
        if (merchant == null || !Merchant.ACTIVE.equals(merchant.getStatus())) {
            log.warn("订单 {} 支付成功，但店铺 {} 不存在/已停用，跳过商家发货通知",
                    order.getOrderNo(), order.getMerchantId());
            return;
        }
        if (merchant.getOwnerUserId() == null
                && !Objects.equals(merchant.getId(), Merchant.PLATFORM_MERCHANT_ID)) {
            log.warn("订单 {} 支付成功，但店铺 {} 未绑定商家账号，跳过发货通知",
                    order.getOrderNo(), merchant.getId());
            return;
        }
        conversationMapper.insertIgnore(order.getUserId(), order.getMerchantId());
        Conversation conversation = conversationMapper.selectOne(Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getCustomerUserId, order.getUserId())
                .eq(Conversation::getMerchantId, order.getMerchantId()));
        if (conversation == null) {
            log.warn("订单 {} 支付成功，但会话创建失败，跳过商家发货通知", order.getOrderNo());
            return;
        }
        List<OrderItem> items = orderItemMapper.selectList(Wrappers.<OrderItem>lambdaQuery()
                .eq(OrderItem::getOrderId, order.getId()));
        String firstItem = items.isEmpty() ? "商品"
                : (StringUtils.hasText(items.get(0).getProductName())
                        ? items.get(0).getProductName() : "商品");
        String content = String.format("订单 %s 已支付，请及时发货：%s 等 %d 件，金额 ¥%s。",
                order.getOrderNo(), firstItem, items.size(), order.getTotalAmount());
        if (content.length() > MAX_TEXT_LENGTH) {
            content = content.substring(0, MAX_TEXT_LENGTH);
        }
        // sender_type=SYSTEM：商家未读 +1；SSE 同时推给顾客与商家（顾客侧仅作确认，不加未读）
        appendMessage(conversation, order.getUserId(), ChatMessage.SENDER_SYSTEM,
                ChatMessage.TYPE_TEXT, content, null);
        log.info("已通知商家发货：订单 {}，店铺 {}", order.getOrderNo(), order.getMerchantId());
    }

    @Override
    @Transactional
    public ChatMessageView sendOrderConfirmRequest(Order order) {
        if (order == null || order.getUserId() == null || order.getMerchantId() == null) {
            throw new BizException(ResultCode.BAD_REQUEST, "订单信息不完整，无法发送确认卡片");
        }
        Merchant merchant = merchantMapper.selectById(order.getMerchantId());
        if (merchant == null || !Merchant.ACTIVE.equals(merchant.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "店铺不存在或已停用");
        }
        conversationMapper.insertIgnore(order.getUserId(), order.getMerchantId());
        Conversation conversation = conversationMapper.selectOne(Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getCustomerUserId, order.getUserId())
                .eq(Conversation::getMerchantId, order.getMerchantId()));
        if (conversation == null) {
            throw new BizException(ResultCode.INTERNAL_ERROR, "会话创建失败");
        }
        ChatCard.Order card;
        String cardData;
        try {
            card = buildOrderCard(order.getId(), conversation);
            cardData = objectMapper.writeValueAsString(card);
        } catch (Exception e) {
            throw new BizException(ResultCode.INTERNAL_ERROR, "订单卡片生成失败");
        }
        // sender_type=MERCHANT：顾客未读 +1；sender_user_id 记商家账号（平台自营店取管理员兜底）
        ChatMessage message = appendMessage(conversation, merchantSenderId(merchant, order.getUserId()),
                ChatMessage.SENDER_MERCHANT, ChatMessage.TYPE_ORDER_CONFIRM,
                order.getOrderNo(), cardData);
        log.info("已发送订单确认卡片：订单 {}，顾客 {}", order.getOrderNo(), order.getUserId());
        return toMessageView(message);
    }

    @Override
    @Transactional
    public void notifyOrderAddressChanged(Order order) {
        if (order == null || order.getUserId() == null || order.getMerchantId() == null) {
            return;
        }
        Conversation conversation = conversationMapper.selectOne(Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getCustomerUserId, order.getUserId())
                .eq(Conversation::getMerchantId, order.getMerchantId()));
        if (conversation == null) {
            return;
        }
        String content = String.format("买家已修改收货地址：%s %s，%s。发货前请按新地址寄送。",
                order.getReceiver(), order.getPhone(), order.getAddress());
        if (content.length() > MAX_TEXT_LENGTH) {
            content = content.substring(0, MAX_TEXT_LENGTH);
        }
        appendMessage(conversation, order.getUserId(), ChatMessage.SENDER_SYSTEM,
                ChatMessage.TYPE_TEXT, content, null);
        log.info("已通知商家地址变更：订单 {}", order.getOrderNo());
    }

    /** 商家侧发消息用的 sender_user_id：店主优先，平台自营店取管理员兜底（非空约束） */
    private Long merchantSenderId(Merchant merchant, Long fallbackUserId) {
        if (merchant.getOwnerUserId() != null) {
            return merchant.getOwnerUserId();
        }
        List<User> admins = userMapper.selectList(Wrappers.<User>lambdaQuery()
                .eq(User::getRole, Roles.ADMIN)
                .eq(User::getStatus, 1)
                .last("LIMIT 1"));
        return admins.isEmpty() ? fallbackUserId : admins.get(0).getId();
    }

    @Override
    @Transactional
    public long customerRead(CurrentUser user, Long conversationId, Long lastMessageId) {
        requireNotAdmin(user);
        Conversation conversation = requireCustomerConversation(conversationId, user.id());
        return markRead(conversation, Conversation.SIDE_CUSTOMER, lastMessageId);
    }

    @Override
    public ChatUnreadView unread(CurrentUser user) {
        if (user.isAdmin()) {
            // 平台自营店的商家侧未读由管理员共同承担
            return new ChatUnreadView(0,
                    conversationMapper.sumMerchantUnread(Merchant.PLATFORM_MERCHANT_ID));
        }
        requireNotAdmin(user);
        long customerUnread = conversationMapper.sumCustomerUnread(user.id());
        long merchantUnread = user.isMerchant()
                ? conversationMapper.sumMerchantUnread(user.merchantId()) : 0;
        return new ChatUnreadView(customerUnread, merchantUnread);
    }

    @Override
    public PageResponse<ConversationView> merchantConversations(CurrentUser user, int page, int size) {
        requireMerchant(user);
        Page<Conversation> result = conversationMapper.selectPage(page(page, size),
                Wrappers.<Conversation>lambdaQuery()
                        .eq(Conversation::getMerchantId, user.merchantId())
                        .isNotNull(Conversation::getLastMessageId)
                        .orderByDesc(Conversation::getLastMessageAt)
                        .orderByDesc(Conversation::getId));
        return toConversationPage(result, Conversation.SIDE_MERCHANT);
    }

    @Override
    public ConversationView merchantConversation(CurrentUser user, Long conversationId) {
        requireMerchant(user);
        Conversation conversation = requireMerchantConversation(conversationId, user.merchantId());
        return detailView(conversation, Conversation.SIDE_MERCHANT);
    }

    @Override
    public ChatMessagePage merchantMessages(CurrentUser user, Long conversationId,
                                            Long beforeId, Long afterId, int size) {
        requireMerchant(user);
        Conversation conversation = requireMerchantConversation(conversationId, user.merchantId());
        return messagePage(conversation, Conversation.SIDE_MERCHANT, beforeId, afterId, size);
    }

    @Override
    @Transactional
    public ChatMessageView merchantSend(CurrentUser user, Long conversationId,
                                        SendChatMessageRequest request) {
        requireMerchant(user);
        Conversation conversation = requireMerchantConversation(conversationId, user.merchantId());
        return send(conversation, Conversation.SIDE_MERCHANT, user.id(), request);
    }

    @Override
    @Transactional
    public long merchantRead(CurrentUser user, Long conversationId, Long lastMessageId) {
        requireMerchant(user);
        Conversation conversation = requireMerchantConversation(conversationId, user.merchantId());
        return markRead(conversation, Conversation.SIDE_MERCHANT, lastMessageId);
    }

    // ── 平台自营店：管理员以商家身份处理会话 ──

    @Override
    public PageResponse<ConversationView> adminConversations(CurrentUser user, int page, int size) {
        requireAdmin(user);
        Page<Conversation> result = conversationMapper.selectPage(page(page, size),
                Wrappers.<Conversation>lambdaQuery()
                        .eq(Conversation::getMerchantId, Merchant.PLATFORM_MERCHANT_ID)
                        .isNotNull(Conversation::getLastMessageId)
                        .orderByDesc(Conversation::getLastMessageAt)
                        .orderByDesc(Conversation::getId));
        return toConversationPage(result, Conversation.SIDE_MERCHANT);
    }

    @Override
    public ConversationView adminConversation(CurrentUser user, Long conversationId) {
        requireAdmin(user);
        Conversation conversation = requirePlatformConversation(conversationId);
        return detailView(conversation, Conversation.SIDE_MERCHANT);
    }

    @Override
    public ChatMessagePage adminMessages(CurrentUser user, Long conversationId,
                                         Long beforeId, Long afterId, int size) {
        requireAdmin(user);
        Conversation conversation = requirePlatformConversation(conversationId);
        return messagePage(conversation, Conversation.SIDE_MERCHANT, beforeId, afterId, size);
    }

    @Override
    @Transactional
    public ChatMessageView adminSend(CurrentUser user, Long conversationId,
                                     SendChatMessageRequest request) {
        requireAdmin(user);
        Conversation conversation = requirePlatformConversation(conversationId);
        return send(conversation, Conversation.SIDE_MERCHANT, user.id(), request);
    }

    @Override
    @Transactional
    public long adminRead(CurrentUser user, Long conversationId, Long lastMessageId) {
        requireAdmin(user);
        Conversation conversation = requirePlatformConversation(conversationId);
        return markRead(conversation, Conversation.SIDE_MERCHANT, lastMessageId);
    }

    // ── 发送 / 已读 ──

    private ChatMessageView send(Conversation conversation, String senderType, Long senderUserId,
                                 SendChatMessageRequest request) {
        Merchant merchant = merchantMapper.selectById(conversation.getMerchantId());
        if (merchant == null || !Merchant.ACTIVE.equals(merchant.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "店铺已停用，暂时无法发送消息");
        }

        String type = request.type() == null ? "" : request.type().trim().toUpperCase();
        String content;
        String cardData = null;
        // Java 14+ 的 switch 表达式：每个 case 用箭头写法，直接给 content/cardData 赋值，
        // 不需要写 break；default 直接抛异常。
        switch (type) {
            case ChatMessage.TYPE_TEXT -> {
                if (!StringUtils.hasText(request.text())) {
                    throw new BizException(ResultCode.BAD_REQUEST, "消息内容不能为空");
                }
                content = request.text().trim();
                if (content.length() > MAX_TEXT_LENGTH) {
                    throw new BizException(ResultCode.BAD_REQUEST,
                            "消息不能超过 " + MAX_TEXT_LENGTH + " 字");
                }
            }
            case ChatMessage.TYPE_IMAGE -> {
                if (!storageService.isChatImageUrl(request.imageUrl())) {
                    throw new BizException(ResultCode.BAD_REQUEST, "图片地址不合法，请重新上传");
                }
                content = request.imageUrl();
            }
            case ChatMessage.TYPE_PRODUCT -> {
                if (request.productId() == null) {
                    throw new BizException(ResultCode.BAD_REQUEST, "缺少商品 ID");
                }
                ChatCard.Product card = buildProductCard(request.productId(), conversation.getMerchantId());
                content = card.name();
                cardData = objectMapper.writeValueAsString(card);
            }
            case ChatMessage.TYPE_ORDER -> {
                if (request.orderId() == null) {
                    throw new BizException(ResultCode.BAD_REQUEST, "缺少订单 ID");
                }
                ChatCard.Order card = buildOrderCard(request.orderId(), conversation);
                content = card.orderNo();
                cardData = objectMapper.writeValueAsString(card);
            }
            default -> throw new BizException(ResultCode.BAD_REQUEST, "不支持的消息类型");
        }

        ChatMessage message = appendMessage(conversation, senderUserId, senderType, type, content, cardData);
        return toMessageView(message);
    }

    private long markRead(Conversation conversation, String side, Long lastMessageId) {
        if (lastMessageId == null || lastMessageId <= 0) {
            return side.equals(Conversation.SIDE_CUSTOMER)
                    ? conversation.getCustomerUnread() : conversation.getMerchantUnread();
        }
        long lastId = conversation.getLastMessageId() == null ? 0 : conversation.getLastMessageId();
        long effective = Math.min(lastMessageId, lastId);

        if (side.equals(Conversation.SIDE_CUSTOMER)) {
            conversationMapper.advanceCustomerRead(conversation.getId(), effective);
            conversationMapper.recountCustomerUnread(conversation.getId());
        } else {
            conversationMapper.advanceMerchantRead(conversation.getId(), effective);
            conversationMapper.recountMerchantUnread(conversation.getId());
        }

        Conversation fresh = conversationMapper.selectById(conversation.getId());
        long unread = Conversation.SIDE_CUSTOMER.equals(side)
                ? conversationMapper.sumCustomerUnread(fresh.getCustomerUserId())
                : conversationMapper.sumMerchantUnread(fresh.getMerchantId());

        Merchant merchant = merchantMapper.selectById(conversation.getMerchantId());
        List<Long> peerUserIds = Conversation.SIDE_CUSTOMER.equals(side)
                ? merchantRecipients(merchant)
                : List.of(conversation.getCustomerUserId());
        if (!peerUserIds.isEmpty()) {
            String readerType = side;
            Long conversationId = conversation.getId();
            afterCommit(() -> {
                for (Long peerUserId : peerUserIds) {
                    registry.sendToUser(peerUserId, ChatEvent.READ,
                            new ChatEvent.Read(conversationId, readerType, effective));
                }
            });
        }
        return unread;
    }

    private ChatMessage appendMessage(Conversation conversation, Long senderUserId, String senderType,
                                      String contentType, String content, String cardData) {
        ChatMessage message = new ChatMessage();
        message.setConversationId(conversation.getId());
        message.setSenderUserId(senderUserId);
        message.setSenderType(senderType);
        message.setContentType(contentType);
        message.setContent(content);
        message.setCardData(cardData);
        message.setCreatedAt(LocalDateTime.now());
        chatMessageMapper.insert(message);

        String preview = preview(contentType, content);
        conversationMapper.updateLastMessage(conversation.getId(), message.getId(), preview,
                message.getCreatedAt());
        // MERCHANT 消息加顾客未读；CUSTOMER / AGENT 都加商家未读
        // （AGENT 是买小购替顾客发给商家的通知，顾客自己不需要未读）
        boolean fromMerchant = ChatMessage.SENDER_MERCHANT.equals(senderType);
        conversationMapper.addUnread(conversation.getId(),
                fromMerchant ? 1 : 0, fromMerchant ? 0 : 1);

        Long conversationId = conversation.getId();
        Long messageId = message.getId();
        afterCommit(() -> pushMessage(conversationId, messageId));
        return message;
    }

    private void pushMessage(Long conversationId, Long messageId) {
        Conversation conversation = conversationMapper.selectById(conversationId);
        ChatMessage message = chatMessageMapper.selectById(messageId);
        if (conversation == null || message == null) {
            return;
        }
        Merchant merchant = merchantMapper.selectById(conversation.getMerchantId());
        User customer = userMapper.selectById(conversation.getCustomerUserId());
        ChatMessageView view = toMessageView(message);

        if (customer != null) {
            ConversationView customerView = toConversationView(conversation,
                    Conversation.SIDE_CUSTOMER, registry.isMerchantOnline(conversation.getMerchantId()),
                    merchant, customer);
            registry.sendToUser(customer.getId(), ChatEvent.MESSAGE,
                    new ChatEvent.Message(Conversation.SIDE_CUSTOMER, view, customerView,
                            conversationMapper.sumCustomerUnread(customer.getId())));
        }
        List<Long> recipients = merchantRecipients(merchant);
        if (merchant != null && !recipients.isEmpty()) {
            ConversationView merchantView = toConversationView(conversation,
                    Conversation.SIDE_MERCHANT, false, merchant, customer);
            long unread = conversationMapper.sumMerchantUnread(merchant.getId());
            for (Long recipient : recipients) {
                registry.sendToUser(recipient, ChatEvent.MESSAGE,
                        new ChatEvent.Message(Conversation.SIDE_MERCHANT, view, merchantView, unread));
            }
        }
    }

    // ── 查询与组装 ──

    private ChatMessagePage messagePage(Conversation conversation, String side,
                                        Long beforeId, Long afterId, int size) {
        int limit = normalizeSize(size);
        List<ChatMessage> rows = chatMessageMapper.selectRecent(conversation.getId(),
                beforeId, afterId, limit + 1);
        boolean hasMore = rows.size() > limit;
        if (hasMore) {
            rows = rows.subList(0, limit);
        }
        List<ChatMessageView> records = new ArrayList<>(rows.size());
        for (ChatMessage row : rows) {
            records.add(toMessageView(row));
        }
        java.util.Collections.reverse(records);
        Long peerLastRead = Conversation.SIDE_CUSTOMER.equals(side)
                ? conversation.getMerchantLastReadMessageId()
                : conversation.getCustomerLastReadMessageId();
        return new ChatMessagePage(records, hasMore, peerLastRead);
    }

    private PageResponse<ConversationView> toConversationPage(Page<Conversation> result, String side) {
        List<Conversation> records = result.getRecords();
        // 这一页涉及的店铺 / 顾客各查一次，再按 id 组装，避免每行查库（N+1）
        List<Long> merchantIds = new ArrayList<>(records.size());
        List<Long> customerIds = new ArrayList<>(records.size());
        for (Conversation conversation : records) {
            merchantIds.add(conversation.getMerchantId());
            customerIds.add(conversation.getCustomerUserId());
        }
        Map<Long, Merchant> merchants = loadMerchants(merchantIds);
        Map<Long, User> customers = loadUsers(customerIds);

        boolean customerSide = Conversation.SIDE_CUSTOMER.equals(side);
        List<ConversationView> views = new ArrayList<>(records.size());
        for (Conversation conversation : records) {
            boolean peerOnline = customerSide
                    && registry.isMerchantOnline(conversation.getMerchantId());
            views.add(toConversationView(conversation, side, peerOnline,
                    merchants.get(conversation.getMerchantId()),
                    customers.get(conversation.getCustomerUserId())));
        }
        return new PageResponse<>(views, result.getTotal(), result.getCurrent(), result.getSize());
    }

    private ConversationView detailView(Conversation conversation, String side) {
        Merchant merchant = merchantMapper.selectById(conversation.getMerchantId());
        User customer = userMapper.selectById(conversation.getCustomerUserId());
        return toConversationView(conversation, side,
                Conversation.SIDE_CUSTOMER.equals(side)
                        && registry.isMerchantOnline(conversation.getMerchantId()),
                merchant, customer);
    }

    private ConversationView toConversationView(Conversation conversation, String side,
                                                boolean peerOnline, Merchant merchant, User customer) {
        long unread = Conversation.SIDE_CUSTOMER.equals(side)
                ? value(conversation.getCustomerUnread())
                : value(conversation.getMerchantUnread());
        return new ConversationView(
                conversation.getId(),
                conversation.getMerchantId(),
                merchant == null ? "" : merchant.getName(),
                merchant == null ? "" : merchant.getLogo(),
                conversation.getCustomerUserId(),
                customerName(customer),
                customer == null ? "" : customer.getAvatar(),
                conversation.getLastMessageId(),
                conversation.getLastMessagePreview(),
                conversation.getLastMessageAt(),
                unread,
                peerOnline,
                conversation.getCreatedAt());
    }

    private ChatMessageView toMessageView(ChatMessage message) {
        JsonNode card = message.getCardData() == null ? null : objectMapper.readTree(message.getCardData());
        return new ChatMessageView(message.getId(), message.getConversationId(),
                message.getSenderUserId(), message.getSenderType(), message.getContentType(),
                message.getContent(), card, message.getCreatedAt());
    }

    // ── 卡片 ──

    private ChatCard.Product buildProductCard(Long productId, Long merchantId) {
        Product product = productMapper.selectById(productId);
        if (product == null || !Objects.equals(product.getMerchantId(), merchantId)) {
            throw new BizException(ResultCode.NOT_FOUND, "商品不存在");
        }
        return new ChatCard.Product(product.getId(), product.getName(), product.getMainImage(),
                product.getPrice(), product.getMerchantId(), product.getStatus());
    }

    private ChatCard.Order buildOrderCard(Long orderId, Conversation conversation) {
        Order order = orderMapper.selectById(orderId);
        if (order == null
                || !Objects.equals(order.getMerchantId(), conversation.getMerchantId())
                || !Objects.equals(order.getUserId(), conversation.getCustomerUserId())) {
            throw new BizException(ResultCode.NOT_FOUND, "订单不存在");
        }
        OrderItem first = orderItemMapper.selectOne(Wrappers.<OrderItem>lambdaQuery()
                .eq(OrderItem::getOrderId, order.getId())
                .orderByAsc(OrderItem::getId)
                .last("LIMIT 1"));
        String statusLabel;
        try {
            statusLabel = OrderStatus.valueOf(order.getStatus()).label();
        } catch (IllegalArgumentException e) {
            statusLabel = order.getStatus();
        }
        return new ChatCard.Order(order.getId(), order.getOrderNo(), order.getStatus(), statusLabel,
                order.getTotalAmount(),
                first == null ? "" : first.getProductName(),
                first == null ? "" : first.getProductImage());
    }

    // ── 权限与工具 ──

    private Conversation requireCustomerConversation(Long conversationId, Long userId) {
        Conversation conversation = conversationMapper.selectById(conversationId);
        if (conversation == null || !Objects.equals(conversation.getCustomerUserId(), userId)) {
            throw new BizException(ResultCode.NOT_FOUND, "会话不存在");
        }
        return conversation;
    }

    private Conversation requireMerchantConversation(Long conversationId, Long merchantId) {
        Conversation conversation = conversationMapper.selectById(conversationId);
        if (conversation == null || !Objects.equals(conversation.getMerchantId(), merchantId)) {
            throw new BizException(ResultCode.NOT_FOUND, "会话不存在");
        }
        return conversation;
    }

    private void requireNotAdmin(CurrentUser user) {
        if (user == null || user.isAdmin()) {
            throw new BizException(ResultCode.FORBIDDEN, "管理员请从管理后台处理平台消息");
        }
    }

    private void requireMerchant(CurrentUser user) {
        if (user == null || !user.isMerchant()) {
            throw new BizException(ResultCode.FORBIDDEN, "没有商家权限");
        }
    }

    private void requireAdmin(CurrentUser user) {
        if (user == null || !user.isAdmin()) {
            throw new BizException(ResultCode.FORBIDDEN, "没有管理员权限");
        }
    }

    private Conversation requirePlatformConversation(Long conversationId) {
        Conversation conversation = conversationMapper.selectById(conversationId);
        if (conversation == null
                || !Objects.equals(conversation.getMerchantId(), Merchant.PLATFORM_MERCHANT_ID)) {
            throw new BizException(ResultCode.NOT_FOUND, "会话不存在");
        }
        return conversation;
    }

    /**
     * 商家侧消息接收人：普通店铺是店主；平台自营店没有 owner，由全部管理员共同处理。
     */
    private List<Long> merchantRecipients(Merchant merchant) {
        if (merchant == null) {
            return List.of();
        }
        if (merchant.getOwnerUserId() != null) {
            return List.of(merchant.getOwnerUserId());
        }
        if (Objects.equals(merchant.getId(), Merchant.PLATFORM_MERCHANT_ID)) {
            List<User> admins = userMapper.selectList(Wrappers.<User>lambdaQuery()
                    .eq(User::getRole, Roles.ADMIN)
                    .eq(User::getStatus, 1));
            List<Long> ids = new ArrayList<>(admins.size());
            for (User admin : admins) {
                ids.add(admin.getId());
            }
            return ids;
        }
        return List.of();
    }

    private Map<Long, Merchant> loadMerchants(List<Long> ids) {
        Set<Long> distinct = new HashSet<>();
        for (Long id : ids) {
            if (id != null) {
                distinct.add(id);
            }
        }
        if (distinct.isEmpty()) return Map.of();
        Map<Long, Merchant> result = new HashMap<>();
        for (Merchant merchant : merchantMapper.selectBatchIds(distinct)) {
            result.put(merchant.getId(), merchant);
        }
        return result;
    }

    private Map<Long, User> loadUsers(List<Long> ids) {
        Set<Long> distinct = new HashSet<>();
        for (Long id : ids) {
            if (id != null) {
                distinct.add(id);
            }
        }
        if (distinct.isEmpty()) return Map.of();
        Map<Long, User> result = new HashMap<>();
        for (User user : userMapper.selectBatchIds(distinct)) {
            result.put(user.getId(), user);
        }
        return result;
    }

    private String customerName(User user) {
        if (user == null) return "";
        return StringUtils.hasText(user.getNickname()) ? user.getNickname() : user.getUsername();
    }

    private String preview(String type, String content) {
        if (ChatMessage.TYPE_IMAGE.equals(type)) {
            return "[图片]";
        }
        if (ChatMessage.TYPE_PRODUCT.equals(type)) {
            return "[商品] " + content;
        }
        if (ChatMessage.TYPE_ORDER.equals(type)) {
            return "[订单] " + content;
        }
        // 普通文本：太长就截断，避免会话列表撑爆
        if (content.length() <= PREVIEW_LENGTH) {
            return content;
        }
        return content.substring(0, PREVIEW_LENGTH) + "…";
    }

    private Page<Conversation> page(int page, int size) {
        int current = Math.max(1, page);
        return new Page<>(current, normalizeSize(size));
    }

    private int normalizeSize(int size) {
        if (size <= 0) return DEFAULT_MESSAGE_SIZE;
        return Math.min(size, MAX_PAGE_SIZE);
    }

    private long value(Integer number) {
        return number == null ? 0 : number;
    }

    /** 推送只在事务提交后执行；推送失败不影响已落库的消息 */
    private void afterCommit(Runnable action) {
        Runnable safe = () -> {
            try {
                action.run();
            } catch (Exception e) {
                log.warn("聊天事件推送失败: {}", e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safe.run();
                }
            });
        } else {
            safe.run();
        }
    }
}
