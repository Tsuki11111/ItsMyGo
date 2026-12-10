package com.tsuk1.itsmygo.service.order.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.entity.merchant.Merchant;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;
import com.tsuk1.itsmygo.pojo.entity.order.OrderStatus;
import com.tsuk1.itsmygo.pojo.entity.product.Product;
import com.tsuk1.itsmygo.pojo.entity.product.ProductSku;
import com.tsuk1.itsmygo.pojo.vo.order.LogisticsView;
import com.tsuk1.itsmygo.pojo.vo.order.OrderView;
import com.tsuk1.itsmygo.mapper.merchant.MerchantMapper;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.mapper.product.ProductMapper;
import com.tsuk1.itsmygo.mapper.product.ProductSkuMapper;
import com.tsuk1.itsmygo.mapper.review.ReviewMapper;
import com.tsuk1.itsmygo.service.aftersale.AfterSaleService;
import com.tsuk1.itsmygo.service.order.ShipmentService;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 订单查询：顾客 / 商家 / 管理端三套列表与详情、物流视图、agent 查询。
 *
 * <p>列表统一「两条查询 + 内存组装」，不是 N+1、也不是 JOIN：
 * ① 先分页查订单；② 用 IN 把这一页的明细一次捞回来；③ 按 orderId 分组拼视图。</p>
 *
 * <p>**为什么不用 JOIN**：{@code LEFT JOIN order_items ... LIMIT 10} 里的 LIMIT
 * 限制的是 JOIN 之后的行数而不是订单数 —— 10 个订单若有 30 件商品，
 * 只能拿到前 3 个订单，分页直接错。要修就得套子查询或聚合，SQL 会难读到没人愿意维护。</p>
 */
@Service
public class OrderQueryService {

    private static final int MAX_PAGE_SIZE = 100;
    /** 管理端 CSV 导出的最大行数，避免一次拉爆内存 */
    private static final int MAX_EXPORT_ROWS = 5000;
    /** 顾客端订单列表的「退款/售后」范围：订单状态 REFUNDING/REFUNDED 或存在有效售后单 */
    private static final String SCOPE_AFTER_SALE = "after-sale";

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final ProductMapper productMapper;
    private final ProductSkuMapper skuMapper;
    private final MerchantMapper merchantMapper;
    private final ReviewMapper reviewMapper;
    private final ShipmentService shipmentService;
    private final AfterSaleService afterSaleService;

    public OrderQueryService(OrderMapper orderMapper,
                             OrderItemMapper orderItemMapper,
                             ProductMapper productMapper,
                             ProductSkuMapper skuMapper,
                             MerchantMapper merchantMapper,
                             ReviewMapper reviewMapper,
                             ShipmentService shipmentService,
                             AfterSaleService afterSaleService) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.productMapper = productMapper;
        this.skuMapper = skuMapper;
        this.merchantMapper = merchantMapper;
        this.reviewMapper = reviewMapper;
        this.shipmentService = shipmentService;
        this.afterSaleService = afterSaleService;
    }

    public PageResponse<OrderView> pageForCustomer(Long userId, int page, int size,
                                                   int previewLimit, String status, String scope) {
        boolean afterSaleScope = SCOPE_AFTER_SALE.equals(scope);
        // 「退款/售后」范围由 scope 定义，不再按订单状态精确过滤
        List<String> statuses = afterSaleScope ? List.of() : parseStatuses(status);
        LambdaQueryWrapper<Order> query = Wrappers.<Order>lambdaQuery()
                .eq(Order::getUserId, userId)
                // 空集合不能直接传给 in —— 会拼出非法的 IN ()
                .in(!statuses.isEmpty(), Order::getStatus, statuses)
                .orderByDesc(Order::getId);
        if (afterSaleScope) {
            // 「退款/售后」= 售后中 / 旧整单退款状态，或存在有效售后单（兼容上线前未切换状态的存量数据）。
            // 订单状态本身仍是单值，售后状态只作为列表附加信息展示。
            query.and(w -> w.in(Order::getStatus,
                            OrderStatus.AFTER_SALE.name(),
                            OrderStatus.REFUNDING.name(), OrderStatus.REFUNDED.name())
                    .or()
                    .exists("SELECT 1 FROM after_sales a WHERE a.order_id = orders.id"
                            + " AND a.status IN ('PENDING_REVIEW','WAITING_RETURN','RETURN_SHIPPED','REFUNDED')"));
        }
        Page<Order> orderPage = orderMapper.selectPage(
                new Page<>(normalizePage(page), normalizeSize(size)), query);

        List<Order> orders = orderPage.getRecords();
        if (orders.isEmpty()) {
            return new PageResponse<>(List.of(), orderPage.getTotal(),
                    orderPage.getCurrent(), orderPage.getSize());
        }
        fillMerchantNames(orders);

        List<Long> orderIds = new ArrayList<>(orders.size());
        for (Order order : orders) {
            orderIds.add(order.getId());
        }
        // 这一页的售后单状态一次查回来（订单模块经 AfterSaleService 契约，不直接碰售后表）
        Map<Long, OrderView.AfterSaleBrief> afterSales =
                afterSaleService.effectiveStatusesByOrder(orderIds);
        // 这一页的所有明细一次查回来，再按 orderId 分组，避免每个订单查一次（N+1）
        List<OrderItem> allItems = orderItemMapper.selectList(
                Wrappers.<OrderItem>lambdaQuery().in(OrderItem::getOrderId, orderIds));
        Map<Long, List<OrderItem>> itemsByOrder = new HashMap<>();
        for (OrderItem item : allItems) {
            List<OrderItem> list = itemsByOrder.get(item.getOrderId());
            if (list == null) {
                list = new ArrayList<>();
                itemsByOrder.put(item.getOrderId(), list);
            }
            list.add(item);
        }

        // 已评价标记：只对已完成订单回填，整页一次查询（不能按订单 N+1）
        List<OrderItem> completedItems = new ArrayList<>();
        for (Order order : orders) {
            if (OrderStatus.COMPLETED.name().equals(order.getStatus())) {
                completedItems.addAll(itemsByOrder.getOrDefault(order.getId(), List.of()));
            }
        }
        fillReviewed(completedItems);
        List<OrderItem> itemsToFill = new ArrayList<>();
        for (List<OrderItem> items : itemsByOrder.values()) {
            itemsToFill.addAll(items);
        }
        fillMissingProductImages(itemsToFill);

        List<OrderView> views = new ArrayList<>(orders.size());
        for (Order order : orders) {
            List<OrderItem> all = itemsByOrder.getOrDefault(order.getId(), List.of());
            List<OrderItem> shown = (previewLimit > 0 && all.size() > previewLimit)
                    ? all.subList(0, previewLimit)
                    : all;
            views.add(new OrderView(order,
                    OrderStatus.valueOf(order.getStatus()).label(), shown, all.size(),
                    afterSales.get(order.getId())));
        }

        return new PageResponse<>(views, orderPage.getTotal(),
                orderPage.getCurrent(), orderPage.getSize());
    }

    public OrderView detailForCustomer(Long userId, Long orderId) {
        return view(requireOwned(userId, orderId));
    }

    public LogisticsView logisticsForCustomer(Long userId, Long orderId) {
        Order order = requireOwned(userId, orderId);
        // 老订单（V22 之前发货的）没有运单：按历史发货时间懒生成一张
        if (order.getShippedAt() != null) {
            shipmentService.createForOrder(order);
        }
        return shipmentService.viewForOrder(order);
    }

    public List<OrderView> findForAgent(Long userId, String orderNo, String status, int limit) {
        return findForAgent(userId, orderNo, status, null, limit);
    }

    public List<OrderView> findForAgent(Long userId, String orderNo, String status,
                                        String keyword, int limit) {
        int safeLimit = Math.min(Math.max(limit, 1), 10);
        if (StringUtils.hasText(orderNo)) {
            // 订单号 + userId 一起查：别人的订单一律当不存在，不泄露存在性
            Order order = orderMapper.selectOne(Wrappers.<Order>lambdaQuery()
                    .eq(Order::getOrderNo, orderNo.trim())
                    .eq(Order::getUserId, userId));
            return order == null ? List.of() : List.of(view(order));
        }
        if (StringUtils.hasText(keyword)) {
            // 按商品名找自己的订单：EXISTS 子查询走 order_items.order_id 索引，
            // keyword 作为参数绑定（LIKE 的 % 在参数里拼），不拼 SQL。
            List<String> statuses = parseStatuses(status);
            Page<Order> page = orderMapper.selectPage(new Page<>(1, safeLimit),
                    Wrappers.<Order>lambdaQuery()
                            .eq(Order::getUserId, userId)
                            .in(!statuses.isEmpty(), Order::getStatus, statuses)
                            .exists("SELECT 1 FROM order_items oi WHERE oi.order_id = orders.id"
                                            + " AND oi.product_name LIKE {0}",
                                    "%" + keyword.trim() + "%")
                            .orderByDesc(Order::getId));
            List<OrderView> views = new ArrayList<>(page.getRecords().size());
            for (Order order : page.getRecords()) {
                views.add(view(order));
            }
            return views;
        }
        return pageForCustomer(userId, 1, safeLimit, 0, status, null).records();
    }

    public PageResponse<Order> pageForAdmin(int page, int size, String status, Long merchantId,
                                            String keyword, LocalDate dateFrom, LocalDate dateTo) {
        Page<Order> result = orderMapper.selectPage(
                new Page<>(normalizePage(page), normalizeSize(size)),
                adminOrderQuery(status, merchantId, keyword, dateFrom, dateTo));
        fillMerchantNames(result.getRecords());
        fillStatusLabels(result.getRecords());
        return PageResponse.of(result);
    }

    public List<Order> listForAdminExport(String status, Long merchantId, String keyword,
                                          LocalDate dateFrom, LocalDate dateTo) {
        List<Order> orders = orderMapper.selectList(
                adminOrderQuery(status, merchantId, keyword, dateFrom, dateTo)
                        .last("LIMIT " + MAX_EXPORT_ROWS));
        fillMerchantNames(orders);
        return orders;
    }

    public OrderView detailForAdmin(Long orderId) {
        return view(requireExists(orderId));
    }

    public PageResponse<Order> pageForMerchant(Long merchantId, int page, int size, String status) {
        Page<Order> pageRequest = new Page<>(normalizePage(page), normalizeSize(size));
        Page<Order> result = orderMapper.selectPage(pageRequest, Wrappers.<Order>lambdaQuery()
                .eq(Order::getMerchantId, merchantId)
                .eq(StringUtils.hasText(status), Order::getStatus, status)
                .orderByDesc(Order::getId));
        fillMerchantNames(result.getRecords());
        fillStatusLabels(result.getRecords());
        return PageResponse.of(result);
    }

    public OrderView detailForMerchant(Long merchantId, Long orderId) {
        return view(requireOwnedByMerchant(merchantId, orderId));
    }

    /** 单笔订单的完整视图（含明细、店铺名、评价/图片补全） */
    public OrderView view(Order order) {
        fillMerchantNames(List.of(order));
        List<OrderItem> items = orderItemMapper.selectList(
                Wrappers.<OrderItem>lambdaQuery().eq(OrderItem::getOrderId, order.getId()));
        if (OrderStatus.COMPLETED.name().equals(order.getStatus())) {
            fillReviewed(items);
        }
        fillMissingProductImages(items);
        return OrderView.full(order, OrderStatus.valueOf(order.getStatus()).label(), items);
    }

    /** 管理端用：订单不存在就报错，不做归属校验 */
    public Order requireExists(Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException(ResultCode.NOT_FOUND, "订单不存在");
        }
        return order;
    }

    /** 顾客端用：别人的订单一律当「不存在」，不泄露数据存在性 */
    public Order requireOwned(Long userId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || !userId.equals(order.getUserId())) {
            throw new BizException(ResultCode.NOT_FOUND, "订单不存在");
        }
        return order;
    }

    /** 商家端用：别家店铺的订单一律当「不存在」 */
    public Order requireOwnedByMerchant(Long merchantId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || merchantId == null || !merchantId.equals(order.getMerchantId())) {
            throw new BizException(ResultCode.NOT_FOUND, "订单不存在");
        }
        return order;
    }

    private LambdaQueryWrapper<Order> adminOrderQuery(String status, Long merchantId,
                                                      String keyword, LocalDate dateFrom,
                                                      LocalDate dateTo) {
        String kw = StringUtils.hasText(keyword) ? keyword.trim() : null;
        return Wrappers.<Order>lambdaQuery()
                .eq(StringUtils.hasText(status), Order::getStatus, status)
                .eq(merchantId != null, Order::getMerchantId, merchantId)
                .ge(dateFrom != null, Order::getCreatedAt,
                        dateFrom == null ? null : dateFrom.atStartOfDay())
                .lt(dateTo != null, Order::getCreatedAt,
                        dateTo == null ? null : dateTo.plusDays(1).atStartOfDay())
                .and(kw != null, wrapper -> wrapper.like(Order::getOrderNo, kw)
                        .or().like(Order::getReceiver, kw)
                        .or().like(Order::getPhone, kw)
                        .or().like(Order::getTrackingNo, kw))
                .orderByDesc(Order::getId);
    }

    private void fillMerchantNames(List<Order> orders) {
        if (orders.isEmpty()) {
            return;
        }
        // 去重后一次查回所有店铺，避免每个订单查一次
        Set<Long> merchantIds = new HashSet<>();
        for (Order order : orders) {
            if (order.getMerchantId() != null) {
                merchantIds.add(order.getMerchantId());
            }
        }
        if (merchantIds.isEmpty()) {
            return;
        }
        Map<Long, Merchant> merchants = new HashMap<>();
        for (Merchant merchant : merchantMapper.selectByIds(merchantIds)) {
            merchants.put(merchant.getId(), merchant);
        }
        for (Order order : orders) {
            Merchant merchant = merchants.get(order.getMerchantId());
            order.setMerchantName(merchant == null ? "" : merchant.getName());
        }
    }

    /** 管理端/商家端列表状态中文名统一由后端给，避免前端再维护一份映射 */
    private void fillStatusLabels(List<Order> orders) {
        for (Order order : orders) {
            order.setStatusLabel(OrderStatus.valueOf(order.getStatus()).label());
        }
    }

    /** 已评价标记批量回填；空列表直接返回，避免拼出 IN () */
    private void fillReviewed(List<OrderItem> items) {
        if (items.isEmpty()) {
            return;
        }
        List<Long> itemIds = new ArrayList<>(items.size());
        for (OrderItem item : items) {
            itemIds.add(item.getId());
        }
        Set<Long> reviewedIds = new HashSet<>(reviewMapper.findReviewedOrderItemIds(itemIds));
        for (OrderItem item : items) {
            item.setReviewed(reviewedIds.contains(item.getId()));
        }
    }

    /**
     * 历史订单的图片快照可能为空（下单时商品无图，或 seed 数据的商品后来被删）。
     * 只对空值按当前 SKU / 商品图兜底，已有快照保持不动 —— 快照语义不变。
     * 商品和 SKU 各一次批量查询，不按行 N+1。
     */
    private void fillMissingProductImages(List<OrderItem> items) {
        // 先挑出没有图片快照的明细
        List<OrderItem> missing = new ArrayList<>();
        for (OrderItem item : items) {
            if (!StringUtils.hasText(item.getProductImage())) {
                missing.add(item);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        // 涉及的商品 / SKU 各查一次，不按行 N+1
        Set<Long> productIds = new HashSet<>();
        Set<Long> skuIds = new HashSet<>();
        for (OrderItem item : missing) {
            if (item.getProductId() != null) {
                productIds.add(item.getProductId());
            }
            if (item.getSkuId() != null) {
                skuIds.add(item.getSkuId());
            }
        }
        Map<Long, Product> products = new HashMap<>();
        if (!productIds.isEmpty()) {
            for (Product product : productMapper.selectByIds(productIds)) {
                products.put(product.getId(), product);
            }
        }
        Map<Long, ProductSku> skus = new HashMap<>();
        if (!skuIds.isEmpty()) {
            for (ProductSku sku : skuMapper.selectByIds(skuIds)) {
                skus.put(sku.getId(), sku);
            }
        }
        for (OrderItem item : missing) {
            ProductSku sku = skus.get(item.getSkuId());
            Product product = products.get(item.getProductId());
            // 优先用 SKU 图，其次商品主图；都没有就保持空
            String image = "";
            if (sku != null && StringUtils.hasText(sku.getImage())) {
                image = sku.getImage();
            } else if (product != null) {
                image = product.getMainImage();
            }
            if (StringUtils.hasText(image)) {
                item.setProductImage(image);
            }
        }
    }

    /** status 是逗号分隔的枚举名；空或 null 表示不过滤 */
    private List<String> parseStatuses(String status) {
        if (!StringUtils.hasText(status)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String raw : status.split(",")) {
            String value = raw.trim();
            if (value.isEmpty()) {
                continue;
            }
            try {
                // 用枚举校验：拼错的状态名要变成 400，而不是被当成「没有订单」
                result.add(OrderStatus.valueOf(value.toUpperCase(Locale.ROOT)).name());
            } catch (IllegalArgumentException e) {
                throw new BizException(ResultCode.BAD_REQUEST, "无效的订单状态：" + value);
            }
        }
        return result;
    }

    private int normalizePage(int page) {
        return Math.max(page, 1);
    }

    private int normalizeSize(int size) {
        return Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    }
}
