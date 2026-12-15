package com.tsuk1.itsmygo.service.aftersale;

import com.tsuk1.itsmygo.pojo.dto.aftersale.AfterSaleApplyRequest;
import com.tsuk1.itsmygo.pojo.dto.aftersale.AfterSaleReasonRequest;
import com.tsuk1.itsmygo.pojo.vo.aftersale.AfterSaleReasonView;
import com.tsuk1.itsmygo.pojo.dto.aftersale.AfterSaleRejectRequest;
import com.tsuk1.itsmygo.pojo.dto.aftersale.AfterSaleShipRequest;
import com.tsuk1.itsmygo.pojo.vo.aftersale.AfterSaleStatsView;
import com.tsuk1.itsmygo.pojo.vo.aftersale.AfterSaleView;
import com.tsuk1.itsmygo.pojo.vo.order.OrderView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 售后单（M30）：申请 / 审核 / 退货 / 退款 / 撤销 / 超时处理。
 *
 * <p>金额口径与状态机见 docs/requirements.md §2.5：
 * 项金额 = 单价 × 退款数量，优惠按订单等比分摊，尾差归最后一次退款；
 * 券只在订单全部退完时退回。</p>
 */
public interface AfterSaleService {

    /* ---------- 顾客 ---------- */

    List<AfterSaleReasonView> reasons();

    AfterSaleView apply(Long userId, AfterSaleApplyRequest request);

    PageResponse<AfterSaleView> pageForCustomer(Long userId, int page, int size, String status, Long orderId);

    AfterSaleView detailForCustomer(Long userId, Long id);

    AfterSaleView cancel(Long userId, Long id);

    AfterSaleView shipBack(Long userId, Long id, AfterSaleShipRequest request);

    /**
     * 订单列表用：批量取各订单的**有效售后单**状态摘要（订单模块不直接访问售后表）。
     * 有效 = 进行中（待审核 / 待买家退货 / 待商家收货）或已退款；驳回 / 撤销不算。
     * 一个订单有多条有效售后单时取进行中优先、同优先级取最新。
     *
     * @return orderId → 状态摘要；没有有效售后单的订单不出现在 map 里
     */
    Map<Long, OrderView.AfterSaleBrief> effectiveStatusesByOrder(Collection<Long> orderIds);

    /**
     * agent 查售后（D60）：只查当前用户的售后单；售后单号 / 订单号 / 状态都可选，
     * 全空时返回最近的售后单。结果最多 {@code limit} 条（上限 10）。
     */
    List<AfterSaleView> findForAgent(Long userId, String afterSaleNo, String orderNo,
                                     String status, int limit);

    /* ---------- 商家 ---------- */

    PageResponse<AfterSaleView> pageForMerchant(Long merchantId, int page, int size, String status);

    AfterSaleView detailForMerchant(Long merchantId, Long id);

    AfterSaleView approveForMerchant(Long merchantId, Long id);

    AfterSaleView rejectForMerchant(Long merchantId, Long id, AfterSaleRejectRequest request);

    AfterSaleView confirmReceivedForMerchant(Long merchantId, Long id);

    AfterSaleStatsView statsForMerchant(Long merchantId);

    /* ---------- 管理端 ---------- */

    PageResponse<AfterSaleView> pageForAdmin(int page, int size, String status, String keyword);

    AfterSaleView detailForAdmin(Long id);

    AfterSaleView approveForAdmin(Long id);

    AfterSaleView rejectForAdmin(Long id, AfterSaleRejectRequest request);

    AfterSaleView confirmReceivedForAdmin(Long id);

    AfterSaleStatsView statsForAdmin();

    List<AfterSaleReasonView> adminReasons();

    AfterSaleReasonView createReason(AfterSaleReasonRequest request);

    AfterSaleReasonView updateReason(Long id, AfterSaleReasonRequest request);

    /* ---------- 超时扫描（系统） ---------- */

    int autoApproveExpired(int reviewHours);

    int autoConfirmReturnExpired(int returnConfirmDays);
}
