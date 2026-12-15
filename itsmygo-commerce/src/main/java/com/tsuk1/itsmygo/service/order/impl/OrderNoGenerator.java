package com.tsuk1.itsmygo.service.order.impl;

import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ThreadLocalRandom;

/** 订单号 / 支付流水号：时间到秒 + 6 位随机数，支付号带 PAY 前缀。 */
@Component
public class OrderNoGenerator {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    public String nextOrderNo() {
        return generate("");
    }

    public String nextPaymentNo() {
        return generate("PAY");
    }

    private String generate(String prefix) {
        return prefix + TIME_FORMAT.format(LocalDateTime.now())
                + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
    }
}
