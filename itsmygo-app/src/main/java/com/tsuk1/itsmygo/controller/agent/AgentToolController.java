package com.tsuk1.itsmygo.controller.agent;

import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.agent.AgentToolTicketService;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.category.CategoryNode;
import com.tsuk1.itsmygo.pojo.vo.order.OrderView;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentActionView;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentAddressEditRequest;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentAddressView;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentAfterSaleQueryRequest;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentAfterSaleView;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentOrderDraftRequest;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentOrderQueryRequest;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentOrderView;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentProductSearchRequest;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentProductView;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentRefundDraftRequest;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentUrgeRefundExecuteRequest;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentUrgeRefundRequest;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentUrgeShipmentExecuteRequest;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentUrgeShipmentRequest;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentWatchRequest;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentWatchView;
import com.tsuk1.itsmygo.pojo.vo.report.ConsumptionReportView;
import com.tsuk1.itsmygo.service.aftersale.AfterSaleService;
import com.tsuk1.itsmygo.service.agent.AgentActionService;
import com.tsuk1.itsmygo.service.agent.AgentCatalogService;
import com.tsuk1.itsmygo.service.agent.AgentOrderWatchService;
import com.tsuk1.itsmygo.service.report.ConsumptionReportService;
import com.tsuk1.itsmygo.service.order.OrderService;
import com.tsuk1.itsmygo.service.order.ShipmentService;
import com.tsuk1.itsmygo.common.constants.AgentConstants;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * agent 服务回调的内部工具接口。**只走内网**，浏览器不调用。
 *
 * <p>鉴权只认 {@code X-Agent-Ticket}：票据由 Java 在每次 Converse 时签发，
 * 经 gRPC metadata 下发给 agent。请求体里没有 userId —— 模型无法指定用户。
 */
@RestController
@RequestMapping("/internal/agent")
public class AgentToolController {

    private final AgentToolTicketService ticketService;
    private final OrderService orderService;
    private final AgentCatalogService catalogService;
    private final AgentActionService actionService;
    private final ShipmentService shipmentService;
    private final ConsumptionReportService reportService;
    private final AgentOrderWatchService watchService;
    private final AfterSaleService afterSaleService;

    public AgentToolController(AgentToolTicketService ticketService,
                               OrderService orderService,
                               AgentCatalogService catalogService,
                               AgentActionService actionService,
                               ShipmentService shipmentService,
                               ConsumptionReportService reportService,
                               AgentOrderWatchService watchService,
                               AfterSaleService afterSaleService) {
        this.ticketService = ticketService;
        this.orderService = orderService;
        this.catalogService = catalogService;
        this.actionService = actionService;
        this.shipmentService = shipmentService;
        this.reportService = reportService;
        this.watchService = watchService;
        this.afterSaleService = afterSaleService;
    }

    @PostMapping("/orders/query")
    public Result<List<AgentOrderView>> query(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @RequestBody(required = false) AgentOrderQueryRequest request) {
        AgentToolTicketService.Identity identity = requireIdentity(ticket);
        String orderNo = request == null ? null : request.orderNo();
        String status = request == null ? null : request.status();
        String keyword = request == null ? null : request.keyword();
        int limit = request == null || request.limit() == null ? AgentConstants.DEFAULT_LIMIT : request.limit();
        List<OrderView> orders = orderService.findForAgent(
                identity.userId(), orderNo, status, keyword, limit);
        return Result.ok(orders.stream()
                .map(order -> {
                    // 老订单没有运单：按历史发货时间懒生成
                    if (order.order().getShippedAt() != null) {
                        shipmentService.createForOrder(order.order());
                    }
                    return AgentOrderView.from(order,
                            shipmentService.viewForOrder(order.order()));
                })
                .toList());
    }

    /** 顾客给售后单号（AS 开头）或问售后进度 / 退款到账时查售后单（D60）。 */
    @PostMapping("/after-sales/query")
    public Result<List<AgentAfterSaleView>> queryAfterSales(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @RequestBody(required = false) AgentAfterSaleQueryRequest request) {
        AgentToolTicketService.Identity identity = requireIdentity(ticket);
        String afterSaleNo = request == null ? null : request.afterSaleNo();
        String orderNo = request == null ? null : request.orderNo();
        String status = request == null ? null : request.status();
        int limit = request == null || request.limit() == null ? AgentConstants.DEFAULT_LIMIT : request.limit();
        return Result.ok(afterSaleService.findForAgent(
                        identity.userId(), afterSaleNo, orderNo, status, limit)
                .stream()
                .map(AgentAfterSaleView::from)
                .toList());
    }

    @PostMapping("/catalog/products")
    public Result<List<AgentProductView>> searchProducts(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @RequestBody(required = false) AgentProductSearchRequest request) {
        requireIdentity(ticket);
        return Result.ok(catalogService.searchProducts(request));
    }

    @GetMapping("/catalog/all")
    public Result<List<AgentProductView>> allProducts(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @RequestParam(defaultValue = "100") int limit) {
        requireIdentity(ticket);
        return Result.ok(catalogService.listAll(limit));
    }

    @GetMapping("/catalog/categories")
    public Result<List<CategoryNode>> categories(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket) {
        requireIdentity(ticket);
        return Result.ok(catalogService.categories());
    }

    @GetMapping("/catalog/addresses")
    public Result<List<AgentAddressView>> addresses(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket) {
        AgentToolTicketService.Identity identity = requireIdentity(ticket);
        return Result.ok(catalogService.addresses(identity.userId()));
    }

    /** 消费报告（只读）：用户身份只取票据，模型无法指定查谁。 */
    @GetMapping("/reports/consumption")
    public Result<ConsumptionReportView> consumptionReport(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @RequestParam(defaultValue = "month") String period,
            @RequestParam(required = false) String date) {
        AgentToolTicketService.Identity identity = requireIdentity(ticket);
        return Result.ok(reportService.report(identity.userId(), period, date));
    }

    /** 用户明确说「发货了 / 退款到账告诉我」时，agent 建立订单关注（M32） */
    @PostMapping("/watches")
    public Result<AgentWatchView> watch(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @RequestBody(required = false) AgentWatchRequest request) {
        AgentToolTicketService.Identity identity = requireIdentity(ticket);
        if (request == null) {
            throw new BizException(ResultCode.BAD_REQUEST, "缺少关注参数");
        }
        return Result.ok(watchService.create(identity.userId(), identity.sessionId(),
                request.orderNo(), request.event()));
    }

    /** address_edit 表单提交后，agent 调这里更新当前用户的收货地址（即时生效，无待确认） */
    @PostMapping("/actions/address")
    public Result<AgentActionView> updateAddress(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @Valid @RequestBody AgentAddressEditRequest request) {
        AgentToolTicketService.Identity identity = requireIdentity(ticket);
        return Result.ok(catalogService.updateAddress(identity.userId(), request));
    }

    @PostMapping("/actions/order")
    public Result<AgentActionView> prepareOrder(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @RequestBody(required = false) AgentOrderDraftRequest request) {
        AgentToolTicketService.Identity identity = requireIdentity(ticket);
        return Result.ok(actionService.prepareOrder(
                identity.userId(), identity.sessionId(), request));
    }

    @PostMapping("/actions/refund")
    public Result<AgentActionView> prepareRefund(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @Valid @RequestBody(required = false) AgentRefundDraftRequest request) {
        AgentToolTicketService.Identity identity = requireIdentity(ticket);
        return Result.ok(actionService.prepareRefund(
                identity.userId(), identity.sessionId(), request));
    }

    @PostMapping("/actions/urge-shipment")
    public Result<AgentActionView> prepareUrgeShipment(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @RequestBody(required = false) AgentUrgeShipmentRequest request) {
        AgentToolTicketService.Identity identity = requireIdentity(ticket);
        return Result.ok(actionService.prepareUrgeShipment(
                identity.userId(), identity.sessionId(), request));
    }

    /** 旧确认链路（V49 前的待确认草稿）：agent 在用户确认后调用，Java 重新校验并发送通知 */
    @PostMapping("/actions/urge-shipment/send")
    public Result<AgentActionView> executeUrgeShipment(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @RequestBody(required = false) AgentUrgeShipmentExecuteRequest request) {
        AgentToolTicketService.Identity identity = requireIdentity(ticket);
        if (request == null || request.actionNo() == null || request.actionNo().isBlank()) {
            throw new BizException(ResultCode.BAD_REQUEST, "缺少动作号");
        }
        return Result.ok(actionService.executeUrgeShipment(
                identity.userId(), identity.sessionId(), request.actionNo().trim()));
    }

    @PostMapping("/actions/urge-refund")
    public Result<AgentActionView> prepareUrgeRefund(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @RequestBody(required = false) AgentUrgeRefundRequest request) {
        AgentToolTicketService.Identity identity = requireIdentity(ticket);
        return Result.ok(actionService.prepareUrgeRefund(
                identity.userId(), identity.sessionId(), request));
    }

    /** 旧确认链路（V49 前的待确认草稿）：agent 在用户确认后调用，Java 重新校验并发送通知 */
    @PostMapping("/actions/urge-refund/send")
    public Result<AgentActionView> executeUrgeRefund(
            @RequestHeader(value = "X-Agent-Ticket", required = false) String ticket,
            @RequestBody(required = false) AgentUrgeRefundExecuteRequest request) {
        AgentToolTicketService.Identity identity = requireIdentity(ticket);
        if (request == null || request.actionNo() == null || request.actionNo().isBlank()) {
            throw new BizException(ResultCode.BAD_REQUEST, "缺少动作号");
        }
        return Result.ok(actionService.executeUrgeRefund(
                identity.userId(), identity.sessionId(), request.actionNo().trim()));
    }

    private AgentToolTicketService.Identity requireIdentity(String ticket) {
        AgentToolTicketService.Identity identity = ticketService.resolve(ticket);
        if (identity == null) {
            throw new BizException(ResultCode.UNAUTHORIZED, "工具票据无效或已过期");
        }
        return identity;
    }
}
