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

/** 催退款：REFUNDING（旧整单退款）与 AFTER_SALE（售后中）订单可催，
 *  prepare 校验通过后立即写平台通知，不再写聊天消息。 */
class AgentUrgeRefundControllerTest extends ApiTestBase {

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
        if ("REFUNDING".equals(status) || "REFUNDED".equals(status)) {
            order.setStatusBeforeRefund("PAID");
            order.setRefundReason("商品有瑕疵");
            order.setRefundAppliedAt(now);
        }
        if ("AFTER_SALE".equals(status)) {
            // D59：售后中订单由 PAID / SHIPPED / COMPLETED 切换而来，记录申请前状态
            order.setStatusBeforeRefund("SHIPPED");
            order.setShippedAt(now);
        }
        if ("REFUNDED".equals(status)) {
            order.setRefundHandledAt(now);
        }
        orderMapper.insert(order);
        return order;
    }

    private JsonNode prepare(long userId, String orderNo) throws Exception {
        String body = mockMvc.perform(post("/internal/agent/actions/urge-refund")
                        .header("X-Agent-Ticket", ticketService.issue(userId, "sess-refund"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderNo\":\"" + orderNo + "\"}"))
                .andExpect(jsonPath("$.code").value(200))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).path("data");
    }

    private void expectPrepareCode(long userId, String orderNo, int code) throws Exception {
        mockMvc.perform(post("/internal/agent/actions/urge-refund")
                        .header("X-Agent-Ticket", ticketService.issue(userId, "sess-refund"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orderNo\":\"" + orderNo + "\"}"))
                .andExpect(jsonPath("$.code").value(code));
    }

    @Test
    void prepareImmediatelySendsMerchantNotification() throws Exception {
        String username = "rg" + System.nanoTime();
        String token = customerToken(username);
        long uid = userId(username);
        String orderNo = "RG" + System.nanoTime();
        insertOrder(uid, orderNo, "REFUNDING");
        // 平台自营店的催退款通知由管理员接收
        adminToken("ra" + System.nanoTime());

        JsonNode action = prepare(uid, orderNo);
        assertThat(action.path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(action.path("result").path("note").asText()).contains("站内通知");

        mockMvc.perform(get("/api/agent/actions")
                        .header("Authorization", bearer(token))
                        .param("sessionId", "sess-refund"))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].type").value("URGE_REFUND"))
                .andExpect(jsonPath("$.data[0].status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.data[0].summary.orderNo").value(orderNo))
                .andExpect(jsonPath("$.data[0].summary.refundReason").value("商品有瑕疵"));

        List<Notification> notifications = notificationMapper.selectList(
                Wrappers.<Notification>lambdaQuery()
                        .eq(Notification::getType, "URGE_REFUND")
                        .like(Notification::getContent, orderNo));
        assertThat(notifications).isNotEmpty();
        assertThat(notifications.get(0).getTitle()).isEqualTo("买家催退款");
        assertThat(notifications.get(0).getContent()).contains("催退款");
        assertThat(notifications.get(0).getContent()).contains("商品有瑕疵");
        assertThat(notifications.get(0).getLink()).contains("/admin/orders?orderId=");
        int notificationCount = notifications.size();

        // 催退款改为平台通知后，不再以 AGENT 身份写顾客—商家会话
        assertThat(chatMessageMapper.selectList(Wrappers.<ChatMessage>lambdaQuery()
                .eq(ChatMessage::getSenderUserId, uid)
                .like(ChatMessage::getContent, orderNo))).isEmpty();
        assertThat(conversationMapper.selectOne(Wrappers.<Conversation>lambdaQuery()
                .eq(Conversation::getCustomerUserId, uid)
                .eq(Conversation::getMerchantId, 1L))).isNull();

        // 10 分钟内不允许再次催同一单，也不会重复发通知
        expectPrepareCode(uid, orderNo, 400);
        assertThat(notificationMapper.selectList(Wrappers.<Notification>lambdaQuery()
                .eq(Notification::getType, "URGE_REFUND")
                .like(Notification::getContent, orderNo))).hasSize(notificationCount);
    }

    @Test
    void afterSaleOrdersCanBeUrged() throws Exception {
        String username = "rga" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);
        String orderNo = "RNA" + System.nanoTime();
        insertOrder(uid, orderNo, "AFTER_SALE");
        adminToken("raa" + System.nanoTime());

        // D59 后售后的订单状态是 AFTER_SALE：催退款必须仍然可用，否则「售后中」反而催不了
        JsonNode action = prepare(uid, orderNo);
        assertThat(action.path("status").asText()).isEqualTo("SUCCEEDED");

        List<Notification> notifications = notificationMapper.selectList(
                Wrappers.<Notification>lambdaQuery()
                        .eq(Notification::getType, "URGE_REFUND")
                        .like(Notification::getContent, orderNo));
        assertThat(notifications).isNotEmpty();
        assertThat(notifications.get(0).getContent()).contains("售后处理中");
    }

    @Test
    void ineligibleAndForeignOrdersCannotBeUrged() throws Exception {
        String username = "ri" + System.nanoTime();
        customerToken(username);
        long uid = userId(username);

        expectPrepareCode(uid, insertOrder(uid, "RIP" + System.nanoTime(),
                "PENDING_PAYMENT").getOrderNo(), 400);
        expectPrepareCode(uid, insertOrder(uid, "RIA" + System.nanoTime(),
                "PAID").getOrderNo(), 400);
        expectPrepareCode(uid, insertOrder(uid, "RIS" + System.nanoTime(),
                "SHIPPED").getOrderNo(), 400);
        expectPrepareCode(uid, insertOrder(uid, "RIC" + System.nanoTime(),
                "COMPLETED").getOrderNo(), 400);
        expectPrepareCode(uid, insertOrder(uid, "RIR" + System.nanoTime(),
                "REFUNDED").getOrderNo(), 400);

        String otherName = "ro" + System.nanoTime();
        customerToken(otherName);
        long otherId = userId(otherName);
        String otherOrder = "RIO" + System.nanoTime();
        insertOrder(otherId, otherOrder, "REFUNDING");
        expectPrepareCode(uid, otherOrder, 404);
    }
}
