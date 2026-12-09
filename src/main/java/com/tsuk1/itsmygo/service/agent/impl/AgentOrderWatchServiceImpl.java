package com.tsuk1.itsmygo.service.agent.impl;

import agent.v1.Event;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.agent.AgentGateway;
import com.tsuk1.itsmygo.common.agent.AgentToolTicketService;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.common.order.OrderStatusChangedEvent;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentWatchView;
import com.tsuk1.itsmygo.pojo.entity.agent.AgentAction;
import com.tsuk1.itsmygo.pojo.entity.agent.AgentActionStatus;
import com.tsuk1.itsmygo.pojo.entity.agent.AgentActionType;
import com.tsuk1.itsmygo.pojo.entity.agent.AgentSession;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;
import com.tsuk1.itsmygo.pojo.entity.order.OrderStatus;
import com.tsuk1.itsmygo.mapper.agent.AgentActionMapper;
import com.tsuk1.itsmygo.mapper.agent.AgentSessionMapper;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.service.agent.AgentOrderWatchService;
import com.tsuk1.itsmygo.service.agent.AgentSessionEventService;
import com.tsuk1.itsmygo.service.notification.NotificationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 订单进展关注（M32）。
 *
 * <p>关注单复用 {@code agent_actions}：类型 {@code ORDER_WATCH}、状态
 * {@code PENDING} 表示等待订单状态事件。订单状态在事务提交后由
 * {@link #onOrderStatusChanged(OrderStatusChangedEvent)} 触发投递；投递本身
 * 通过现有 gRPC 内部事件 {@code order-watch-fired} 让 agent 写一条回访消息。</p>
 *
 * <p>为什么不在 agent 里轮询：订单事实、关注生命周期、幂等都应该在 Java；
 * agent 只负责自己的话术和会话消息。投递失败会有限重试，定时扫描兜底漏发。</p>
 */
@Slf4j
@Service
public class AgentOrderWatchServiceImpl implements AgentOrderWatchService {

    private static final String WATCH_LOCK_PREFIX = "its-my-go:agent:watch:";
    private static final Duration WATCH_TTL = Duration.ofDays(7);
    private static final Duration DELIVERY_LOCK_TTL = Duration.ofSeconds(30);
    private static final int MAX_DELIVERY_ATTEMPTS = 3;
    private static final int SCAN_BATCH = 200;
    private static final Duration STALE_EXECUTING = Duration.ofMinutes(5);
    private static final String EVENT_SHIPPED = "SHIPPED";
    private static final String EVENT_REFUNDED = "REFUNDED";

    private final AgentActionMapper actionMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final AgentSessionMapper sessionMapper;
    private final AgentGateway agentGateway;
    private final AgentToolTicketService ticketService;
    private final NotificationService notificationService;
    private final StringRedisTemplate redis;
    private final AgentActionSupport support;
    private final AgentSessionEventService agentSessionEventService;

    public AgentOrderWatchServiceImpl(AgentActionMapper actionMapper,
                                  OrderMapper orderMapper,
                                  OrderItemMapper orderItemMapper,
                                  AgentSessionMapper sessionMapper,
                                  AgentGateway agentGateway,
                                  AgentToolTicketService ticketService,
                                  NotificationService notificationService,
                                  StringRedisTemplate redis,
                                  AgentActionSupport support,
                                  AgentSessionEventService agentSessionEventService) {
        this.actionMapper = actionMapper;
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.sessionMapper = sessionMapper;
        this.agentGateway = agentGateway;
        this.ticketService = ticketService;
        this.notificationService = notificationService;
        this.redis = redis;
        this.support = support;
        this.agentSessionEventService = agentSessionEventService;
    }

    /**
     * agent 显式要求关注（用户说「发货了告诉我 / 退款到账告诉我」）。
     * 只落关注，不执行订单动作；会话必须属于当前用户。
     */
    @Override
    public AgentWatchView create(long userId, String sessionId, String orderNo, String event) {
        support.requireEnabled();
        String normalizedEvent = normalizeEvent(event);
        if (!StringUtils.hasText(orderNo)) {
            throw new BizException(ResultCode.BAD_REQUEST, "请指定要关注的订单号");
        }
        if (!StringUtils.hasText(sessionId)) {
            throw new BizException(ResultCode.BAD_REQUEST, "缺少会话信息，无法建立关注");
        }
        Order order = findOwnedOrder(userId, orderNo.trim());
        validateTarget(order, normalizedEvent);
        requireOwnedSession(userId, sessionId);

        AgentAction existing = findActiveWatch(userId, order.getId(), normalizedEvent);
        if (existing != null) {
            // 重复催办 / 重复关注：刷新到最近一次会话和过期时间，不新增记录
            if (AgentActionStatus.PENDING.name().equals(existing.getStatus())) {
                refreshWatch(existing, sessionId, order, normalizedEvent);
            }
            return toView(existing, order.getOrderNo(), normalizedEvent);
        }

        AgentAction action = new AgentAction();
        action.setActionNo(support.actionNo());
        action.setUserId(userId);
        action.setSessionId(sessionId);
        action.setTargetId(order.getId());
        action.setType(AgentActionType.ORDER_WATCH.name());
        action.setStatus(AgentActionStatus.PENDING.name());
        action.setPayloadJson(support.json(watchPayload(order, normalizedEvent, 0)));
        action.setSummaryJson(support.json(watchSummary(order, normalizedEvent)));
        action.setErrorMessage("");
        action.setExpiresAt(LocalDateTime.now().plus(WATCH_TTL));
        actionMapper.insert(action);
        return toView(action, order.getOrderNo(), normalizedEvent);
    }

    /**
     * 催办成功后的自动关注：best-effort，失败不能反过来把已经发出的催办标成失败。
     *
     * @return 是否建立了关注（用于工具结果里如实告诉 agent）
     */
    @Override
    public boolean createForUrge(long userId, String sessionId, Order order, String event) {
        if (order == null || !StringUtils.hasText(sessionId)) {
            return false;
        }
        try {
            create(userId, sessionId, order.getOrderNo(), event);
            return true;
        } catch (Exception e) {
            log.warn("订单 {} 催办成功但建立关注失败（不影响催办）：{}",
                    order.getOrderNo(), e.getMessage());
            return false;
        }
    }

    /** 订单状态提交后的投递入口；由事务事件监听器异步调用。 */
    @Override
    public void onOrderStatusChanged(OrderStatusChangedEvent event) {
        if (event == null || event.userId() == null || event.orderId() == null) {
            return;
        }
        if (!EVENT_SHIPPED.equals(event.to()) && !EVENT_REFUNDED.equals(event.to())) {
            return;
        }
        List<AgentAction> watches = actionMapper.selectList(Wrappers.<AgentAction>lambdaQuery()
                .eq(AgentAction::getUserId, event.userId())
                .eq(AgentAction::getType, AgentActionType.ORDER_WATCH.name())
                .eq(AgentAction::getTargetId, event.orderId())
                .eq(AgentAction::getStatus, AgentActionStatus.PENDING.name()));
        for (AgentAction watch : watches) {
            deliver(watch);
        }
    }

    /**
     * 定时兜底：处理漏发、过期、目标不可达和进程崩溃留下的 EXECUTING。
     * 真正的投递仍走 {@link #deliver(AgentAction)}，CAS 保证事件与扫描不会重复。
     */
    @Override
    public void scan() {
        List<AgentAction> watches = actionMapper.selectList(Wrappers.<AgentAction>lambdaQuery()
                .eq(AgentAction::getType, AgentActionType.ORDER_WATCH.name())
                .in(AgentAction::getStatus,
                        AgentActionStatus.PENDING.name(),
                        AgentActionStatus.EXECUTING.name())
                .orderByAsc(AgentAction::getId)
                .last("LIMIT " + SCAN_BATCH));
        LocalDateTime now = LocalDateTime.now();
        for (AgentAction watch : watches) {
            if (AgentActionStatus.EXECUTING.name().equals(watch.getStatus())) {
                LocalDateTime updatedAt = watch.getUpdatedAt();
                if (updatedAt != null && updatedAt.isBefore(now.minus(STALE_EXECUTING))) {
                    requeueExecuting(watch, "上次投递中断，重新排队");
                }
                continue;
            }
            if (watch.getExpiresAt() != null && !watch.getExpiresAt().isAfter(now)) {
                actionMapper.casStatus(watch.getActionNo(), watch.getUserId(),
                        AgentActionStatus.PENDING.name(),
                        AgentActionStatus.EXPIRED.name());
                continue;
            }
            Order order = orderMapper.selectById(watch.getTargetId());
            if (order == null) {
                actionMapper.casStatus(watch.getActionNo(), watch.getUserId(),
                        AgentActionStatus.PENDING.name(),
                        AgentActionStatus.CANCELLED.name());
                continue;
            }
            String event = eventOf(watch);
            if (!isKnownEvent(event)) {
                actionMapper.casStatus(watch.getActionNo(), watch.getUserId(),
                        AgentActionStatus.PENDING.name(),
                        AgentActionStatus.CANCELLED.name());
                continue;
            }
            if (targetImpossible(order, event)) {
                // 先判不可达：已取消 / 已退款的订单不必再发「已发货」这类过期回访
                actionMapper.casStatus(watch.getActionNo(), watch.getUserId(),
                        AgentActionStatus.PENDING.name(),
                        AgentActionStatus.CANCELLED.name());
            } else if (targetReached(order, event)) {
                deliver(watch);
            }
        }
    }

    private void deliver(AgentAction watch) {
        String lockKey = WATCH_LOCK_PREFIX + watch.getActionNo();
        Boolean locked = redis.opsForValue()
                .setIfAbsent(lockKey, "1", DELIVERY_LOCK_TTL);
        if (!Boolean.TRUE.equals(locked)) {
            return;
        }
        try {
            // CAS 把待触发改成执行中：并发事件 / 扫描只有一个能真正投递
            if (actionMapper.casStatus(watch.getActionNo(), watch.getUserId(),
                    AgentActionStatus.PENDING.name(),
                    AgentActionStatus.EXECUTING.name()) == 0) {
                return;
            }
            Order order = orderMapper.selectById(watch.getTargetId());
            if (order == null) {
                cancelExecuting(watch);
                return;
            }
            String event = eventOf(watch);
            if (!isKnownEvent(event)) {
                cancelExecuting(watch);
                return;
            }
            if (!targetReached(order, event)) {
                // 事件类型不匹配（例如订单先退款、发货关注还在等）：放回 PENDING
                requeueExecuting(watch, "订单状态尚未到达目标");
                return;
            }
            if (!sessionExists(watch)) {
                // 会话被删了：不再往已删除会话写消息
                cancelExecuting(watch);
                return;
            }
            deliverInternalEvent(watch, order, event);
            // 回访消息已写入会话（gRPC 流结束 = agent 已落 Mongo）：
            // 通知该用户「会话有更新」，前端收到后立即刷新，不必等 10 秒轮询。
            agentSessionEventService.notifySessionUpdated(watch.getUserId(), watch.getSessionId());
            int finished = actionMapper.finishExecution(watch.getActionNo(), watch.getUserId(),
                    support.json(Map.of("delivered", true)));
            // 只有真正把关注标成成功的这一路才发通知，避免并发取消后还推消息
            if (finished > 0 && EVENT_REFUNDED.equals(event)) {
                notifyRefundFollowUp(watch, order);
            }
        } catch (Exception e) {
            log.warn("订单关注 {} 投递失败: {}", watch.getActionNo(), e.getMessage());
            handleDeliveryFailure(watch, e);
        } finally {
            redis.delete(lockKey);
        }
    }

    private void deliverInternalEvent(AgentAction watch, Order order, String event) {
        if (!agentGateway.configured()) {
            throw new IllegalStateException("客服智能体未配置");
        }
        Map<String, Object> payload = buildEventPayload(watch, order, event);
        String ticket = ticketService.issue(watch.getUserId(), watch.getSessionId());
        Iterator<Event> events = agentGateway.internalEvent(
                watch.getUserId(), watch.getSessionId(), "order-watch-fired",
                support.json(payload), ticket, Duration.ofSeconds(20));
        while (events.hasNext()) {
            Event response = events.next();
            if (response.hasError()) {
                throw new IllegalStateException(response.getError().getMessage());
            }
        }
    }

    private Map<String, Object> buildEventPayload(AgentAction watch, Order order, String event) {
        List<OrderItem> items = orderItemMapper.selectList(Wrappers.<OrderItem>lambdaQuery()
                .eq(OrderItem::getOrderId, order.getId())
                .orderByAsc(OrderItem::getId));
        OrderItem first = items.isEmpty() ? null : items.get(0);
        int itemCount = items.stream()
                .mapToInt(item -> item.getQuantity() == null ? 0 : item.getQuantity())
                .sum();
        BigDecimal refundAmount = order.getRefundedAmount();
        if (refundAmount == null || refundAmount.signum() <= 0) {
            refundAmount = order.getTotalAmount();
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("watchActionNo", watch.getActionNo());
        payload.put("orderId", order.getId());
        payload.put("orderNo", support.nullToEmpty(order.getOrderNo()));
        payload.put("event", event);
        payload.put("status", support.nullToEmpty(order.getStatus()));
        payload.put("statusLabel", statusLabel(order.getStatus()));
        payload.put("productName", first == null
                ? "" : support.nullToEmpty(first.getProductName()));
        payload.put("itemCount", itemCount);
        payload.put("trackingNo", support.nullToEmpty(order.getTrackingNo()));
        payload.put("refundAmount", support.money(refundAmount));
        payload.put("goal", EVENT_SHIPPED.equals(event) ? "发货后告诉我" : "退款到账后告诉我");
        payload.put("occurredAt", LocalDateTime.now().toString());
        return payload;
    }

    private void notifyRefundFollowUp(AgentAction watch, Order order) {
        BigDecimal refundAmount = order.getRefundedAmount();
        if (refundAmount == null || refundAmount.signum() <= 0) {
            refundAmount = order.getTotalAmount();
        }
        String content = "您之前让我留意的订单 " + support.nullToEmpty(order.getOrderNo())
                + " 退款已完成，退款金额 ¥" + support.money(refundAmount)
                + "，您可以在订单页查看。";
        try {
            notificationService.notifyUser(watch.getUserId(), "AGENT_FOLLOWUP",
                    "买小购：退款已完成", content,
                    // 顾客端的 AI 客服会话路由是 /user/messages/agent（ChatCenter 按 conversationId=agent 判定）
                    "/user/messages/agent?sessionId=" + watch.getSessionId(),
                    "agent-followup:" + watch.getActionNo());
        } catch (Exception e) {
            // 消息已经写成功，通知失败只记日志；下次扫描不会重复发通知（watch 已 SUCCEEDED）
            log.warn("订单关注 {} 回访通知失败: {}", watch.getActionNo(), e.getMessage());
        }
    }

    private void handleDeliveryFailure(AgentAction watch, Exception error) {
        JsonNode payload = support.readTree(watch.getPayloadJson());
        int attempts = payload.path("attempts").asInt(0) + 1;
        String message = support.truncate(error.getMessage(), 255);
        if (attempts >= MAX_DELIVERY_ATTEMPTS) {
            actionMapper.failExecution(watch.getActionNo(), watch.getUserId(), message);
            return;
        }
        // 放回 PENDING，由下一次扫描重试；payload 里记尝试次数
        Map<String, Object> retryPayload = new LinkedHashMap<>();
        retryPayload.put("event", payload.path("event").asText());
        retryPayload.put("attempts", attempts);
        actionMapper.casStatus(watch.getActionNo(), watch.getUserId(),
                AgentActionStatus.EXECUTING.name(),
                AgentActionStatus.PENDING.name());
        actionMapper.update(null, Wrappers.<AgentAction>lambdaUpdate()
                .eq(AgentAction::getActionNo, watch.getActionNo())
                .eq(AgentAction::getUserId, watch.getUserId())
                .set(AgentAction::getPayloadJson, support.json(retryPayload))
                .set(AgentAction::getErrorMessage, message));
    }

    private void requeueExecuting(AgentAction watch, String reason) {
        actionMapper.casStatus(watch.getActionNo(), watch.getUserId(),
                AgentActionStatus.EXECUTING.name(),
                AgentActionStatus.PENDING.name());
        actionMapper.update(null, Wrappers.<AgentAction>lambdaUpdate()
                .eq(AgentAction::getActionNo, watch.getActionNo())
                .eq(AgentAction::getUserId, watch.getUserId())
                .set(AgentAction::getErrorMessage, support.truncate(reason, 255)));
    }

    private void cancelExecuting(AgentAction watch) {
        actionMapper.casStatus(watch.getActionNo(), watch.getUserId(),
                AgentActionStatus.EXECUTING.name(),
                AgentActionStatus.CANCELLED.name());
    }

    private void refreshWatch(AgentAction watch, String sessionId, Order order, String event) {
        watch.setSessionId(sessionId);
        watch.setExpiresAt(LocalDateTime.now().plus(WATCH_TTL));
        watch.setPayloadJson(support.json(watchPayload(order, event, 0)));
        watch.setSummaryJson(support.json(watchSummary(order, event)));
        actionMapper.updateById(watch);
    }

    private Map<String, Object> watchPayload(Order order, String event, int attempts) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", order.getId());
        payload.put("orderNo", support.nullToEmpty(order.getOrderNo()));
        payload.put("event", event);
        payload.put("attempts", attempts);
        return payload;
    }

    private Map<String, Object> watchSummary(Order order, String event) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("orderNo", support.nullToEmpty(order.getOrderNo()));
        summary.put("event", event);
        summary.put("eventLabel", EVENT_SHIPPED.equals(event) ? "发货" : "退款完成");
        summary.put("note", "买小购会在订单状态变化后回访用户");
        return summary;
    }

    private AgentAction findActiveWatch(long userId, Long orderId, String event) {
        List<AgentAction> actions = actionMapper.selectList(Wrappers.<AgentAction>lambdaQuery()
                .eq(AgentAction::getUserId, userId)
                .eq(AgentAction::getType, AgentActionType.ORDER_WATCH.name())
                .eq(AgentAction::getTargetId, orderId)
                .in(AgentAction::getStatus,
                        AgentActionStatus.PENDING.name(),
                        AgentActionStatus.EXECUTING.name())
                .orderByDesc(AgentAction::getId));
        for (AgentAction action : actions) {
            if (event.equals(eventOf(action))) {
                return action;
            }
        }
        return null;
    }

    private Order findOwnedOrder(long userId, String orderNo) {
        Order order = orderMapper.selectOne(Wrappers.<Order>lambdaQuery()
                .eq(Order::getUserId, userId)
                .eq(Order::getOrderNo, orderNo)
                .last("LIMIT 1"));
        if (order == null) {
            throw new BizException(ResultCode.NOT_FOUND, "订单不存在");
        }
        return order;
    }

    private void requireOwnedSession(long userId, String sessionId) {
        AgentSession session = sessionMapper.selectOwned(sessionId, userId);
        if (session == null) {
            throw new BizException(ResultCode.NOT_FOUND, "会话不存在");
        }
    }

    private boolean sessionExists(AgentAction watch) {
        return sessionMapper.selectOwned(watch.getSessionId(), watch.getUserId()) != null;
    }

    private void validateTarget(Order order, String event) {
        OrderStatus status = support.parseStatus(order.getStatus());
        if (EVENT_SHIPPED.equals(event)) {
            if (order.getShippedAt() != null || status == OrderStatus.SHIPPED) {
                throw new BizException(ResultCode.BAD_REQUEST, "订单已经发货了，无需关注");
            }
            if (status == OrderStatus.REFUNDED || status == OrderStatus.CANCELLED
                    || status == OrderStatus.CREATE_FAILED) {
                throw new BizException(ResultCode.BAD_REQUEST,
                        "订单当前状态（" + status.label() + "）无法再关注发货");
            }
            if (status != OrderStatus.PAID) {
                throw new BizException(ResultCode.BAD_REQUEST,
                        "订单当前状态（" + status.label() + "）还不能关注发货");
            }
            return;
        }
        if (status == OrderStatus.REFUNDED) {
            throw new BizException(ResultCode.BAD_REQUEST, "订单已经退款完成，无需关注");
        }
        if (status != OrderStatus.REFUNDING && status != OrderStatus.AFTER_SALE) {
            throw new BizException(ResultCode.BAD_REQUEST,
                    "订单当前状态（" + status.label() + "）没有进行中的退款或售后");
        }
    }

    private boolean targetReached(Order order, String event) {
        if (EVENT_SHIPPED.equals(event)) {
            return order.getShippedAt() != null
                    || OrderStatus.SHIPPED.name().equals(order.getStatus())
                    || OrderStatus.COMPLETED.name().equals(order.getStatus());
        }
        return OrderStatus.REFUNDED.name().equals(order.getStatus());
    }

    private boolean targetImpossible(Order order, String event) {
        String status = order.getStatus();
        if (EVENT_SHIPPED.equals(event)) {
            return OrderStatus.CANCELLED.name().equals(status)
                    || OrderStatus.CREATE_FAILED.name().equals(status)
                    || OrderStatus.REFUNDED.name().equals(status);
        }
        return OrderStatus.CANCELLED.name().equals(status)
                || OrderStatus.CREATE_FAILED.name().equals(status);
    }

    private String eventOf(AgentAction action) {
        return support.readTree(action.getPayloadJson()).path("event").asText("");
    }

    private boolean isKnownEvent(String event) {
        return EVENT_SHIPPED.equals(event) || EVENT_REFUNDED.equals(event);
    }

    private String normalizeEvent(String event) {
        String value = event == null ? "" : event.trim().toUpperCase(Locale.ROOT);
        if ("发货".equals(event) || "SHIP".equals(value)) {
            return EVENT_SHIPPED;
        }
        if ("退款".equals(event) || "退款完成".equals(event) || "REFUND".equals(value)) {
            return EVENT_REFUNDED;
        }
        if (EVENT_SHIPPED.equals(value) || EVENT_REFUNDED.equals(value)) {
            return value;
        }
        throw new BizException(ResultCode.BAD_REQUEST,
                "不支持的目标状态，只支持 SHIPPED / REFUNDED");
    }

    private String statusLabel(String status) {
        try {
            return OrderStatus.valueOf(status).label();
        } catch (Exception e) {
            return support.nullToEmpty(status);
        }
    }

    private AgentWatchView toView(AgentAction action, String orderNo, String event) {
        return new AgentWatchView(action.getActionNo(), orderNo, event,
                action.getStatus(), action.getExpiresAt());
    }
}
