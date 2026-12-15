package com.tsuk1.itsmygo;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.agent.AgentGateway;
import com.tsuk1.itsmygo.common.agent.AgentToolTicketService;
import com.tsuk1.itsmygo.common.order.OrderStatusChangedEvent;
import com.tsuk1.itsmygo.pojo.entity.agent.AgentAction;
import com.tsuk1.itsmygo.pojo.entity.agent.AgentActionType;
import com.tsuk1.itsmygo.pojo.entity.notification.Notification;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.user.User;
import com.tsuk1.itsmygo.mapper.agent.AgentActionMapper;
import com.tsuk1.itsmygo.mapper.agent.AgentSessionMapper;
import com.tsuk1.itsmygo.mapper.notification.NotificationMapper;
import com.tsuk1.itsmygo.service.agent.AgentOrderWatchService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

/**
 * 订单关注（M32）：agent 显式建立关注、催办自动关注、状态事件投递与扫描兜底。
 *
 * <p>用 Mockito 替掉真实 gRPC 网关，只验证 Java 侧的状态机和事实拼装；
 * agent 侧怎么写回访消息在 rag_helper 的单测里验证。</p>
 */
class AgentOrderWatchTest extends ApiTestBase {

    @MockitoBean
    private AgentGateway agentGateway;

    @Autowired
    private AgentToolTicketService ticketService;

    @Autowired
    private AgentSessionMapper sessionMapper;

    @Autowired
    private AgentActionMapper actionMapper;

    @Autowired
    private NotificationMapper notificationMapper;

    @Autowired
    private AgentOrderWatchService watchService;

    private long userId(String username) {
        User user = userMapper.selectOne(Wrappers.<User>lambdaQuery()
                .eq(User::getUsername, username));
        return user.getId();
    }

    private Order insertOrder(long userId, String orderNo, String status) {
        Order order = new Order();
        order.setOrderNo(orderNo);
        order.setUserId(userId);
        order.setMerchantId(1L);
        order.setTotalAmount(new BigDecimal("199.00"));
        order.setOriginalAmount(new BigDecimal("199.00"));
        order.setDiscountAmount(BigDecimal.ZERO);
        order.setRefundedAmount(BigDecimal.ZERO);
        order.setCouponName("");
        order.setStatus(status);
        order.setReceiver("张三");
        order.setPhone("13800000000");
        order.setAddress("杭州市西湖区文三路 1 号");
        order.setTrackingNo("");
        order.setCreatedAt(LocalDateTime.now());
        orderMapper.insert(order);
        return order;
    }

    private void insertSession(long userId, String sessionId) {
        sessionMapper.insertSession(userId, sessionId);
    }

    private String watch(long userId, String sessionId, String orderNo, String event)
            throws Exception {
        return mockMvc.perform(post("/internal/agent/watches")
                        .header("X-Agent-Ticket", ticketService.issue(userId, sessionId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderNo\":\"" + orderNo + "\",\"event\":\"" + event + "\"}"))
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void createsWatchAndDeduplicatesByOrderAndEvent() throws Exception {
        String username = "ow" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);
        String sessionId = "sess-watch-" + System.nanoTime();
        insertSession(uid, sessionId);
        Order order = insertOrder(uid, "OW" + System.nanoTime(), "PAID");

        String first = watch(uid, sessionId, order.getOrderNo(), "SHIPPED");
        var firstData = objectMapper.readTree(first).path("data");
        assertThat(firstData.path("status").asText()).isEqualTo("PENDING");
        assertThat(firstData.path("event").asText()).isEqualTo("SHIPPED");
        assertThat(firstData.path("expiresAt").asText()).isNotBlank();

        String second = watch(uid, sessionId, order.getOrderNo(), "SHIPPED");
        var secondData = objectMapper.readTree(second).path("data");
        assertThat(secondData.path("actionNo").asText())
                .isEqualTo(firstData.path("actionNo").asText());
        assertThat(watches(uid)).hasSize(1);
    }

    @Test
    void rejectsOtherUsersOrderAndUnknownEvent() throws Exception {
        String aName = "owa" + System.nanoTime();
        String bName = "owb" + System.nanoTime();
        customerToken(aName);
        customerToken(bName);
        long aId = userId(aName);
        long bId = userId(bName);
        String sessionId = "sess-watch-a-" + System.nanoTime();
        insertSession(aId, sessionId);
        Order bOrder = insertOrder(bId, "OWB" + System.nanoTime(), "PAID");

        mockMvc.perform(post("/internal/agent/watches")
                        .header("X-Agent-Ticket", ticketService.issue(aId, sessionId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderNo\":\"" + bOrder.getOrderNo()
                                + "\",\"event\":\"SHIPPED\"}"))
                .andExpect(jsonPath("$.code").value(404));

        Order aOrder = insertOrder(aId, "OWA" + System.nanoTime(), "PAID");
        mockMvc.perform(post("/internal/agent/watches")
                        .header("X-Agent-Ticket", ticketService.issue(aId, sessionId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderNo\":\"" + aOrder.getOrderNo()
                                + "\",\"event\":\"UNKNOWN\"}"))
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void shippedEventDeliversInternalEventAndMarksSucceeded() throws Exception {
        agentGatewayMockConfigured();
        String username = "ows" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);
        String sessionId = "sess-ship-" + System.nanoTime();
        insertSession(uid, sessionId);
        Order order = insertOrder(uid, "OWS" + System.nanoTime(), "PAID");
        watch(uid, sessionId, order.getOrderNo(), "SHIPPED");

        order.setStatus("SHIPPED");
        order.setShippedAt(LocalDateTime.now());
        order.setTrackingNo("SF99887766");
        orderMapper.updateById(order);

        watchService.onOrderStatusChanged(new OrderStatusChangedEvent(
                order.getId(), uid, "PAID", "SHIPPED"));

        List<AgentAction> watches = watches(uid);
        assertThat(watches).hasSize(1);
        assertThat(watches.get(0).getStatus()).isEqualTo("SUCCEEDED");
        verify(agentGateway).internalEvent(eq(uid), eq(sessionId), eq("order-watch-fired"),
                contains(order.getOrderNo()), anyString(), any());
        // 发货复用 ORDER_SHIPPED 通知；关注本身不再额外发通知
        assertThat(notifications(uid, "AGENT_FOLLOWUP")).isEmpty();
    }

    @Test
    void refundedEventDeliversAndSendsFollowUpNotification() throws Exception {
        agentGatewayMockConfigured();
        String username = "owr" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);
        String sessionId = "sess-refund-" + System.nanoTime();
        insertSession(uid, sessionId);
        Order order = insertOrder(uid, "OWR" + System.nanoTime(), "REFUNDING");
        watch(uid, sessionId, order.getOrderNo(), "REFUNDED");

        order.setStatus("REFUNDED");
        order.setRefundedAmount(order.getTotalAmount());
        orderMapper.updateById(order);

        watchService.onOrderStatusChanged(new OrderStatusChangedEvent(
                order.getId(), uid, "REFUNDING", "REFUNDED"));

        assertThat(watches(uid).get(0).getStatus()).isEqualTo("SUCCEEDED");
        List<Notification> notifications = notifications(uid, "AGENT_FOLLOWUP");
        assertThat(notifications).hasSize(1);
        assertThat(notifications.get(0).getTitle()).contains("退款已完成");
        assertThat(notifications.get(0).getLink())
                .isEqualTo("/user/messages/agent?sessionId=" + sessionId);
    }

    @Test
    void watchDeliveryPushesSessionUpdatedEventToSubscriber() throws Exception {
        agentGatewayMockConfigured();
        String username = "owp" + System.nanoTime();
        String token = customerToken(username);
        long uid = userId(username);
        String sessionId = "sess-push-" + System.nanoTime();
        insertSession(uid, sessionId);
        Order order = insertOrder(uid, "OWP" + System.nanoTime(), "REFUNDING");
        watch(uid, sessionId, order.getOrderNo(), "REFUNDED");

        // 先订阅 SSE（D61）：投递成功后应收到 session-updated，前端据此免刷新拉历史
        MvcResult sse = mockMvc.perform(get("/api/agent/events")
                        .header("Authorization", bearer(token)))
                .andExpect(request().asyncStarted())
                .andReturn();

        order.setStatus("REFUNDED");
        order.setRefundedAmount(order.getTotalAmount());
        orderMapper.updateById(order);
        watchService.onOrderStatusChanged(new OrderStatusChangedEvent(
                order.getId(), uid, "REFUNDING", "REFUNDED"));

        String body = sse.getResponse().getContentAsString();
        assertThat(body).contains("session-updated");
        assertThat(body).contains(sessionId);
    }

    @Test
    void scanCancelsWatchWhenTargetBecomesImpossible() throws Exception {
        String username = "owc" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);
        String sessionId = "sess-cancel-" + System.nanoTime();
        insertSession(uid, sessionId);
        Order order = insertOrder(uid, "OWC" + System.nanoTime(), "PAID");
        watch(uid, sessionId, order.getOrderNo(), "SHIPPED");

        order.setStatus("CANCELLED");
        order.setCancelledAt(LocalDateTime.now());
        orderMapper.updateById(order);
        watchService.scan();

        assertThat(watches(uid).get(0).getStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void urgeSuccessAutoCreatesWatch() throws Exception {
        agentGatewayMockConfigured();
        String username = "owa" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);
        String sessionId = "sess-urge-watch-" + System.nanoTime();
        insertSession(uid, sessionId);
        Order order = insertOrder(uid, "OWU" + System.nanoTime(), "PAID");

        String body = mockMvc.perform(post("/internal/agent/actions/urge-shipment")
                        .header("X-Agent-Ticket", ticketService.issue(uid, sessionId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderNo\":\"" + order.getOrderNo() + "\"}"))
                .andReturn().getResponse().getContentAsString();
        var data = objectMapper.readTree(body).path("data");
        assertThat(data.path("result").path("followUp").asBoolean()).isTrue();
        assertThat(watches(uid)).hasSize(1);
        assertThat(watches(uid).get(0).getType())
                .isEqualTo(AgentActionType.ORDER_WATCH.name());
    }

    private List<AgentAction> watches(long userId) {
        return actionMapper.selectList(Wrappers.<AgentAction>lambdaQuery()
                .eq(AgentAction::getUserId, userId)
                .eq(AgentAction::getType, AgentActionType.ORDER_WATCH.name()));
    }

    private List<Notification> notifications(long userId, String type) {
        return notificationMapper.selectList(Wrappers.<Notification>lambdaQuery()
                .eq(Notification::getUserId, userId)
                .eq(Notification::getType, type));
    }

    private void agentGatewayMockConfigured() {
        when(agentGateway.configured()).thenReturn(true);
        when(agentGateway.internalEvent(anyLong(), anyString(), anyString(),
                anyString(), anyString(), any()))
                .thenReturn(Collections.emptyIterator());
    }
}
