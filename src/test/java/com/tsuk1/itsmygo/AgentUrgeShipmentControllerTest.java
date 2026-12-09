package com.tsuk1.itsmygo;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.agent.AgentToolTicketService;
import com.tsuk1.itsmygo.pojo.entity.chat.ChatMessage;
import com.tsuk1.itsmygo.pojo.entity.chat.Conversation;
import com.tsuk1.itsmygo.pojo.entity.notification.Notification;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.user.User;
import com.tsuk1.itsmygo.mapper.chat.ChatMessageMapper;
import com.tsuk1.itsmygo.mapper.chat.ConversationMapper;
import com.tsuk1.itsmygo.mapper.notification.NotificationMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/** 催发货：prepare 校验通过后立即写商家站内通知，不再需要用户确认。 */
class AgentUrgeShipmentControllerTest extends ApiTestBase {

    @Autowired
    private AgentToolTicketService ticketService;

    @Autowired
    private OrderMapper orderMapper;

    @Autowired
    private ConversationMapper conversationMapper;

    @Autowired
    private ChatMessageMapper chatMessageMapper;

    @Autowired
    private NotificationMapper notificationMapper;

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
        order.setTotalAmount(new BigDecimal("66.00"));
        order.setOriginalAmount(new BigDecimal("66.00"));
        order.setDiscountAmount(BigDecimal.ZERO);
        order.setCouponName("");
        order.setStatus(status);
        order.setReceiver("张三");
        order.setPhone("13800000000");
        order.setAddress("浙江省杭州市西湖区文三路 1 号");
        order.setTrackingNo("");
        LocalDateTime now = LocalDateTime.now().withNano(0);
        order.setCreatedAt(now);
        order.setUpdatedAt(now);
        if (!"PENDING_PAYMENT".equals(status)) {
            order.setPaidAt(now);
        }
        if ("SHIPPED".equals(status)) {
            order.setShippedAt(now);
        }
        orderMapper.insert(order);
        return order;
    }

    private JsonNode prepare(long userId, String orderNo) throws Exception {
        String body = mockMvc.perform(post("/internal/agent/actions/urge-shipment")
                        .header("X-Agent-Ticket", ticketService.issue(userId, "sess-urge"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderNo\":\"" + orderNo + "\"}"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).path("data");
    }

    private void expectPrepareCode(long userId, String orderNo, int code) throws Exception {
        mockMvc.perform(post("/internal/agent/actions/urge-shipment")
                        .header("X-Agent-Ticket", ticketService.issue(userId, "sess-urge"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderNo\":\"" + orderNo + "\"}"))
                .andExpect(jsonPath("$.code").value(code));
    }

    @Test
    void prepareImmediatelySendsMerchantNotification() throws Exception {
        String username = "ug" + System.nanoTime();
        String token = customerToken(username);
        long uid = userId(username);
        String orderNo = "UG" + System.nanoTime();
        insertOrder(uid, orderNo, "PAID");
        // 平台自营店的催发货通知由管理员接收，先保证有一个可接收的管理员
        adminToken("ua" + System.nanoTime());

        JsonNode action = prepare(uid, orderNo);
        assertThat(action.path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(action.path("result").path("note").asText()).contains("站内通知");

        // 动作仍落库供审计与聊天卡片展示，但已经是最终状态，没有待确认卡片
        mockMvc.perform(get("/api/agent/actions")
                        .header("Authorization", bearer(token))
                        .param("sessionId", "sess-urge"))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].type").value("URGE_SHIPMENT"))
                .andExpect(jsonPath("$.data[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data[0].summary.orderNo").value(orderNo))
                .andExpect(jsonPath("$.data[0].summary.note")
                        .value(containsString("直接")));

        List<Notification> notifications = notificationMapper.selectList(
                Wrappers.<Notification>lambdaQuery()
                        .eq(Notification::getType, "URGE_SHIPMENT")
                        .like(Notification::getContent, orderNo));
        assertThat(notifications).isNotEmpty();
        assertThat(notifications.get(0).getTitle()).isEqualTo("买家催发货");
        assertThat(notifications.get(0).getContent()).contains("催发货");
        assertThat(notifications.get(0).getLink()).contains("/admin/orders?orderId=");
        int notificationCount = notifications.size();

        // 催发货只写平台通知，不写顾客—商家会话
        assertThat(chatMessageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSenderUserId, uid)
                .like(ChatMessage::getContent, orderNo))).isEmpty();
        assertThat(conversationMapper.selectOne(Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getCustomerUserId, uid)
                .eq(Conversation::getMerchantId, 1L))).isNull();

        // 10 分钟内不允许再次催同一单，也不会重复发通知
        expectPrepareCode(uid, orderNo, 400);
        assertThat(notificationMapper.selectList(Wrappers.<Notification>lambdaQuery()
                .eq(Notification::getType, "URGE_SHIPMENT")
                .like(Notification::getContent, orderNo))).hasSize(notificationCount);
    }

    @Test
    void ineligibleAndForeignOrdersCannotBeUrged() throws Exception {
        String username = "ui" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);

        String pending = "UP" + System.nanoTime();
        insertOrder(uid, pending, "PENDING_PAYMENT");
        expectPrepareCode(uid, pending, 400);

        String shipped = "US" + System.nanoTime();
        insertOrder(uid, shipped, "SHIPPED");
        expectPrepareCode(uid, shipped, 400);

        String completed = "UC" + System.nanoTime();
        insertOrder(uid, completed, "COMPLETED");
        expectPrepareCode(uid, completed, 400);

        String otherName = "uo" + System.nanoTime();
        customerToken(otherName);
        long otherId = userId(otherName);
        String otherOrder = "UO" + System.nanoTime();
        insertOrder(otherId, otherOrder, "PAID");
        expectPrepareCode(uid, otherOrder, 404);
    }
}
