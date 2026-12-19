package com.tsuk1.itsmygo.service.impl;

import com.tsuk1.itsmygo.dto.PageResponse;
import com.tsuk1.itsmygo.dto.CreateOrderRequest;
import com.tsuk1.itsmygo.dto.ShipRequest;
import com.tsuk1.itsmygo.entity.Order;
import com.tsuk1.itsmygo.vo.CheckoutView;
import com.tsuk1.itsmygo.vo.LogisticsView;
import com.tsuk1.itsmygo.vo.OrderView;
import com.tsuk1.itsmygo.service.OrderService;
import com.tsuk1.itsmygo.service.support.OrderCancelService;
import com.tsuk1.itsmygo.service.support.OrderCreationService;
import com.tsuk1.itsmygo.service.support.OrderPaymentService;
import com.tsuk1.itsmygo.service.support.OrderQueryService;
import com.tsuk1.itsmygo.service.support.OrderRefundService;
import com.tsuk1.itsmygo.service.support.OrderShipService;
import com.tsuk1.itsmygo.service.support.OrderTokenService;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

/**
 * 订单服务门面：对外接口不变，实现按职责拆到同包的几个服务里：
 *
 * <ul>
 *   <li>{@link OrderTokenService} —— 提交令牌（防重复下单）</li>
 *   <li>{@link OrderCreationService} —— 下单：拆单、算钱、Redis 预扣、落占位单</li>
 *   <li>{@link OrderQueryService} —— 三端查询、视图组装、归属校验</li>
 *   <li>{@link OrderPaymentService} —— 支付</li>
 *   <li>{@link OrderRefundService} —— 申请 / 同意 / 驳回退款</li>
 *   <li>{@link OrderCancelService} —— 取消与超时关单</li>
 *   <li>{@link OrderShipService} —— 发货、确认收货、改地址</li>
 *   <li>{@link OrderStateService} —— 状态机与库存 / 券回滚（上面几个共用）</li>
 * </ul>
 */
@Service
public class OrderServiceImpl implements OrderService {

    private final OrderTokenService tokenService;
    private final OrderCreationService creationService;
    private final OrderQueryService queryService;
    private final OrderPaymentService paymentService;
    private final OrderRefundService refundService;
    private final OrderCancelService cancelService;
    private final OrderShipService shipService;

    public OrderServiceImpl(OrderTokenService tokenService,
                            OrderCreationService creationService,
                            OrderQueryService queryService,
                            OrderPaymentService paymentService,
                            OrderRefundService refundService,
                            OrderCancelService cancelService,
                            OrderShipService shipService) {
        this.tokenService = tokenService;
        this.creationService = creationService;
        this.queryService = queryService;
        this.paymentService = paymentService;
        this.refundService = refundService;
        this.cancelService = cancelService;
        this.shipService = shipService;
    }

    // ── 下单 ──

    @Override
    public String issueToken(Long userId) {
        return tokenService.issue(userId);
    }

    @Override
    public CheckoutView create(Long userId, CreateOrderRequest request) {
        return creationService.create(userId, request);
    }

    // ── 顾客端查询 ──

    @Override
    public PageResponse<OrderView> pageForCustomer(Long userId, int page, int size,
                                                   int previewLimit, String status, String scope) {
        return queryService.pageForCustomer(userId, page, size, previewLimit, status, scope);
    }

    @Override
    public OrderView detailForCustomer(Long userId, Long orderId) {
        return queryService.detailForCustomer(userId, orderId);
    }

    @Override
    public LogisticsView logisticsForCustomer(Long userId, Long orderId) {
        return queryService.logisticsForCustomer(userId, orderId);
    }

    @Override
    public List<OrderView> findForAgent(Long userId, String orderNo, String status, int limit) {
        return queryService.findForAgent(userId, orderNo, status, limit);
    }

    @Override
    public List<OrderView> findForAgent(Long userId, String orderNo, String status,
                                        String keyword, int limit) {
        return queryService.findForAgent(userId, orderNo, status, keyword, limit);
    }

    // ── 支付 / 取消 / 收货 / 改地址 ──

    @Override
    public OrderView pay(Long userId, Long orderId) {
        return paymentService.pay(userId, orderId);
    }

    @Override
    public OrderView cancel(Long userId, Long orderId) {
        return cancelService.cancel(userId, orderId);
    }

    @Override
    public OrderView confirmReceipt(Long userId, Long orderId) {
        return shipService.confirmReceipt(userId, orderId);
    }

    @Override
    public OrderView updateShippingAddress(Long userId, Long orderId, Long addressId) {
        return shipService.updateShippingAddress(userId, orderId, addressId);
    }

    // ── 退款 ──

    @Override
    public OrderView applyRefund(Long userId, Long orderId, String reason) {
        return refundService.applyRefund(userId, orderId, reason);
    }

    // ── 管理端 ──

    @Override
    public PageResponse<Order> pageForAdmin(int page, int size, String status, Long merchantId,
                                            String keyword, LocalDate dateFrom, LocalDate dateTo) {
        return queryService.pageForAdmin(page, size, status, merchantId, keyword, dateFrom, dateTo);
    }

    @Override
    public List<Order> listForAdminExport(String status, Long merchantId, String keyword,
                                          LocalDate dateFrom, LocalDate dateTo) {
        return queryService.listForAdminExport(status, merchantId, keyword, dateFrom, dateTo);
    }

    @Override
    public OrderView detailForAdmin(Long orderId) {
        return queryService.detailForAdmin(orderId);
    }

    @Override
    public OrderView ship(Long orderId, ShipRequest request) {
        return shipService.ship(orderId, request);
    }

    @Override
    public OrderView approveRefund(Long orderId) {
        return refundService.approveRefund(orderId);
    }

    @Override
    public OrderView rejectRefund(Long orderId) {
        return refundService.rejectRefund(orderId);
    }

    // ── 商家端 ──

    @Override
    public PageResponse<Order> pageForMerchant(Long merchantId, int page, int size, String status) {
        return queryService.pageForMerchant(merchantId, page, size, status);
    }

    @Override
    public OrderView detailForMerchant(Long merchantId, Long orderId) {
        return queryService.detailForMerchant(merchantId, orderId);
    }

    @Override
    public OrderView shipForMerchant(Long merchantId, Long orderId, ShipRequest request) {
        return shipService.shipForMerchant(merchantId, orderId, request);
    }

    @Override
    public OrderView approveRefundForMerchant(Long merchantId, Long orderId) {
        return refundService.approveRefundForMerchant(merchantId, orderId);
    }

    @Override
    public OrderView rejectRefundForMerchant(Long merchantId, Long orderId) {
        return refundService.rejectRefundForMerchant(merchantId, orderId);
    }

    // ── 超时关单 ──

    @Override
    public int cancelExpired(int minutes) {
        return cancelService.cancelExpired(minutes);
    }

    @Override
    public boolean cancelIfExpired(Long orderId, int minutes) {
        return cancelService.cancelIfExpired(orderId, minutes);
    }
}
