package com.tsuk1.itsmygo.service.order.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.common.order.OrderStatusChangedEvent;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;
import com.tsuk1.itsmygo.pojo.entity.order.OrderStatus;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.mapper.product.ProductMapper;
import com.tsuk1.itsmygo.mapper.product.ProductSkuMapper;
import com.tsuk1.itsmygo.mapper.coupon.UserCouponMapper;
import com.tsuk1.itsmygo.service.product.StockService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Consumer;

/**
 * 订单状态流转 + 取消 / 退款时的库存、优惠券回滚。
 *
 * <p>所有改订单状态的地方都经过这里，保证校验、条件更新、事件发布只写一份。</p>
 */
@Slf4j
@Component
public class OrderStateService {

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final ProductSkuMapper skuMapper;
    private final ProductMapper productMapper;
    private final UserCouponMapper userCouponMapper;
    private final StockService stockService;
    private final ApplicationEventPublisher eventPublisher;

    public OrderStateService(OrderMapper orderMapper,
                             OrderItemMapper orderItemMapper,
                             ProductSkuMapper skuMapper,
                             ProductMapper productMapper,
                             UserCouponMapper userCouponMapper,
                             StockService stockService,
                             ApplicationEventPublisher eventPublisher) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.skuMapper = skuMapper;
        this.productMapper = productMapper;
        this.userCouponMapper = userCouponMapper;
        this.stockService = stockService;
        this.eventPublisher = eventPublisher;
    }

    /**
     * 状态流转的唯一入口：先查状态机允许不允许，再改状态和时间戳。
     * 非法流转在这里被挡住（例如「已取消」的订单不能被发货）。
     *
     * <p>⚠️ 关键在用的是**条件更新**而不是 updateById：
     * 如果「读出来判断」和「写回去」分两步，两个并发的支付请求会双双读到
     * PENDING_PAYMENT、双双通过检查，结果一个订单产生两条支付流水。
     * 改成 {@code WHERE status = 期望值} 之后，第二个请求影响行数为 0，直接被拒。
     * 这和库存扣减是同一个套路：**把判断和修改合成一条 SQL**。</p>
     */
    public void transition(Order order, OrderStatus target, Consumer<LocalDateTime> stampSetter) {
        OrderStatus current = OrderStatus.valueOf(order.getStatus());
        if (!current.canTransitionTo(target)) {
            throw new BizException(ResultCode.BAD_REQUEST,
                    "订单当前是「" + current.label() + "」，不能变成「" + target.label() + "」");
        }

        if (orderMapper.compareAndSetStatus(order.getId(), current.name(), target.name()) == 0) {
            throw new BizException(ResultCode.BAD_REQUEST, "订单状态已变化，请刷新后重试");
        }

        // 状态已经被上面那条 SQL 改掉了，这里只是把时间戳补上
        order.setStatus(target.name());
        stampSetter.accept(LocalDateTime.now());
        orderMapper.updateById(order);

        // 订单关注在事务提交后投递（监听器用 AFTER_COMMIT），
        // 避免订单状态还没落库就告诉用户「已发货 / 已退款」。
        eventPublisher.publishEvent(new OrderStatusChangedEvent(
                order.getId(), order.getUserId(), current.name(), target.name()));
    }

    /** 取消时把库存和销量都退回去 —— SKU 行、Redis 计数器、商品汇总三处都要动 */
    public void restoreStock(Order order) {
        List<OrderItem> items = orderItemMapper.selectList(
                Wrappers.<OrderItem>lambdaQuery().eq(OrderItem::getOrderId, order.getId()));
        for (OrderItem item : items) {
            skuMapper.restoreStock(item.getSkuId(), item.getQuantity());
            stockService.release(item.getSkuId(), item.getQuantity());
            productMapper.applyRestored(item.getProductId(), item.getQuantity());
        }
    }

    /**
     * 取消 / 退款时退券：未过期恢复 UNUSED，过期置 EXPIRED。
     * 条件更新本身幂等；**退券失败只记日志，不阻断订单状态回滚** ——
     * 券没退成是账务小问题，订单卡在退款中是大问题。
     */
    public void restoreCoupon(Order order) {
        try {
            userCouponMapper.restoreByOrderId(order.getId());
        } catch (RuntimeException e) {
            log.warn("退还优惠券失败: orderNo={} err={}", order.getOrderNo(), e.getMessage());
        }
    }
}
