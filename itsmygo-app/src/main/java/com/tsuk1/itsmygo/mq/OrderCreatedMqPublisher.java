package com.tsuk1.itsmygo.mq;

import com.tsuk1.itsmygo.common.util.TransactionCallbacks;
import com.tsuk1.itsmygo.common.event.OrderCreatedEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/** 事务提交后再发「订单已创建」事件；发送失败不阻断下单，由扫描兜底重投。 */
@Slf4j
@Component
public class OrderCreatedMqPublisher {

    private final OrderCreatedSender sender;

    public OrderCreatedMqPublisher(OrderCreatedSender sender) {
        this.sender = sender;
    }

    public void publishAfterCommit(List<Long> orderIds, List<Long> cartItemIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return;
        }
        OrderCreatedEvent event = new OrderCreatedEvent(List.copyOf(orderIds),
                cartItemIds == null ? List.of() : List.copyOf(cartItemIds));
        TransactionCallbacks.afterCommit(() -> sender.send(event));
    }
}
