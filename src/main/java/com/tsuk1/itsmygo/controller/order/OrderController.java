package com.tsuk1.itsmygo.controller.order;

import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.ratelimit.RateLimit;
import com.tsuk1.itsmygo.pojo.vo.order.CheckoutView;
import com.tsuk1.itsmygo.pojo.dto.order.CreateOrderRequest;
import com.tsuk1.itsmygo.pojo.vo.order.LogisticsView;
import com.tsuk1.itsmygo.pojo.dto.order.OrderAddressUpdateRequest;
import com.tsuk1.itsmygo.pojo.vo.order.OrderView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.dto.order.RefundRequest;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.common.identity.CurrentUser;
import com.tsuk1.itsmygo.service.order.OrderService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 顾客端订单：下单、支付、取消、确认收货 —— 全部只操作自己的订单 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /**
     * 领一次性提交令牌 —— 前端进结算页时调，下单时带上。
     * 用户连点两次「下单」只有第一次会成功，第二次因令牌已消费被拒。
     */
    @GetMapping("/token")
    public Result<String> token(@AuthenticationPrincipal CurrentUser user) {
        return Result.ok(orderService.issueToken(user.id()));
    }

    /** 按用户限流：防脚本刷单（配合提交令牌，双重保险） */
    @RateLimit(scene = "order", limit = 10, windowSeconds = 60, byUser = true)
    @PostMapping
    public Result<CheckoutView> create(@AuthenticationPrincipal CurrentUser user,
                                       @Valid @RequestBody CreateOrderRequest request) {
        return Result.ok(orderService.create(user.id(), request));
    }

    /**
     * 我的订单列表 —— 带明细。
     *
     * @param previewLimit 每个订单最多返回几条明细，默认 3（列表卡片只显示前几件 + 「共 N 件」）；
     *                     传 0 表示全给
     * @param status       逗号分隔的订单状态名（如 `PAID,SHIPPED`）；不传表示全部
     * @param scope        列表范围：`after-sale` 表示「退款/售后」
     *                     （订单状态 REFUNDING/REFUNDED 或存在有效售后单），此时忽略 status
     */
    @GetMapping
    public Result<PageResponse<OrderView>> page(@AuthenticationPrincipal CurrentUser user,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam(defaultValue = "10") int size,
                                                @RequestParam(defaultValue = "3") int previewLimit,
                                                @RequestParam(required = false) String status,
                                                @RequestParam(required = false) String scope) {
        return Result.ok(orderService.pageForCustomer(
                user.id(), page, size, previewLimit, status, scope));
    }

    @GetMapping("/{id}")
    public Result<OrderView> detail(@AuthenticationPrincipal CurrentUser user, @PathVariable Long id) {
        return Result.ok(orderService.detailForCustomer(user.id(), id));
    }

    /** 虚拟物流：未发货时 data 为 null */
    @GetMapping("/{id}/logistics")
    public Result<LogisticsView> logistics(@AuthenticationPrincipal CurrentUser user,
                                           @PathVariable Long id) {
        return Result.ok(orderService.logisticsForCustomer(user.id(), id));
    }

    /** 模拟支付：真实项目这里会调支付网关并等异步回调 */
    @PostMapping("/{id}/pay")
    public Result<OrderView> pay(@AuthenticationPrincipal CurrentUser user, @PathVariable Long id) {
        return Result.ok(orderService.pay(user.id(), id));
    }

    @PostMapping("/{id}/cancel")
    public Result<OrderView> cancel(@AuthenticationPrincipal CurrentUser user, @PathVariable Long id) {
        return Result.ok(orderService.cancel(user.id(), id));
    }

    /** 发货前改收货地址（仅待发货 PAID）；改后聊天里同步给商家，不阻塞发货 */
    @PostMapping("/{id}/address")
    public Result<OrderView> updateAddress(@AuthenticationPrincipal CurrentUser user,
                                           @PathVariable Long id,
                                           @Valid @RequestBody OrderAddressUpdateRequest request) {
        return Result.ok(orderService.updateShippingAddress(user.id(), id, request.addressId()));
    }

    @PostMapping("/{id}/confirm")
    public Result<OrderView> confirm(@AuthenticationPrincipal CurrentUser user, @PathVariable Long id) {
        return Result.ok(orderService.confirmReceipt(user.id(), id));
    }

    /** 申请退款：进入「退款中」，等管理员审核 */
    @PostMapping("/{id}/refund")
    public Result<OrderView> applyRefund(@AuthenticationPrincipal CurrentUser user,
                                         @PathVariable Long id,
                                         @RequestBody(required = false) RefundRequest request) {
        String reason = request == null ? "" : request.reason();
        return Result.ok(orderService.applyRefund(user.id(), id, reason));
    }
}
