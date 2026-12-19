package com.tsuk1.itsmygo.service.aftersale.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.after_sale.AfterSaleProperties;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.mapper.aftersale.AfterSaleItemMapper;
import com.tsuk1.itsmygo.mapper.aftersale.AfterSaleMapper;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.pojo.dto.aftersale.AfterSaleApplyRequest;
import com.tsuk1.itsmygo.pojo.dto.aftersale.AfterSaleShipRequest;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSale;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSaleItem;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSaleReason;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;
import com.tsuk1.itsmygo.pojo.vo.aftersale.AfterSaleView;
import com.tsuk1.itsmygo.service.notification.NotificationService;
import com.tsuk1.itsmygo.common.constants.OrderConstants;
import com.tsuk1.itsmygo.common.constants.AfterSaleConstants;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 顾客侧售后操作：申请、撤销、寄回。
 *
 * <p>申请要守住三件事：订单归属要校验、金额用 {@link AfterSalePricingService} 统一口径、
 * 同一订单项的可退数量不能被并发申请超卖（{@code occupiedQuantity} + 事务内校验）。</p>
 */
@Service
public class AfterSaleApplyService {

    private final AfterSaleMapper afterSaleMapper;
    private final AfterSaleItemMapper afterSaleItemMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final AfterSaleProperties properties;
    private final ObjectMapper objectMapper;
    private final NotificationService notificationService;
    private final AfterSaleReasonService reasonService;
    private final AfterSalePricingService pricingService;
    private final AfterSaleStateService stateService;
    private final AfterSaleQueryService queryService;

    public AfterSaleApplyService(AfterSaleMapper afterSaleMapper,
                                 AfterSaleItemMapper afterSaleItemMapper,
                                 OrderMapper orderMapper,
                                 OrderItemMapper orderItemMapper,
                                 AfterSaleProperties properties,
                                 ObjectMapper objectMapper,
                                 NotificationService notificationService,
                                 AfterSaleReasonService reasonService,
                                 AfterSalePricingService pricingService,
                                 AfterSaleStateService stateService,
                                 AfterSaleQueryService queryService) {
        this.afterSaleMapper = afterSaleMapper;
        this.afterSaleItemMapper = afterSaleItemMapper;
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.notificationService = notificationService;
        this.reasonService = reasonService;
        this.pricingService = pricingService;
        this.stateService = stateService;
        this.queryService = queryService;
    }

    @Transactional
    public AfterSaleView apply(Long userId, AfterSaleApplyRequest request) {
        String type = normalizeType(request.type());
        Order order = orderMapper.selectByIdForUpdate(request.orderId());
        if (order == null || !userId.equals(order.getUserId())) {
            throw new BizException(ResultCode.NOT_FOUND, "订单不存在");
        }
        if (!canApplyAfterSale(order.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "当前订单状态不能申请售后");
        }
        if (AfterSaleConstants.TYPE_RETURN_REFUND.equals(type) && !isShippedOrAfterSale(order.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "未发货订单只能申请仅退款");
        }

        AfterSaleReason reason = reasonService.requireEnabled(request.reasonCode());

        List<OrderItem> orderItems = orderItemMapper.selectList(Wrappers.<OrderItem>lambdaQuery()
                .eq(OrderItem::getOrderId, order.getId()));
        if (orderItems.isEmpty()) {
            throw new BizException(ResultCode.BAD_REQUEST, "订单没有可售后的商品");
        }
        AfterSalePricingService.Plan plan = pricingService.plan(order, orderItems, request.items());

        AfterSale afterSale = new AfterSale();
        afterSale.setAfterSaleNo(generateNo());
        afterSale.setOrderId(order.getId());
        afterSale.setOrderNo(order.getOrderNo());
        afterSale.setUserId(userId);
        afterSale.setMerchantId(order.getMerchantId());
        afterSale.setType(type);
        afterSale.setStatus(AfterSaleConstants.ST_PENDING_REVIEW);
        afterSale.setReasonCode(reason.getCode());
        afterSale.setReasonText(AfterSaleConstants.nullToEmpty(request.reasonText()));
        String imagesJson = writeImages(request.evidenceImages());
        if (imagesJson.length() > 1000) {
            throw new BizException(ResultCode.BAD_REQUEST, "凭证图片过多，请精简后再提交");
        }
        afterSale.setEvidenceImages(imagesJson);
        afterSale.setApplyAmount(plan.total());
        afterSale.setRefundAmount(AfterSaleConstants.ZERO);
        afterSale.setReviewDeadline(LocalDateTime.now().plusHours(properties.reviewHours()));
        // 订单状态始终单值：售后申请成功后订单进入「售后中」，不再是「待收货 + 一张售后单」
        stateService.markOrderAfterSale(order);
        afterSaleMapper.insert(afterSale);

        for (AfterSaleItem item : plan.items()) {
            item.setAfterSaleId(afterSale.getId());
            afterSaleItemMapper.insert(item);
        }
        notificationService.notifyMerchant(afterSale.getMerchantId(), "AFTER_SALE_APPLIED", "新售后申请",
                String.format("售后单 %s（订单 %s）待处理，申请金额 ¥%s。",
                        afterSale.getAfterSaleNo(), afterSale.getOrderNo(), afterSale.getApplyAmount()),
                "/merchant/after-sales?afterSaleId=" + afterSale.getId(),
                "/admin/after-sales?afterSaleId=" + afterSale.getId(),
                "after-sale-applied:" + afterSale.getAfterSaleNo());
        return queryService.view(afterSale, plan.items());
    }

    @Transactional
    public AfterSaleView cancel(Long userId, Long id) {
        AfterSale afterSale = queryService.requireExists(id);
        if (!userId.equals(afterSale.getUserId())) {
            throw new BizException(ResultCode.NOT_FOUND, "售后单不存在");
        }
        String from;
        if (AfterSaleConstants.ST_PENDING_REVIEW.equals(afterSale.getStatus())
                || AfterSaleConstants.ST_WAITING_RETURN.equals(afterSale.getStatus())) {
            from = afterSale.getStatus();
        } else {
            throw new BizException(ResultCode.BAD_REQUEST, "当前售后状态不能撤销");
        }
        stateService.cas(afterSale, from, AfterSaleConstants.ST_CANCELLED);
        afterSale.setStatus(AfterSaleConstants.ST_CANCELLED);
        afterSale.setCancelledAt(LocalDateTime.now());
        afterSaleMapper.updateById(afterSale);
        // 撤销后售后未成立：没有其他进行中售后单时，订单从「售后中」恢复
        Order order = orderMapper.selectByIdForUpdate(afterSale.getOrderId());
        stateService.restoreOrderStatusAfterSale(order);
        return queryService.view(afterSale, queryService.itemsOf(id));
    }

    @Transactional
    public AfterSaleView shipBack(Long userId, Long id, AfterSaleShipRequest request) {
        AfterSale afterSale = queryService.requireExists(id);
        if (!userId.equals(afterSale.getUserId())) {
            throw new BizException(ResultCode.NOT_FOUND, "售后单不存在");
        }
        stateService.cas(afterSale, AfterSaleConstants.ST_WAITING_RETURN, AfterSaleConstants.ST_RETURN_SHIPPED);
        afterSale.setStatus(AfterSaleConstants.ST_RETURN_SHIPPED);
        afterSale.setReturnTrackingNo(request.trackingNo().trim());
        afterSale.setReturnCarrier(AfterSaleConstants.nullToEmpty(request.carrier()));
        afterSale.setShippedBackAt(LocalDateTime.now());
        afterSaleMapper.updateById(afterSale);
        return queryService.view(afterSale, queryService.itemsOf(id));
    }

    private String normalizeType(String type) {
        if (AfterSaleConstants.TYPE_REFUND_ONLY.equals(type)
                || AfterSaleConstants.TYPE_RETURN_REFUND.equals(type)) {
            return type;
        }
        throw new BizException(ResultCode.BAD_REQUEST, "售后类型不正确");
    }

    /** 申请售后允许的订单状态；AFTER_SALE 表示同一订单继续申请其他订单项 */
    private boolean canApplyAfterSale(String status) {
        return OrderConstants.isRefundable(status) || OrderConstants.AFTER_SALE.equals(status);
    }

    /** 退货退款要求订单实际已发货或已完成；AFTER_SALE 是售后期间的订单状态，底层仍是已发货 */
    private boolean isShippedOrAfterSale(String status) {
        return OrderConstants.SHIPPED.equals(status)
                || OrderConstants.COMPLETED.equals(status)
                || OrderConstants.AFTER_SALE.equals(status);
    }

    private String writeImages(List<String> images) {
        if (images == null || images.isEmpty()) {
            return "";
        }
        try {
            return objectMapper.writeValueAsString(images);
        } catch (RuntimeException e) {
            throw new BizException(ResultCode.BAD_REQUEST, "凭证图片格式不正确");
        }
    }

    private String generateNo() {
        return "AS" + DateTimeFormatter.ofPattern("yyyyMMddHHmmss").format(LocalDateTime.now())
                + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
    }
}
