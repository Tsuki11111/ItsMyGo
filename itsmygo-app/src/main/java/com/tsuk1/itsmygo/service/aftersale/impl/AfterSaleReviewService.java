package com.tsuk1.itsmygo.service.aftersale.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.common.order.OrderStatusChangedEvent;
import com.tsuk1.itsmygo.mapper.aftersale.AfterSaleMapper;
import com.tsuk1.itsmygo.mapper.coupon.UserCouponMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.mapper.order.PaymentMapper;
import com.tsuk1.itsmygo.mapper.product.ProductMapper;
import com.tsuk1.itsmygo.mapper.product.ProductSkuMapper;
import com.tsuk1.itsmygo.pojo.dto.aftersale.AfterSaleRejectRequest;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSale;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSaleItem;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.Payment;
import com.tsuk1.itsmygo.pojo.vo.aftersale.AfterSaleView;
import com.tsuk1.itsmygo.service.notification.NotificationService;
import com.tsuk1.itsmygo.service.product.StockService;
import com.tsuk1.itsmygo.common.constants.OrderConstants;
import com.tsuk1.itsmygo.common.constants.AfterSaleConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 售后审核与退款执行：商家 / 平台同意、驳回、确认收货，以及超时自动处理。
 *
 * <p>同意与确认收货最终都走 {@link #executeRefund}：先回补库存三件套
 * （SKU 行、Redis 计数、商品销量），再累计订单已退金额；
 * 整单退完时把订单改成「已退款」、支付流水标记退款、退券并发订单事件。
 * 部分退款只把订单从「售后中」恢复到申请前状态。</p>
 *
 * <p>超时扫描每笔售后单独开事务（{@link TransactionTemplate}），一笔失败不影响其他笔。</p>
 */
@Slf4j
@Service
public class AfterSaleReviewService {

    private final AfterSaleMapper afterSaleMapper;
    private final OrderMapper orderMapper;
    private final ProductSkuMapper skuMapper;
    private final ProductMapper productMapper;
    private final PaymentMapper paymentMapper;
    private final UserCouponMapper userCouponMapper;
    private final NotificationService notificationService;
    private final StockService stockService;
    private final TransactionTemplate transactionTemplate;
    private final ApplicationEventPublisher eventPublisher;
    private final AfterSaleStateService stateService;
    private final AfterSalePricingService pricingService;
    private final AfterSaleQueryService queryService;
    private final AfterSaleReasonService reasonService;

    public AfterSaleReviewService(AfterSaleMapper afterSaleMapper,
                                  OrderMapper orderMapper,
                                  ProductSkuMapper skuMapper,
                                  ProductMapper productMapper,
                                  PaymentMapper paymentMapper,
                                  UserCouponMapper userCouponMapper,
                                  NotificationService notificationService,
                                  StockService stockService,
                                  PlatformTransactionManager transactionManager,
                                  ApplicationEventPublisher eventPublisher,
                                  AfterSaleStateService stateService,
                                  AfterSalePricingService pricingService,
                                  AfterSaleQueryService queryService,
                                  AfterSaleReasonService reasonService) {
        this.afterSaleMapper = afterSaleMapper;
        this.orderMapper = orderMapper;
        this.skuMapper = skuMapper;
        this.productMapper = productMapper;
        this.paymentMapper = paymentMapper;
        this.userCouponMapper = userCouponMapper;
        this.notificationService = notificationService;
        this.stockService = stockService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.eventPublisher = eventPublisher;
        this.stateService = stateService;
        this.pricingService = pricingService;
        this.queryService = queryService;
        this.reasonService = reasonService;
    }

    /* ==================== 商家 ==================== */

    @Transactional
    public AfterSaleView approveForMerchant(Long merchantId, Long id) {
        AfterSale afterSale = queryService.requireOwnedByMerchant(merchantId, id);
        AfterSaleView result = approve(afterSale);
        notifyBuyerAfterSaleResult(afterSale,
                AfterSaleConstants.ST_WAITING_RETURN.equals(afterSale.getStatus())
                        ? "商家已同意售后，请按页面提示寄回商品"
                        : "商家已同意售后，退款完成");
        return result;
    }

    @Transactional
    public AfterSaleView rejectForMerchant(Long merchantId, Long id, AfterSaleRejectRequest request) {
        AfterSale afterSale = queryService.requireOwnedByMerchant(merchantId, id);
        AfterSaleView result = reject(afterSale, request.reason());
        notifyBuyerAfterSaleResult(afterSale, "商家已驳回售后");
        return result;
    }

    @Transactional
    public AfterSaleView confirmReceivedForMerchant(Long merchantId, Long id) {
        AfterSale afterSale = queryService.requireOwnedByMerchant(merchantId, id);
        AfterSaleView result = confirmReceived(afterSale);
        notifyBuyerAfterSaleResult(afterSale, "商家已确认收货，退款完成");
        return result;
    }

    /* ==================== 管理端 ==================== */

    @Transactional
    public AfterSaleView approveForAdmin(Long id) {
        AfterSale afterSale = queryService.requireExists(id);
        AfterSaleView result = approve(afterSale);
        notifyAfterSaleResult(afterSale, "平台已同意售后");
        return result;
    }

    @Transactional
    public AfterSaleView rejectForAdmin(Long id, AfterSaleRejectRequest request) {
        AfterSale afterSale = queryService.requireExists(id);
        AfterSaleView result = reject(afterSale, request.reason());
        notifyAfterSaleResult(afterSale, "平台已驳回售后");
        return result;
    }

    @Transactional
    public AfterSaleView confirmReceivedForAdmin(Long id) {
        AfterSale afterSale = queryService.requireExists(id);
        AfterSaleView result = confirmReceived(afterSale);
        notifyAfterSaleResult(afterSale, "平台已确认收到退货，退款完成");
        return result;
    }

    /* ==================== 超时扫描 ==================== */

    public int autoApproveExpired(int reviewHours) {
        List<AfterSale> expired = afterSaleMapper.selectReviewExpired(50);
        int done = 0;
        for (AfterSale afterSale : expired) {
            try {
                // TransactionTemplate.execute 会把 lambda 里的逻辑放在一个独立事务里执行：
                // 每笔售后单独提交，一笔失败只回滚这一笔。
                Boolean ok = transactionTemplate.execute(status -> {
                    approve(afterSale);
                    return true;
                });
                if (Boolean.TRUE.equals(ok)) {
                    done++;
                    log.info("售后超时自动同意: afterSaleNo={}", afterSale.getAfterSaleNo());
                    notifyAfterSaleResult(afterSale, "商家超时未处理，系统自动同意");
                }
            } catch (RuntimeException e) {
                log.warn("售后超时自动同意失败: afterSaleNo={} err={}",
                        afterSale.getAfterSaleNo(), e.getMessage());
            }
        }
        return done;
    }

    public int autoConfirmReturnExpired(int returnConfirmDays) {
        List<AfterSale> expired = afterSaleMapper.selectReturnConfirmExpired(returnConfirmDays, 50);
        int done = 0;
        for (AfterSale afterSale : expired) {
            try {
                // 同上：每笔退货确认单独开一个事务
                Boolean ok = transactionTemplate.execute(status -> {
                    confirmReceived(queryService.requireExists(afterSale.getId()));
                    return true;
                });
                if (Boolean.TRUE.equals(ok)) {
                    done++;
                    log.info("退货超时自动确认收货: afterSaleNo={}", afterSale.getAfterSaleNo());
                    // 事务里确认的是重新查出来的对象，外面这份还是 RETURN_SHIPPED；重查后通知才带对状态
                    AfterSale updated = afterSaleMapper.selectById(afterSale.getId());
                    notifyAfterSaleResult(updated != null ? updated : afterSale,
                            "退货超时未确认，系统自动确认收货并退款");
                }
            } catch (RuntimeException e) {
                log.warn("退货超时自动确认失败: afterSaleNo={} err={}",
                        afterSale.getAfterSaleNo(), e.getMessage());
            }
        }
        return done;
    }

    /* ==================== 内部：审核与执行 ==================== */

    /** 售后处理结果通知商家 + 申请顾客（平台处理 / 自动超时处理时调用）；失败不影响主流程 */
    private void notifyAfterSaleResult(AfterSale afterSale, String note) {
        if (afterSale == null) {
            return;
        }
        notifyBuyerAfterSaleResult(afterSale, note);
        if (afterSale.getMerchantId() == null) {
            return;
        }
        try {
            notificationService.notifyMerchant(afterSale.getMerchantId(), "AFTER_SALE_RESULT", "售后处理结果",
                    String.format("售后单 %s：%s。", afterSale.getAfterSaleNo(), note),
                    "/merchant/after-sales?afterSaleId=" + afterSale.getId(),
                    "/admin/after-sales?afterSaleId=" + afterSale.getId(),
                    "after-sale-result:" + afterSale.getAfterSaleNo());
        } catch (RuntimeException e) {
            log.warn("售后 {} 写通知失败: {}", afterSale.getAfterSaleNo(), e.getMessage());
        }
    }

    /** 给售后申请顾客发结果通知；同一售后单不同状态各一条，幂等键带状态 */
    private void notifyBuyerAfterSaleResult(AfterSale afterSale, String note) {
        if (afterSale == null || afterSale.getUserId() == null) {
            return;
        }
        try {
            notificationService.notifyUser(afterSale.getUserId(), "AFTER_SALE_RESULT", "售后处理结果",
                    String.format("售后单 %s：%s。", afterSale.getAfterSaleNo(), note),
                    "/after-sale/" + afterSale.getId(),
                    "after-sale-result:" + afterSale.getAfterSaleNo() + ":"
                            + afterSale.getStatus() + ":buyer");
        } catch (RuntimeException e) {
            log.warn("售后 {} 通知买家失败: {}", afterSale.getAfterSaleNo(), e.getMessage());
        }
    }

    /** 同意：仅退款直接执行退款；退货退款进入「待买家退货」。 */
    private AfterSaleView approve(AfterSale afterSale) {
        if (!AfterSaleConstants.ST_PENDING_REVIEW.equals(afterSale.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "该售后单已处理，请刷新");
        }
        Order order = orderMapper.selectByIdForUpdate(afterSale.getOrderId());
        if (order == null) {
            throw new BizException(ResultCode.NOT_FOUND, "订单不存在");
        }
        List<AfterSaleItem> items = queryService.itemsOf(afterSale.getId());
        AfterSalePricingService.Plan plan = pricingService.planByStoredItems(order, items);

        if (AfterSaleConstants.TYPE_REFUND_ONLY.equals(afterSale.getType())) {
            stateService.cas(afterSale, AfterSaleConstants.ST_PENDING_REVIEW, AfterSaleConstants.ST_REFUNDED);
            afterSale.setStatus(AfterSaleConstants.ST_REFUNDED);
            afterSale.setReviewedAt(LocalDateTime.now());
            afterSale.setRefundedAt(LocalDateTime.now());
            afterSale.setRefundAmount(plan.total());
            executeRefund(afterSale, order, plan);
        } else {
            stateService.cas(afterSale, AfterSaleConstants.ST_PENDING_REVIEW, AfterSaleConstants.ST_WAITING_RETURN);
            afterSale.setStatus(AfterSaleConstants.ST_WAITING_RETURN);
            afterSale.setReviewedAt(LocalDateTime.now());
        }
        afterSaleMapper.updateById(afterSale);
        return queryService.view(afterSale, items);
    }

    /** 驳回：必须写理由；没有其他进行中售后单时订单从「售后中」恢复。 */
    private AfterSaleView reject(AfterSale afterSale, String reason) {
        stateService.cas(afterSale, AfterSaleConstants.ST_PENDING_REVIEW, AfterSaleConstants.ST_REJECTED);
        afterSale.setStatus(AfterSaleConstants.ST_REJECTED);
        afterSale.setRejectReason(reason.trim());
        afterSale.setReviewedAt(LocalDateTime.now());
        afterSaleMapper.updateById(afterSale);
        Order order = orderMapper.selectByIdForUpdate(afterSale.getOrderId());
        stateService.restoreOrderStatusAfterSale(order);
        return queryService.view(afterSale, queryService.itemsOf(afterSale.getId()));
    }

    /** 商家确认收货：退货退款马上执行退款。 */
    private AfterSaleView confirmReceived(AfterSale afterSale) {
        if (!AfterSaleConstants.ST_RETURN_SHIPPED.equals(afterSale.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "该售后单还没有退货物流信息");
        }
        Order order = orderMapper.selectByIdForUpdate(afterSale.getOrderId());
        if (order == null) {
            throw new BizException(ResultCode.NOT_FOUND, "订单不存在");
        }
        AfterSalePricingService.Plan plan = pricingService.planByStoredItems(order,
                queryService.itemsOf(afterSale.getId()));
        stateService.cas(afterSale, AfterSaleConstants.ST_RETURN_SHIPPED, AfterSaleConstants.ST_REFUNDED);
        afterSale.setStatus(AfterSaleConstants.ST_REFUNDED);
        afterSale.setReceivedAt(LocalDateTime.now());
        afterSale.setRefundedAt(LocalDateTime.now());
        afterSale.setRefundAmount(plan.total());
        executeRefund(afterSale, order, plan);
        afterSaleMapper.updateById(afterSale);
        return queryService.view(afterSale, queryService.itemsOf(afterSale.getId()));
    }

    /**
     * 执行退款：库存回补（按项）+ 订单累计已退金额 + 整单退完时改订单状态 / 支付流水 / 退券。
     * 必须在外层事务内调用；CAS 与补偿任一步失败都会整体回滚。
     */
    private void executeRefund(AfterSale afterSale, Order order, AfterSalePricingService.Plan plan) {
        for (AfterSaleItem item : plan.items()) {
            skuMapper.restoreStock(item.getSkuId(), item.getQuantity());
            stockService.release(item.getSkuId(), item.getQuantity());
            productMapper.applyRestored(item.getProductId(), item.getQuantity());
        }
        orderMapper.addRefundedAmount(order.getId(), plan.total());

        BigDecimal before = AfterSaleConstants.nz(order.getRefundedAmount());
        BigDecimal newRefunded = before.add(plan.total());
        boolean fullRefund = newRefunded.compareTo(
                AfterSaleConstants.nz(order.getTotalAmount())) >= 0;
        LocalDateTime now = LocalDateTime.now();

        if (fullRefund) {
            String fromStatus = order.getStatus();
            if (orderMapper.compareAndSetStatus(order.getId(), fromStatus, OrderConstants.REFUNDED) == 0) {
                throw new BizException(ResultCode.BAD_REQUEST, "订单状态已变化，请刷新后重试");
            }
            orderMapper.update(null, Wrappers.<Order>lambdaUpdate()
                    .eq(Order::getId, order.getId())
                    .set(Order::getRefundedAmount, newRefunded)
                    .set(Order::getRefundReason, reasonService.labelOf(afterSale.getReasonCode()))
                    .set(Order::getRefundAppliedAt, afterSale.getCreatedAt())
                    .set(Order::getRefundHandledAt, now)
                    .set(Order::getStatusBeforeRefund, null));
            paymentMapper.update(null, Wrappers.<Payment>lambdaUpdate()
                    .eq(Payment::getOrderId, order.getId())
                    .eq(Payment::getStatus, OrderConstants.STATUS_SUCCESS)
                    .set(Payment::getStatus, OrderConstants.STATUS_REFUNDED)
                    .set(Payment::getRefundedAt, now));
            // 券只在整单退完时退回；失败不阻断退款（账务小问题，卡住退款是大问题）
            try {
                userCouponMapper.restoreByOrderId(order.getId());
            } catch (RuntimeException e) {
                log.warn("售后退券失败: orderNo={} err={}", order.getOrderNo(), e.getMessage());
            }
            // M32：售后整单退款完成同样要触发订单关注回访，事务提交后投递
            eventPublisher.publishEvent(new OrderStatusChangedEvent(
                    order.getId(), order.getUserId(), fromStatus, OrderConstants.REFUNDED));
        } else {
            // 部分退款：没有其他进行中售后单时，订单从「售后中」恢复申请前状态
            stateService.restoreOrderStatusAfterSale(order);
        }
    }
}
