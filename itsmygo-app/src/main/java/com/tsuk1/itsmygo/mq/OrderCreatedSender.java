package com.tsuk1.itsmygo.mq;

import com.tsuk1.itsmygo.common.constants.CommonConstants;
import com.tsuk1.itsmygo.common.constants.OrderConstants;
import com.tsuk1.itsmygo.common.event.OrderCreatedEvent;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

/**
 * 发送「订单已创建」事件到 RabbitMQ。
 *
 * <p>发送失败只记日志，不阻断下单；`CREATING` 超时扫描会重投兜底
 * （见 {@link com.tsuk1.itsmygo.task.OrderCreationScanJob}）。</p>
 */
@Slf4j
@Component
public class OrderCreatedSender {

    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;

    public OrderCreatedSender(RabbitTemplate rabbitTemplate, ObjectMapper objectMapper) {
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
    }

    public void send(OrderCreatedEvent event) {
        try {
            String traceId = MDC.get(CommonConstants.TRACE_ID);
            String payload = objectMapper.writeValueAsString(event);
            rabbitTemplate.convertAndSend(
                    OrderConstants.ORDER_CREATED_EXCHANGE,
                    OrderConstants.ORDER_CREATED_ROUTING_KEY,
                    payload,
                    message -> {
                        message.getMessageProperties().setMessageId("order-created-" + event.orderIds());
                        if (StringUtils.hasText(traceId)) {
                            message.getMessageProperties().setHeader(
                                    CommonConstants.TRACE_HEADER, traceId);
                        }
                        return message;
                    });
            log.debug("已发送订单创建事件: orderIds={}", event.orderIds());
        } catch (RuntimeException e) {
            log.warn("发送订单创建事件失败，等待 CREATING 超时扫描重投: orderIds={} err={}",
                    event.orderIds(), e.getMessage());
        }
    }
}
