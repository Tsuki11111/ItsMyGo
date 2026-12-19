package com.tsuk1.itsmygo.service.order.impl;

import com.tsuk1.itsmygo.common.constants.OrderConstants;
import com.baomidou.mybatisplus.core.toolkit.Sequence;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 订单号 / 支付流水号：雪花 ID 本地生成，支付号带 PAY 前缀。
 * 多实例部署时每个实例必须配置不同的 workerId / datacenterId，避免同一毫秒生成重复 ID。
 */
@Component
public class OrderNoGenerator {

    private final Sequence sequence;

    @Autowired
    public OrderNoGenerator(@Value("${itsmygo.snowflake.worker-id:0}") long workerId,
                            @Value("${itsmygo.snowflake.datacenter-id:0}") long datacenterId) {
        this(new Sequence(workerId, datacenterId));
    }

    /** 包级可见：测试注入自定义时钟的 Sequence 验证时钟回拨。 */
    OrderNoGenerator(Sequence sequence) {
        this.sequence = sequence;
    }

    public String nextOrderNo() {
        return String.valueOf(sequence.nextId());
    }

    public String nextPaymentNo() {
        return OrderConstants.PAYMENT_PREFIX + sequence.nextId();
    }
}
