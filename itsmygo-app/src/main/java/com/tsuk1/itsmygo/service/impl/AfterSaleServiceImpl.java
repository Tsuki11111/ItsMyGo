package com.tsuk1.itsmygo.service.impl;

import com.tsuk1.itsmygo.dto.AfterSaleApplyRequest;
import com.tsuk1.itsmygo.dto.AfterSaleReasonRequest;
import com.tsuk1.itsmygo.dto.AfterSaleRejectRequest;
import com.tsuk1.itsmygo.dto.AfterSaleShipRequest;
import com.tsuk1.itsmygo.dto.PageResponse;
import com.tsuk1.itsmygo.vo.AfterSaleReasonView;
import com.tsuk1.itsmygo.vo.AfterSaleStatsView;
import com.tsuk1.itsmygo.vo.AfterSaleView;
import com.tsuk1.itsmygo.vo.OrderView;
import com.tsuk1.itsmygo.service.AfterSaleService;
import com.tsuk1.itsmygo.service.support.AfterSaleApplyService;
import com.tsuk1.itsmygo.service.support.AfterSaleQueryService;
import com.tsuk1.itsmygo.service.support.AfterSaleReasonService;
import com.tsuk1.itsmygo.service.support.AfterSaleReviewService;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 售后服务门面：对外接口不变，实现按职责拆到同包的几个服务里：
 *
 * <ul>
 *   <li>{@link AfterSaleApplyService} —— 顾客申请 / 撤销 / 寄回</li>
 *   <li>{@link AfterSaleQueryService} —— 三端查询、视图组装、归属校验</li>
 *   <li>{@link AfterSaleReviewService} —— 商家 / 平台审核、执行退款、超时自动处理</li>
 *   <li>{@link AfterSaleReasonService} —— 售后原因字典</li>
 *   <li>{@link AfterSalePricingService} —— 金额计算（申请与执行共用）</li>
 *   <li>{@link AfterSaleStateService} —— 售后单 CAS 与订单「售后中」状态联动</li>
 * </ul>
 */
@Service
public class AfterSaleServiceImpl implements AfterSaleService {

    private final AfterSaleApplyService applyService;
    private final AfterSaleQueryService queryService;
    private final AfterSaleReviewService reviewService;
    private final AfterSaleReasonService reasonService;

    public AfterSaleServiceImpl(AfterSaleApplyService applyService,
                                AfterSaleQueryService queryService,
                                AfterSaleReviewService reviewService,
                                AfterSaleReasonService reasonService) {
        this.applyService = applyService;
        this.queryService = queryService;
        this.reviewService = reviewService;
        this.reasonService = reasonService;
    }

    /* ---------- 顾客 ---------- */

    @Override
    public List<AfterSaleReasonView> reasons() {
        return reasonService.listActive();
    }

    @Override
    public AfterSaleView apply(Long userId, AfterSaleApplyRequest request) {
        return applyService.apply(userId, request);
    }

    @Override
    public PageResponse<AfterSaleView> pageForCustomer(Long userId, int page, int size,
                                                       String status, Long orderId) {
        return queryService.pageForCustomer(userId, page, size, status, orderId);
    }

    @Override
    public AfterSaleView detailForCustomer(Long userId, Long id) {
        return queryService.detailForCustomer(userId, id);
    }

    @Override
    public AfterSaleView cancel(Long userId, Long id) {
        return applyService.cancel(userId, id);
    }

    @Override
    public AfterSaleView shipBack(Long userId, Long id, AfterSaleShipRequest request) {
        return applyService.shipBack(userId, id, request);
    }

    @Override
    public Map<Long, OrderView.AfterSaleBrief> effectiveStatusesByOrder(Collection<Long> orderIds) {
        return queryService.effectiveStatusesByOrder(orderIds);
    }

    @Override
    public List<AfterSaleView> findForAgent(Long userId, String afterSaleNo, String orderNo,
                                            String status, int limit) {
        return queryService.findForAgent(userId, afterSaleNo, orderNo, status, limit);
    }

    /* ---------- 商家 ---------- */

    @Override
    public PageResponse<AfterSaleView> pageForMerchant(Long merchantId, int page, int size, String status) {
        return queryService.pageForMerchant(merchantId, page, size, status);
    }

    @Override
    public AfterSaleView detailForMerchant(Long merchantId, Long id) {
        return queryService.detailForMerchant(merchantId, id);
    }

    @Override
    public AfterSaleView approveForMerchant(Long merchantId, Long id) {
        return reviewService.approveForMerchant(merchantId, id);
    }

    @Override
    public AfterSaleView rejectForMerchant(Long merchantId, Long id, AfterSaleRejectRequest request) {
        return reviewService.rejectForMerchant(merchantId, id, request);
    }

    @Override
    public AfterSaleView confirmReceivedForMerchant(Long merchantId, Long id) {
        return reviewService.confirmReceivedForMerchant(merchantId, id);
    }

    @Override
    public AfterSaleStatsView statsForMerchant(Long merchantId) {
        return queryService.statsForMerchant(merchantId);
    }

    /* ---------- 管理端 ---------- */

    @Override
    public PageResponse<AfterSaleView> pageForAdmin(int page, int size, String status, String keyword) {
        return queryService.pageForAdmin(page, size, status, keyword);
    }

    @Override
    public AfterSaleView detailForAdmin(Long id) {
        return queryService.detailForAdmin(id);
    }

    @Override
    public AfterSaleView approveForAdmin(Long id) {
        return reviewService.approveForAdmin(id);
    }

    @Override
    public AfterSaleView rejectForAdmin(Long id, AfterSaleRejectRequest request) {
        return reviewService.rejectForAdmin(id, request);
    }

    @Override
    public AfterSaleView confirmReceivedForAdmin(Long id) {
        return reviewService.confirmReceivedForAdmin(id);
    }

    @Override
    public AfterSaleStatsView statsForAdmin() {
        return queryService.statsForAdmin();
    }

    @Override
    public List<AfterSaleReasonView> adminReasons() {
        return reasonService.listAll();
    }

    @Override
    public AfterSaleReasonView createReason(AfterSaleReasonRequest request) {
        return reasonService.create(request);
    }

    @Override
    public AfterSaleReasonView updateReason(Long id, AfterSaleReasonRequest request) {
        return reasonService.update(id, request);
    }

    /* ---------- 超时扫描（系统） ---------- */

    @Override
    public int autoApproveExpired(int reviewHours) {
        return reviewService.autoApproveExpired(reviewHours);
    }

    @Override
    public int autoConfirmReturnExpired(int returnConfirmDays) {
        return reviewService.autoConfirmReturnExpired(returnConfirmDays);
    }
}
