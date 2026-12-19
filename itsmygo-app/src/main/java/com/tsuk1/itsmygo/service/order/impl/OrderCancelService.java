package com.tsuk1.itsmygo.service.order.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderStatus;
import com.tsuk1.itsmygo.pojo.vo.order.OrderView;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 取消订单：用户主动取消、超时批量取消、MQ 单条超时取消。 */
@Slf4j
@Service
public class OrderCancelService {

    /** 超时未支付自动取消的默认时长（分钟） */
    private static final int DEFAULT_CANCEL_EXPIRED_MINUTES = 30;

    private final OrderMapper orderMapper;
    private final OrderStateService stateService;
    private final OrderQueryService queryService;

    public OrderCancelService(OrderMapper orderMapper,
                              OrderStateService stateService,
                              OrderQueryService queryService) {
        this.orderMapper = orderMapper;
        this.stateService = stateService;
        this.queryService = queryService;
    }

    @Transactional
    public OrderView cancel(Long userId, Long orderId) {
        Order order = queryService.requireOwned(userId, orderId);
        if (OrderStatus.CREATING.name().equals(order.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "订单创建中，请稍候再操作");
        }
        // 已支付订单不能走取消：否则会回滚库存/券但不退钱，形成“已付款又已取消”的坏数据
        if (order.getPaidAt() != null) {
            throw new BizException(ResultCode.BAD_REQUEST, "已支付订单请申请退款/售后");
        }
        OrderStatus current = OrderStatus.valueOf(order.getStatus());
        if (!current.cancellable()) {
            throw new BizException(ResultCode.BAD_REQUEST,
                    "订单当前是「" + current.label() + "」，不能取消");
        }
        stateService.transition(order, OrderStatus.CANCELLED, order::setCancelledAt);
        stateService.restoreStock(order);
        stateService.restoreCoupon(order);
        return queryService.view(order);
    }

    /**
     * 取消超时未支付的订单并回滚库存。
     * 先做成管理端手动触发；将来要自动化，挂个定时任务调这个方法即可
     * （注意多实例下要加分布式锁，否则会重复执行 —— 虽然幂等，但白跑）。
     */
    @Transactional
    public int cancelExpired(int minutes) {
        int window = minutes > 0 ? minutes : DEFAULT_CANCEL_EXPIRED_MINUTES;

        // ⚠️ 时间基准必须用数据库的 NOW()，不能拿 JVM 的 LocalDateTime.now() 去比。
        // 本机 MySQL 容器跑在 UTC、应用跑在 UTC+8，两者差 8 小时 ——
        // 用应用时间去比的话，刚下单的订单会被当成「已经超时 8 小时」立刻取消掉。
        // （这个 bug 是测试 freshOrderIsNotCancelledByExpiryJob 抓出来的。）
        List<Order> expired = orderMapper.selectList(Wrappers.<Order>lambdaQuery()
                .eq(Order::getStatus, OrderStatus.PENDING_PAYMENT.name())
                .apply("created_at < DATE_SUB(NOW(), INTERVAL {0} MINUTE)", window));

        int cancelled = 0;
        for (Order order : expired) {
            if (cancelPendingOrder(order)) {
                cancelled++;
            }
        }
        if (cancelled > 0) {
            log.info("已取消 {} 笔超时未支付订单（阈值 {} 分钟）", cancelled, window);
        }
        return cancelled;
    }

    @Transactional
    public boolean cancelIfExpired(Long orderId, int minutes) {
        int window = minutes > 0 ? minutes : DEFAULT_CANCEL_EXPIRED_MINUTES;
        Order order = orderMapper.selectOne(Wrappers.<Order>lambdaQuery()
                .eq(Order::getId, orderId)
                .eq(Order::getStatus, OrderStatus.PENDING_PAYMENT.name())
                // MQ 的 TTL 到期时刻可能正好等于阈值，用 <= 避免差几毫秒导致漏关
                .apply("created_at <= DATE_SUB(NOW(), INTERVAL {0} MINUTE)", window));
        if (order == null) {
            return false;
        }
        try {
            stateService.transition(order, OrderStatus.CANCELLED, order::setCancelledAt);
        } catch (BizException e) {
            // 查询后被支付 / 被取消：CAS 失败，直接 ack 这条消息
            log.warn("取消超时订单失败: orderNo={} err={}", order.getOrderNo(), e.getMessage());
            return false;
        }
        // 库存 / 券回滚失败要让异常冒出去，事务回滚并让 MQ 重投；
        // 不能吞掉后 ack 一条「状态已取消但库存没退」的消息
        stateService.restoreStock(order);
        stateService.restoreCoupon(order);
        return true;
    }

    /** 单笔取消：条件更新状态 + 回滚库存 / 券；并发下被支付或被别的线程取消时返回 false。 */
    private boolean cancelPendingOrder(Order order) {
        try {
            stateService.transition(order, OrderStatus.CANCELLED, order::setCancelledAt);
            stateService.restoreStock(order);
            stateService.restoreCoupon(order);
            return true;
        } catch (RuntimeException e) {
            // 典型情况：刚好在这一刻被人支付了
            log.warn("取消超时订单失败: orderNo={} err={}", order.getOrderNo(), e.getMessage());
            return false;
        }
    }
}
