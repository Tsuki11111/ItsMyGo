package com.tsuk1.itsmygo.service.aftersale.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.mapper.aftersale.AfterSaleItemMapper;
import com.tsuk1.itsmygo.mapper.aftersale.AfterSaleMapper;
import com.tsuk1.itsmygo.mapper.merchant.MerchantMapper;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSale;
import com.tsuk1.itsmygo.pojo.entity.aftersale.AfterSaleItem;
import com.tsuk1.itsmygo.pojo.entity.merchant.Merchant;
import com.tsuk1.itsmygo.pojo.vo.aftersale.AfterSaleStatsView;
import com.tsuk1.itsmygo.pojo.vo.aftersale.AfterSaleView;
import com.tsuk1.itsmygo.pojo.vo.order.OrderView;
import com.tsuk1.itsmygo.common.constants.AfterSaleConstants;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 售后查询：顾客 / 商家 / 管理端三套列表与详情、金额统计、视图组装。
 *
 * <p>列表统一「一次分页查询 + 逐行补明细与店铺名」；售后单量小，没有做订单那边
 * 的批量预取。{@link #view}、{@link #itemsOf}、{@link #requireExists} 等
 * 同时供申请 / 审核服务复用，保证三端看到的数据形状一致。</p>
 */
@Service
public class AfterSaleQueryService {

    private final AfterSaleMapper afterSaleMapper;
    private final AfterSaleItemMapper afterSaleItemMapper;
    private final MerchantMapper merchantMapper;
    private final AfterSaleReasonService reasonService;
    private final ObjectMapper objectMapper;

    public AfterSaleQueryService(AfterSaleMapper afterSaleMapper,
                                 AfterSaleItemMapper afterSaleItemMapper,
                                 MerchantMapper merchantMapper,
                                 AfterSaleReasonService reasonService,
                                 ObjectMapper objectMapper) {
        this.afterSaleMapper = afterSaleMapper;
        this.afterSaleItemMapper = afterSaleItemMapper;
        this.merchantMapper = merchantMapper;
        this.reasonService = reasonService;
        this.objectMapper = objectMapper;
    }

    /* ==================== 顾客 ==================== */

    public PageResponse<AfterSaleView> pageForCustomer(Long userId, int page, int size,
                                                       String status, Long orderId) {
        return page(Wrappers.<AfterSale>lambdaQuery()
                        .eq(AfterSale::getUserId, userId)
                        .eq(orderId != null, AfterSale::getOrderId, orderId)
                        .eq(status != null && !status.isBlank(), AfterSale::getStatus, status),
                page, size);
    }

    public AfterSaleView detailForCustomer(Long userId, Long id) {
        AfterSale afterSale = requireExists(id);
        if (!userId.equals(afterSale.getUserId())) {
            throw new BizException(ResultCode.NOT_FOUND, "售后单不存在");
        }
        return view(afterSale, itemsOf(id));
    }

    public Map<Long, OrderView.AfterSaleBrief> effectiveStatusesByOrder(Collection<Long> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return Map.of();
        }
        // 整页一次查回所有有效售后单，避免每个订单查一次（N+1）
        List<AfterSale> rows = afterSaleMapper.selectList(Wrappers.<AfterSale>lambdaQuery()
                .in(AfterSale::getOrderId, orderIds)
                .in(AfterSale::getStatus, AfterSaleConstants.EFFECTIVE_STATUSES)
                // id 倒序：同优先级下先遇到的就是最新的一条
                .orderByDesc(AfterSale::getId));
        Map<Long, AfterSale> picked = new HashMap<>();
        for (AfterSale row : rows) {
            AfterSale current = picked.get(row.getOrderId());
            // 进行中优先于已退款；同优先级保留先遇到（最新）的那条
            if (current == null || statusRank(row.getStatus()) > statusRank(current.getStatus())) {
                picked.put(row.getOrderId(), row);
            }
        }
        Map<Long, OrderView.AfterSaleBrief> result = new HashMap<>();
        for (Map.Entry<Long, AfterSale> entry : picked.entrySet()) {
            String status = entry.getValue().getStatus();
            result.put(entry.getKey(),
                    new OrderView.AfterSaleBrief(status, AfterSaleConstants.STATUS_LABELS.get(status)));
        }
        return result;
    }

    /** 进行中的售后状态优先展示；已退款次之 */
    private static int statusRank(String status) {
        return AfterSaleConstants.ST_REFUNDED.equals(status) ? 1 : 2;
    }

    public List<AfterSaleView> findForAgent(Long userId, String afterSaleNo, String orderNo,
                                            String status, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 10);
        String no = afterSaleNo == null || afterSaleNo.isBlank() ? null : afterSaleNo.trim();
        String orderNoValue = orderNo == null || orderNo.isBlank() ? null : orderNo.trim();
        String state = status == null || status.isBlank() ? null : status.trim();
        Page<AfterSale> page = afterSaleMapper.selectPage(new Page<>(1, safeLimit),
                Wrappers.<AfterSale>lambdaQuery()
                        .eq(AfterSale::getUserId, userId)
                        .eq(no != null, AfterSale::getAfterSaleNo, no)
                        .eq(orderNoValue != null, AfterSale::getOrderNo, orderNoValue)
                        .eq(state != null, AfterSale::getStatus, state)
                        .orderByDesc(AfterSale::getId));
        // 最多 10 条，每条补明细与店铺名；agent 只读，不返回 PII
        return page.getRecords().stream()
                .map(afterSale -> view(afterSale, null))
                .toList();
    }

    /* ==================== 商家 ==================== */

    public PageResponse<AfterSaleView> pageForMerchant(Long merchantId, int page, int size, String status) {
        return page(Wrappers.<AfterSale>lambdaQuery()
                        .eq(AfterSale::getMerchantId, merchantId)
                        .eq(status != null && !status.isBlank(), AfterSale::getStatus, status),
                page, size);
    }

    public AfterSaleView detailForMerchant(Long merchantId, Long id) {
        return view(requireOwnedByMerchant(merchantId, id), itemsOf(id));
    }

    public AfterSaleStatsView statsForMerchant(Long merchantId) {
        return stats(afterSaleMapper.countByMerchant(merchantId));
    }

    /* ==================== 管理端 ==================== */

    public PageResponse<AfterSaleView> pageForAdmin(int page, int size, String status, String keyword) {
        LambdaQueryWrapper<AfterSale> wrapper = Wrappers.<AfterSale>lambdaQuery()
                .eq(status != null && !status.isBlank(), AfterSale::getStatus, status);
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(AfterSale::getAfterSaleNo, kw).or().like(AfterSale::getOrderNo, kw));
        }
        return page(wrapper, page, size);
    }

    public AfterSaleView detailForAdmin(Long id) {
        return view(requireExists(id), itemsOf(id));
    }

    public AfterSaleStatsView statsForAdmin() {
        return stats(afterSaleMapper.countAll());
    }

    /* ==================== 供申请 / 审核服务复用 ==================== */

    public AfterSaleView view(AfterSale afterSale, List<AfterSaleItem> items) {
        List<AfterSaleItem> detailItems = items != null ? items : itemsOf(afterSale.getId());
        Merchant merchant = merchantMapper.selectById(afterSale.getMerchantId());
        String merchantName = merchant == null ? "" : AfterSaleConstants.nullToEmpty(merchant.getName());
        String reasonLabel = reasonService.labelOf(afterSale.getReasonCode());
        String status = afterSale.getStatus();
        return new AfterSaleView(
                afterSale.getId(),
                afterSale.getAfterSaleNo(),
                afterSale.getOrderId(),
                afterSale.getOrderNo(),
                afterSale.getUserId(),
                afterSale.getMerchantId(),
                merchantName,
                afterSale.getType(),
                AfterSaleConstants.TYPE_LABELS.getOrDefault(afterSale.getType(), afterSale.getType()),
                status,
                AfterSaleConstants.STATUS_LABELS.getOrDefault(status, status),
                afterSale.getReasonCode(),
                reasonLabel,
                afterSale.getReasonText(),
                readImages(afterSale.getEvidenceImages()),
                afterSale.getApplyAmount(),
                afterSale.getRefundAmount(),
                afterSale.getRejectReason(),
                afterSale.getReturnTrackingNo(),
                afterSale.getReturnCarrier(),
                afterSale.getReviewDeadline(),
                afterSale.getReviewedAt(),
                afterSale.getShippedBackAt(),
                afterSale.getReceivedAt(),
                afterSale.getRefundedAt(),
                afterSale.getCancelledAt(),
                afterSale.getCreatedAt(),
                detailItems,
                timeline(afterSale),
                AfterSaleConstants.ST_PENDING_REVIEW.equals(status),
                AfterSaleConstants.ST_PENDING_REVIEW.equals(status),
                AfterSaleConstants.ST_RETURN_SHIPPED.equals(status),
                AfterSaleConstants.ST_PENDING_REVIEW.equals(status)
                        || AfterSaleConstants.ST_WAITING_RETURN.equals(status),
                AfterSaleConstants.ST_WAITING_RETURN.equals(status));
    }

    public List<AfterSaleItem> itemsOf(Long afterSaleId) {
        return afterSaleItemMapper.selectList(Wrappers.<AfterSaleItem>lambdaQuery()
                .eq(AfterSaleItem::getAfterSaleId, afterSaleId)
                .orderByAsc(AfterSaleItem::getId));
    }

    public AfterSale requireExists(Long id) {
        AfterSale afterSale = afterSaleMapper.selectById(id);
        if (afterSale == null) {
            throw new BizException(ResultCode.NOT_FOUND, "售后单不存在");
        }
        return afterSale;
    }

    public AfterSale requireOwnedByMerchant(Long merchantId, Long id) {
        AfterSale afterSale = requireExists(id);
        if (!merchantId.equals(afterSale.getMerchantId())) {
            throw new BizException(ResultCode.NOT_FOUND, "售后单不存在");
        }
        return afterSale;
    }

    /* ==================== 内部 ==================== */

    private PageResponse<AfterSaleView> page(LambdaQueryWrapper<AfterSale> wrapper, int page, int size) {
        Page<AfterSale> result = afterSaleMapper.selectPage(
                new Page<>(normalizePage(page), normalizeSize(size)),
                wrapper.orderByDesc(AfterSale::getId));
        List<AfterSaleView> records = new ArrayList<>();
        for (AfterSale afterSale : result.getRecords()) {
            records.add(view(afterSale, null));
        }
        return new PageResponse<>(records, result.getTotal(), result.getCurrent(), result.getSize());
    }

    private List<AfterSaleView.TimelineItem> timeline(AfterSale afterSale) {
        List<AfterSaleView.TimelineItem> lines = new ArrayList<>();
        lines.add(new AfterSaleView.TimelineItem(afterSale.getCreatedAt(), "提交售后申请",
                AfterSaleConstants.TYPE_LABELS.getOrDefault(afterSale.getType(), afterSale.getType())
                        + " · " + reasonService.labelOf(afterSale.getReasonCode())));
        if (afterSale.getReviewedAt() != null) {
            if (AfterSaleConstants.ST_REJECTED.equals(afterSale.getStatus())) {
                lines.add(new AfterSaleView.TimelineItem(afterSale.getReviewedAt(), "商家驳回",
                        AfterSaleConstants.nullToEmpty(afterSale.getRejectReason())));
            } else {
                lines.add(new AfterSaleView.TimelineItem(afterSale.getReviewedAt(), "商家同意售后",
                        AfterSaleConstants.TYPE_RETURN_REFUND.equals(afterSale.getType())
                                ? "等待买家寄回商品" : "退款已发起"));
            }
        }
        if (afterSale.getShippedBackAt() != null) {
            lines.add(new AfterSaleView.TimelineItem(afterSale.getShippedBackAt(), "买家已寄回",
                    (AfterSaleConstants.nullToEmpty(afterSale.getReturnCarrier()) + " "
                            + AfterSaleConstants.nullToEmpty(afterSale.getReturnTrackingNo())).trim()));
        }
        if (afterSale.getReceivedAt() != null) {
            lines.add(new AfterSaleView.TimelineItem(afterSale.getReceivedAt(), "商家确认收货", ""));
        }
        if (afterSale.getRefundedAt() != null) {
            lines.add(new AfterSaleView.TimelineItem(afterSale.getRefundedAt(), "退款完成",
                    "¥" + AfterSaleConstants.nz(afterSale.getRefundAmount()).toPlainString()));
        }
        if (afterSale.getCancelledAt() != null) {
            lines.add(new AfterSaleView.TimelineItem(afterSale.getCancelledAt(), "买家撤销申请", ""));
        }
        return lines;
    }

    private AfterSaleStatsView stats(List<Map<String, Object>> rows) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String status : AfterSaleConstants.ALL_STATUSES) {
            counts.put(status, 0L);
        }
        long total = 0;
        for (Map<String, Object> row : rows) {
            String status = String.valueOf(row.get("status"));
            long cnt = ((Number) row.get("cnt")).longValue();
            counts.put(status, cnt);
            total += cnt;
        }
        return new AfterSaleStatsView(counts, total);
    }

    private List<String> readImages(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            // Jackson 反序列化泛型 List<String> 时需要保留泛型信息，
            // 这里用匿名子类 new TypeReference<List<String>>() {} 把类型交给 Jackson。
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static int normalizePage(int page) {
        return Math.max(page, 1);
    }

    private static int normalizeSize(int size) {
        return Math.min(Math.max(size, 1), 100);
    }
}
