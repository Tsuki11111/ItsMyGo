package com.tsuk1.itsmygo.service.order.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.common.order.OrderCreateProperties;
import com.tsuk1.itsmygo.common.order.OrderCreatedMqPublisher;
import com.tsuk1.itsmygo.common.order.OrderStatusChangedEvent;
import com.tsuk1.itsmygo.common.order.OrderTimeoutPublisher;
import com.tsuk1.itsmygo.pojo.vo.order.CheckoutView;
import com.tsuk1.itsmygo.pojo.dto.order.CreateOrderRequest;
import com.tsuk1.itsmygo.pojo.vo.order.LogisticsView;
import com.tsuk1.itsmygo.pojo.vo.order.OrderView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.dto.order.ShipRequest;
import com.tsuk1.itsmygo.pojo.entity.address.Address;
import com.tsuk1.itsmygo.pojo.entity.cart.CartItem;
import com.tsuk1.itsmygo.pojo.entity.coupon.Coupon;
import com.tsuk1.itsmygo.pojo.entity.merchant.Merchant;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;
import com.tsuk1.itsmygo.pojo.entity.order.OrderStatus;
import com.tsuk1.itsmygo.pojo.entity.order.Payment;
import com.tsuk1.itsmygo.pojo.entity.product.Product;
import com.tsuk1.itsmygo.pojo.entity.product.ProductSku;
import com.tsuk1.itsmygo.pojo.entity.coupon.UserCoupon;
import com.tsuk1.itsmygo.mapper.address.AddressMapper;
import com.tsuk1.itsmygo.mapper.cart.CartItemMapper;
import com.tsuk1.itsmygo.mapper.merchant.MerchantMapper;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.mapper.order.PaymentMapper;
import com.tsuk1.itsmygo.mapper.product.ProductMapper;
import com.tsuk1.itsmygo.mapper.product.ProductSkuMapper;
import com.tsuk1.itsmygo.mapper.review.ReviewMapper;
import com.tsuk1.itsmygo.mapper.coupon.UserCouponMapper;
import com.tsuk1.itsmygo.service.aftersale.AfterSaleService;
import com.tsuk1.itsmygo.service.chat.ChatService;
import com.tsuk1.itsmygo.service.notification.NotificationService;
import com.tsuk1.itsmygo.service.order.OrderService;
import com.tsuk1.itsmygo.service.order.OrderSettlementService;
import com.tsuk1.itsmygo.service.order.ShipmentService;
import com.tsuk1.itsmygo.service.product.StockService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

@Slf4j
@Service
public class OrderServiceImpl implements OrderService {

    private static final int ON_SALE = 1;
    private static final int MAX_PAGE_SIZE = 100;
    private static final DateTimeFormatter ORDER_NO_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    /** 超时未支付自动取消的默认时长（分钟） */
    private static final int DEFAULT_CANCEL_EXPIRED_MINUTES = 30;
    /** 管理端 CSV 导出的最大行数，避免一次拉爆内存 */
    private static final int MAX_EXPORT_ROWS = 5000;
    /** 顾客端订单列表的「退款/售后」范围：订单状态 REFUNDING/REFUNDED 或存在有效售后单 */
    private static final String SCOPE_AFTER_SALE = "after-sale";

    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final CartItemMapper cartItemMapper;
    private final ProductMapper productMapper;
    private final ProductSkuMapper skuMapper;
    private final AddressMapper addressMapper;
    private final PaymentMapper paymentMapper;
    private final StockService stockService;
    private final StringRedisTemplate redisTemplate;
    private final ReviewMapper reviewMapper;
    private final UserCouponMapper userCouponMapper;
    private final MerchantMapper merchantMapper;
    private final ShipmentService shipmentService;
    private final OrderTimeoutPublisher orderTimeoutPublisher;
    private final OrderCreateProperties orderCreateProperties;
    private final OrderCreatedMqPublisher orderCreatedMqPublisher;
    private final OrderSettlementService orderSettlementService;
    private final ChatService chatService;
    private final NotificationService notificationService;
    private final ApplicationEventPublisher eventPublisher;
    private final AfterSaleService afterSaleService;

    public OrderServiceImpl(OrderMapper orderMapper, OrderItemMapper orderItemMapper,
                            CartItemMapper cartItemMapper, ProductMapper productMapper,
                            ProductSkuMapper skuMapper, AddressMapper addressMapper,
                            PaymentMapper paymentMapper, StockService stockService,
                            StringRedisTemplate redisTemplate, ReviewMapper reviewMapper,
                            UserCouponMapper userCouponMapper, MerchantMapper merchantMapper,
                            ShipmentService shipmentService,
                            OrderTimeoutPublisher orderTimeoutPublisher,
                            OrderCreateProperties orderCreateProperties,
                            OrderCreatedMqPublisher orderCreatedMqPublisher,
                            OrderSettlementService orderSettlementService,
                            ChatService chatService,
                            NotificationService notificationService,
                            ApplicationEventPublisher eventPublisher,
                            AfterSaleService afterSaleService) {
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.cartItemMapper = cartItemMapper;
        this.productMapper = productMapper;
        this.skuMapper = skuMapper;
        this.addressMapper = addressMapper;
        this.paymentMapper = paymentMapper;
        this.stockService = stockService;
        this.redisTemplate = redisTemplate;
        this.reviewMapper = reviewMapper;
        this.userCouponMapper = userCouponMapper;
        this.merchantMapper = merchantMapper;
        this.shipmentService = shipmentService;
        this.orderTimeoutPublisher = orderTimeoutPublisher;
        this.orderCreateProperties = orderCreateProperties;
        this.orderCreatedMqPublisher = orderCreatedMqPublisher;
        this.orderSettlementService = orderSettlementService;
        this.chatService = chatService;
        this.notificationService = notificationService;
        this.eventPublisher = eventPublisher;
        this.afterSaleService = afterSaleService;
    }

    /**
     * 提交令牌存在 Redis 里，key 里带 userId —— 别人的令牌用不了。
     * TTL 是为了不用的令牌自然消失（也满足共用 Redis「key 必须带 TTL」的约束）。
     */
    private static final String TOKEN_PREFIX = "its-my-go:order-token:";
    private static final Duration TOKEN_TTL = Duration.ofMinutes(10);

    @Override
    public String issueToken(Long userId) {
        String token = UUID.randomUUID().toString().replace("-", "");
        redisTemplate.opsForValue().set(tokenKey(userId, token), "1", TOKEN_TTL);
        return token;
    }

    /**
     * 消费令牌。**DEL 本身是原子的**，两个并发请求同时删同一个 key 只有一个返回 1，
     * 所以不需要额外加锁就能保证「只有一个请求能往下走」。
     */
    private void consumeToken(Long userId, String token) {
        if (!Boolean.TRUE.equals(redisTemplate.delete(tokenKey(userId, token)))) {
            throw new BizException(ResultCode.BAD_REQUEST,
                    "订单已提交或令牌已失效，请勿重复提交");
        }
    }

    /** 业务失败时把令牌还回去，让用户可以修正后重试（比如库存不足改数量） */
    private void restoreToken(Long userId, String token) {
        redisTemplate.opsForValue().set(tokenKey(userId, token), "1", TOKEN_TTL);
    }

    private String tokenKey(Long userId, String token) {
        return TOKEN_PREFIX + userId + ":" + token;
    }

    /**
     * 下单入口，整体分三步：
     * 1. 先消费「提交令牌」，挡住重复提交；
     * 2. 执行业务逻辑 doCreate（校验、算钱、Redis 预扣、落占位订单）；
     * 3. 注册事务回调：事务最终回滚时，把令牌和预扣的库存还回去。
     *
     * 为什么用事务回调而不是只靠 try/catch：
     * 方法正常返回后，Spring 提交事务时仍可能失败，那种异常不会进入这里的 catch。
     */
    @Override
    @Transactional
    public CheckoutView create(Long userId, CreateOrderRequest request) {
        // 令牌校验放在最前面：重复提交在这里就被挡住，一个字节的业务逻辑都不会执行
        consumeToken(userId, request.token());

        // 提交阶段失败（业务方法已返回、代理提交时才报错）不会进下面的 catch，
        // 所以令牌归还也挂到事务回滚回调上；restoreToken 是幂等的。
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != TransactionSynchronization.STATUS_COMMITTED) {
                        restoreToken(userId, request.token());
                    }
                }
            });
        }

        try {
            return doCreate(userId, request);
        } catch (RuntimeException e) {
            // 注意：这是「业务失败」，不是「重复提交」——令牌要还回去
            restoreToken(userId, request.token());
            throw e;
        }
    }

    private CheckoutView doCreate(Long userId, CreateOrderRequest request) {
        Address address = requireAddress(userId, request.addressId());

        // 商品有两种来源，之后一视同仁：立即购买（直接给定）or 购物车勾选项
        boolean fromCart = request.items() == null || request.items().isEmpty();
        List<OrderLine> lines = fromCart ? selectedCartLines(userId) : buyNowLines(request.items());
        if (lines.isEmpty()) {
            throw new BizException(ResultCode.BAD_REQUEST, "没有可结算的商品");
        }

        CheckoutPlan plan = buildCheckoutPlan(userId, lines, fromCart, request.coupons());

        // 已成功扣减的 **SKU** → 数量；出错或事务回滚时按它回补 Redis
        Map<Long, Integer> reserved = new LinkedHashMap<>();
        // AtomicBoolean 相当于「可以在 lambda 里修改的 boolean」：
        // 普通 boolean 在 lambda 中必须是 final，不能改。
        // 下面的 catch 和事务回调都可能触发回补，用 CAS 保证库存只回补一次。
        AtomicBoolean released = new AtomicBoolean(false);
        Runnable releaseReserved = () -> {
            if (released.compareAndSet(false, true)) {
                for (Map.Entry<Long, Integer> entry : reserved.entrySet()) {
                    stockService.release(entry.getKey(), entry.getValue());
                }
            }
        };
        // 事务最终回滚时，把上面预扣的库存还回去。
        // 为什么不能只靠下面的 catch：方法返回后的提交阶段失败不会进入 catch。
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != TransactionSynchronization.STATUS_COMMITTED) {
                        releaseReserved.run();
                    }
                }
            });
        }

        try {
            reserveStock(plan, reserved);

            // 购物车结算的待清行先快照：异步补账时按 ID 删除，避免误删补账期间新加入的商品
            List<Long> cartItemIds = fromCart ? selectedCartItemIds(userId) : List.of();
            List<CreatedOrder> created = persistOrders(userId, address, plan);
            return finishCheckout(created, cartItemIds);
        } catch (RuntimeException e) {
            releaseReserved.run();
            throw e;
        }
    }

    private Address requireAddress(Long userId, Long addressId) {
        Address address = addressMapper.selectById(addressId);
        if (address == null || !userId.equals(address.getUserId())) {
            throw new BizException(ResultCode.NOT_FOUND, "收货地址不存在");
        }
        return address;
    }

    private CheckoutPlan buildCheckoutPlan(Long userId,
                                           List<OrderLine> lines,
                                           boolean fromCart,
                                           List<CreateOrderRequest.CouponSelection> coupons) {
        // 先把这一单涉及的 productId / skuId 去重，再各查一次库；
        // 查询结果转成 Map 后，循环里按 id 取商品/规格就是 O(1)，不会每行都查库。
        Set<Long> productIds = new HashSet<>();
        Set<Long> skuIds = new HashSet<>();
        for (OrderLine line : lines) {
            productIds.add(line.productId());
            skuIds.add(line.skuId());
        }
        Map<Long, Product> products = new HashMap<>();
        for (Product product : productMapper.selectByIds(productIds)) {
            products.put(product.getId(), product);
        }
        Map<Long, ProductSku> skus = new HashMap<>();
        for (ProductSku sku : skuMapper.selectByIds(skuIds)) {
            skus.put(sku.getId(), sku);
        }

        // 先按商户分组，并校验商品/规格/店铺
        Map<Long, List<OrderLine>> groups = new LinkedHashMap<>();
        Map<Long, BigDecimal> groupTotals = new LinkedHashMap<>();
        Set<Long> merchantIds = new HashSet<>();
        for (OrderLine line : lines) {
            Product product = products.get(line.productId());
            if (product == null || !Integer.valueOf(ON_SALE).equals(product.getStatus())) {
                throw new BizException(ResultCode.BAD_REQUEST,
                        fromCart ? "商品已下架，请先移出购物车" : "商品已下架");
            }
            ProductSku sku = skus.get(line.skuId());
            if (sku == null || !line.productId().equals(sku.getProductId())) {
                throw new BizException(ResultCode.BAD_REQUEST, "商品规格不存在，请重新选择");
            }
            if (!Integer.valueOf(ON_SALE).equals(sku.getStatus())) {
                throw new BizException(ResultCode.BAD_REQUEST, "该规格已停售");
            }
            merchantIds.add(product.getMerchantId());
            groups.computeIfAbsent(product.getMerchantId(), k -> new ArrayList<>()).add(line);
            groupTotals.merge(product.getMerchantId(),
                    sku.getPrice().multiply(BigDecimal.valueOf(line.quantity())), BigDecimal::add);
        }

        Map<Long, Merchant> merchants = new HashMap<>();
        for (Merchant merchant : merchantMapper.selectByIds(merchantIds)) {
            merchants.put(merchant.getId(), merchant);
        }
        for (Long merchantId : groups.keySet()) {
            Merchant merchant = merchants.get(merchantId);
            if (merchant == null || !Merchant.ACTIVE.equals(merchant.getStatus())) {
                throw new BizException(ResultCode.BAD_REQUEST, "店铺已停用，请先移出购物车");
            }
        }

        // 券全部预校验完再动库存：平台券只能分配给一个子订单，店铺券只能用于本店
        Map<Long, UserCoupon> groupCoupons = validateCoupons(userId, coupons, groups.keySet(), groupTotals);
        Map<Long, BigDecimal> groupDiscounts = new LinkedHashMap<>();
        for (Map.Entry<Long, UserCoupon> entry : groupCoupons.entrySet()) {
            groupDiscounts.put(entry.getKey(),
                    couponDiscount(entry.getValue(), groupTotals.get(entry.getKey())));
        }
        return new CheckoutPlan(groups, groupTotals, products, skus, merchants, groupCoupons, groupDiscounts);
    }

    /**
     * 券优惠金额：满减券取 min(减免额, 组总额)；
     * 折扣券按组总额 ×（1 - 折扣率），四舍五入到分，且不超过组总额。
     */
    private BigDecimal couponDiscount(UserCoupon coupon, BigDecimal groupTotal) {
        if (Coupon.TYPE_RATE.equals(coupon.getDiscountType())) {
            BigDecimal rate = coupon.getDiscountRate() == null
                    ? BigDecimal.ONE : coupon.getDiscountRate();
            BigDecimal discount = groupTotal.multiply(BigDecimal.ONE.subtract(rate))
                    .setScale(2, RoundingMode.HALF_UP);
            return discount.min(groupTotal).max(BigDecimal.ZERO);
        }
        return coupon.getDiscountAmount().min(groupTotal);
    }

    private void reserveStock(CheckoutPlan plan, Map<Long, Integer> reserved) {
        // 把所有店铺的商品行摊平成一个列表
        List<OrderLine> allLines = new ArrayList<>();
        for (List<OrderLine> group : plan.groups().values()) {
            allLines.addAll(group);
        }
        // 按 skuId 升序预扣：多个订单同时抢多个 SKU 时，
        // 大家加锁顺序一致才不会互相等待（降低死锁概率）。
        allLines.sort((a, b) -> Long.compare(a.skuId(), b.skuId()));
        for (OrderLine line : allLines) {
            reserveStock(plan.skus().get(line.skuId()), line.quantity(), reserved);
        }
    }

    private List<Long> selectedCartItemIds(Long userId) {
        List<CartItem> selected = cartItemMapper.selectList(Wrappers.<CartItem>lambdaQuery()
                .eq(CartItem::getUserId, userId)
                .eq(CartItem::getSelected, 1));
        List<Long> ids = new ArrayList<>(selected.size());
        for (CartItem item : selected) {
            ids.add(item.getId());
        }
        return ids;
    }

    private List<CreatedOrder> persistOrders(Long userId, Address address, CheckoutPlan plan) {
        List<CreatedOrder> created = new ArrayList<>(plan.groups().size());
        for (Map.Entry<Long, List<OrderLine>> entry : plan.groups().entrySet()) {
            Long merchantId = entry.getKey();
            BigDecimal goodsTotal = plan.groupTotals().get(merchantId);
            UserCoupon coupon = plan.groupCoupons().get(merchantId);
            BigDecimal discount = plan.groupDiscounts().getOrDefault(merchantId, BigDecimal.ZERO);

            Order order = new Order();
            order.setOrderNo(generateOrderNo());
            order.setUserId(userId);
            order.setMerchantId(merchantId);
            order.setMerchantName(plan.merchants().get(merchantId).getName());
            order.setOriginalAmount(goodsTotal);
            order.setDiscountAmount(discount);
            order.setTotalAmount(goodsTotal.subtract(discount));
            order.setUserCouponId(coupon == null ? null : coupon.getId());
            order.setCouponName(coupon == null ? "" : coupon.getCouponName());
            // M31：先落占位订单，券占用 / DB 扣库存 / 清购物车在补账阶段完成
            order.setStatus(OrderStatus.CREATING.name());
            order.setCreateError("");
            order.setCreateAttempts(0);
            // 收货信息也快照：用户以后改地址或删地址，这张订单不受影响
            order.setReceiver(address.getReceiver());
            order.setPhone(address.getPhone());
            order.setAddress(address.getProvince() + address.getCity()
                    + address.getDistrict() + address.getDetail());
            order.setTrackingNo("");
            orderMapper.insert(order);

            List<OrderItem> items = new ArrayList<>(entry.getValue().size());
            for (OrderLine line : entry.getValue()) {
                Product product = plan.products().get(line.productId());
                ProductSku sku = plan.skus().get(line.skuId());
                OrderItem item = new OrderItem();
                item.setOrderId(order.getId());
                item.setProductId(product.getId());
                item.setSkuId(sku.getId());
                // 以下都是快照：商品改价改名、规格改名甚至被删，都不影响这张订单
                item.setProductName(product.getName());
                item.setProductImage(StringUtils.hasText(sku.getImage())
                        ? sku.getImage() : product.getMainImage());
                item.setSpecText(sku.getSpecText());
                item.setUnitPrice(sku.getPrice());
                item.setQuantity(line.quantity());
                item.setSubtotal(sku.getPrice().multiply(BigDecimal.valueOf(line.quantity())));
                orderItemMapper.insert(item);
                items.add(item);
            }
            created.add(new CreatedOrder(order, items));
        }
        return created;
    }

    private CheckoutView finishCheckout(List<CreatedOrder> created, List<Long> cartItemIds) {
        // 先把「创建中」的订单转成前端视图；orderIds 留给下面的 MQ / 同步结算
        List<OrderView> views = new ArrayList<>(created.size());
        List<Long> orderIds = new ArrayList<>(created.size());
        for (CreatedOrder c : created) {
            views.add(new OrderView(c.order(), OrderStatus.CREATING.label(),
                    c.items(), c.items().size(), null));
            orderIds.add(c.order().getId());
        }
        if (orderCreateProperties.async()) {
            // 事务提交后发 MQ；补账失败由消费端收尾（CREATE_FAILED）
            orderCreatedMqPublisher.publishAfterCommit(orderIds, cartItemIds);
        } else {
            // 同步降级：与旧链路等价（测试 / 无 MQ 环境）
            orderSettlementService.settle(orderIds, cartItemIds);
            // 结算服务改的是它自己查出来的实体；占位实体的状态要同步，否则响应里还是「创建中」
            for (CreatedOrder c : created) {
                c.order().setStatus(OrderStatus.PENDING_PAYMENT.name());
            }
            views = new ArrayList<>(created.size());
            for (CreatedOrder c : created) {
                views.add(new OrderView(c.order(), OrderStatus.PENDING_PAYMENT.label(),
                        c.items(), c.items().size(), null));
            }
        }
        return CheckoutView.of(views);
    }

    /**
     * 一次下单的「结算计划」：按店铺分好组、算好金额和优惠。
     * record 是 Java 16+ 的不可变数据载体：编译后自动生成构造器、
     * 读取字段的方法（字段名()）以及 equals/hashCode，等价于一个只有 getter 的类。
     */
    private record CheckoutPlan(
            Map<Long, List<OrderLine>> groups,
            Map<Long, BigDecimal> groupTotals,
            Map<Long, Product> products,
            Map<Long, ProductSku> skus,
            Map<Long, Merchant> merchants,
            Map<Long, UserCoupon> groupCoupons,
            Map<Long, BigDecimal> groupDiscounts) {
    }

    /** 刚创建的一张订单 + 它的明细，用来组装返回给前端的视图 */
    private record CreatedOrder(Order order, List<OrderItem> items) {
    }

    private Map<Long, UserCoupon> validateCoupons(Long userId,
                                                  List<CreateOrderRequest.CouponSelection> selections,
                                                  Set<Long> merchantIds,
                                                  Map<Long, BigDecimal> totals) {
        Map<Long, UserCoupon> result = new LinkedHashMap<>();
        if (selections == null || selections.isEmpty()) {
            return result;
        }
        Set<Long> usedCouponIds = new HashSet<>();
        for (CreateOrderRequest.CouponSelection selection : selections) {
            Long merchantId = selection.merchantId();
            if (!merchantIds.contains(merchantId)) {
                throw new BizException(ResultCode.BAD_REQUEST, "优惠券与订单店铺不匹配");
            }
            if (result.containsKey(merchantId)) {
                throw new BizException(ResultCode.BAD_REQUEST, "每个店铺最多使用一张优惠券");
            }
            if (!usedCouponIds.add(selection.userCouponId())) {
                // 平台券没有店铺归属，只能分配给一个子订单
                throw new BizException(ResultCode.BAD_REQUEST, "同一张优惠券不能用于多个店铺");
            }
            UserCoupon coupon = userCouponMapper.selectById(selection.userCouponId());
            if (coupon == null || !userId.equals(coupon.getUserId())) {
                // 别人的券一律当不存在
                throw new BizException(ResultCode.NOT_FOUND, "优惠券不存在");
            }
            if (!UserCoupon.UNUSED.equals(coupon.getStatus())) {
                throw new BizException(ResultCode.BAD_REQUEST, "优惠券已使用");
            }
            if (coupon.getMerchantId() != null && !coupon.getMerchantId().equals(merchantId)) {
                throw new BizException(ResultCode.BAD_REQUEST, "该优惠券不能用于此店铺");
            }
            if (coupon.getThresholdAmount().compareTo(totals.get(merchantId)) > 0) {
                throw new BizException(ResultCode.BAD_REQUEST, "订单金额未达到优惠券使用门槛");
            }
            result.put(merchantId, coupon);
        }
        return result;
    }

    /** 下单的商品行 —— 购物车来的和「立即购买」来的，后面走同一套流程 */
    private record OrderLine(Long productId, Long skuId, int quantity) {
    }    private List<OrderLine> selectedCartLines(Long userId) {
        List<CartItem> cartItems = cartItemMapper.selectList(Wrappers.<CartItem>lambdaQuery()
                .eq(CartItem::getUserId, userId)
                .eq(CartItem::getSelected, 1));
        if (cartItems.isEmpty()) {
            throw new BizException(ResultCode.BAD_REQUEST, "请先勾选要购买的商品");
        }
        List<OrderLine> lines = new ArrayList<>(cartItems.size());
        for (CartItem cartItem : cartItems) {
            lines.add(new OrderLine(cartItem.getProductId(), cartItem.getSkuId(),
                    cartItem.getQuantity()));
        }
        return lines;
    }

    private List<OrderLine> buyNowLines(List<CreateOrderRequest.BuyNowItem> items) {
        List<OrderLine> lines = new ArrayList<>(items.size());
        for (CreateOrderRequest.BuyNowItem item : items) {
            lines.add(new OrderLine(item.productId(), item.skuId(), item.quantity()));
        }
        return lines;
    }

    /**
     * 同步段只做 Redis 预扣（挡并发）；**数据库条件扣减在补账阶段完成**
     * （{@link OrderSettlementService}，异步 MQ 或同步降级都走它）。
     *
     * <p>这样下单请求不用等 SKU 行更新，占位订单落库即可返回；
     * `WHERE stock >= ?` 仍是防超卖的最终真相。</p>
     */
    private void reserveStock(ProductSku sku, int quantity, Map<Long, Integer> reserved) {
        if (!stockService.tryReserve(sku.getId(), quantity)) {
            throw new BizException(ResultCode.BAD_REQUEST, "库存不足");
        }
        reserved.merge(sku.getId(), quantity, Integer::sum);
    }

    /**
     * 顾客端订单列表 —— **两条查询 + 内存组装**，不是 N+1、也不是 JOIN。
     *
     * ① 按条件分页查订单（分页只在这一步做，符合直觉）
     * ② 用 IN 把这一页的明细一次捞回来
     * ③ 按 orderId 分组，内存里拼成 OrderView
     *
     * **为什么不用 JOIN**：{@code LEFT JOIN order_items ... LIMIT 10} 里的 LIMIT
     * 限制的是 JOIN 之后的行数而不是订单数 —— 10 个订单若有 30 件商品，
     * 只能拿到前 3 个订单，分页直接错。要修就得套子查询或聚合，SQL 会难读到没人愿意维护。
     *
     * 真实电商（淘宝/京东那类）也是这个路子；流量再大才会考虑在 orders 上冗余商品摘要，
     * 让列表连第二条查询都省掉。
     */
    @Override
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

    @Override
    public OrderView detailForCustomer(Long userId, Long orderId) {
        return view(requireOwned(userId, orderId));
    }

    @Override
    public LogisticsView logisticsForCustomer(Long userId, Long orderId) {
        Order order = requireOwned(userId, orderId);
        // 老订单（V22 之前发货的）没有运单：按历史发货时间懒生成一张
        if (order.getShippedAt() != null) {
            shipmentService.createForOrder(order);
        }
        return shipmentService.viewForOrder(order);
    }

    @Override
    public List<OrderView> findForAgent(Long userId, String orderNo, String status, int limit) {
        return findForAgent(userId, orderNo, status, null, limit);
    }

    @Override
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
            return page.getRecords().stream().map(this::view).toList();
        }
        return pageForCustomer(userId, 1, safeLimit, 0, status).records();
    }

    @Override
    @Transactional
    public OrderView pay(Long userId, Long orderId) {
        Order order = requireOwned(userId, orderId);
        if (OrderStatus.CREATING.name().equals(order.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "订单创建中，请稍后支付");
        }
        if (OrderStatus.CREATE_FAILED.name().equals(order.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "订单创建失败，请重新下单");
        }
        transition(order, OrderStatus.PAID, order::setPaidAt);

        // 落支付流水。uk_order_id 是数据库层兜底：即使有并发请求绕过了状态机，
        // 第二条也会撞唯一索引，绝不会出现「一个订单两条成功支付记录」。
        Payment payment = new Payment();
        payment.setPaymentNo(generatePaymentNo("PAY"));
        payment.setOrderId(order.getId());
        payment.setOrderNo(order.getOrderNo());
        payment.setUserId(userId);
        payment.setAmount(order.getTotalAmount());
        payment.setMethod("MOCK");
        payment.setStatus(Payment.STATUS_SUCCESS);
        payment.setPaidAt(order.getPaidAt());
        paymentMapper.insert(payment);

        // 支付成功后通知商家发货：事务提交后再发（失败不能影响支付结果）
        notifyMerchantAfterPaid(order);

        return view(order);
    }

    /** 提交后通知商家 + 给顾客发订单确认卡；失败只记日志、不影响支付 */
    private void notifyMerchantAfterPaid(Order order) {
        Runnable action = () -> {
            try {
                chatService.notifyOrderPaid(order);
            } catch (Exception e) {
                log.warn("订单 {} 支付成功但通知商家失败（不影响支付）：{}",
                        order.getOrderNo(), e.getMessage(), e);
            }
            try {
                chatService.sendOrderConfirmRequest(order);
            } catch (Exception e) {
                log.warn("订单 {} 支付成功但发送订单确认卡失败（不影响支付）：{}",
                        order.getOrderNo(), e.getMessage(), e);
            }
            try {
                notificationService.notifyMerchant(order.getMerchantId(), "ORDER_PAID", "新订单待发货",
                        String.format("订单 %s 已支付，金额 ¥%s，请及时发货。",
                                order.getOrderNo(), order.getTotalAmount()),
                        "/merchant/orders?orderId=" + order.getId(),
                        "/admin/orders?orderId=" + order.getId(),
                        "order-paid:" + order.getOrderNo());
            } catch (Exception e) {
                log.warn("订单 {} 支付成功但写通知失败（不影响支付）：{}",
                        order.getOrderNo(), e.getMessage(), e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    @Override
    @Transactional
    public OrderView updateShippingAddress(Long userId, Long orderId, Long addressId) {
        Order order = requireOwned(userId, orderId);
        if (!OrderStatus.PAID.name().equals(order.getStatus())) {
            // 已发货 / 已完成单独提示；其他状态统一提示
            boolean shippedOrCompleted = OrderStatus.SHIPPED.name().equals(order.getStatus())
                    || OrderStatus.COMPLETED.name().equals(order.getStatus());
            String message;
            if (shippedOrCompleted) {
                message = "订单已发货，不能再修改收货地址";
            } else {
                message = "当前订单状态不允许修改收货地址";
            }
            throw new BizException(ResultCode.BAD_REQUEST, message);
        }
        Address address = addressMapper.selectOne(Wrappers.<Address>lambdaQuery()
                .eq(Address::getId, addressId)
                .eq(Address::getUserId, userId));
        if (address == null) {
            throw new BizException(ResultCode.NOT_FOUND, "收货地址不存在");
        }
        order.setReceiver(address.getReceiver());
        order.setPhone(address.getPhone());
        order.setAddress(address.getProvince() + address.getCity()
                + address.getDistrict() + address.getDetail());
        orderMapper.updateById(order);
        Order updated = orderMapper.selectById(orderId);
        // 提交后再通知商家（失败不影响改地址本身）
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        chatService.notifyOrderAddressChanged(updated);
                    } catch (Exception e) {
                        log.warn("订单 {} 地址已改但通知商家失败：{}",
                                updated.getOrderNo(), e.getMessage(), e);
                    }
                }
            });
        }
        return view(updated);
    }

    // ── 售后：退款 ──

    @Override
    @Transactional
    public OrderView applyRefund(Long userId, Long orderId) {
        return applyRefund(userId, orderId, "");
    }

    @Override
    @Transactional
    public OrderView applyRefund(Long userId, Long orderId, String reason) {
        Order order = requireOwned(userId, orderId);
        OrderStatus current = OrderStatus.valueOf(order.getStatus());
        if (!current.refundable()) {
            throw new BizException(ResultCode.BAD_REQUEST,
                    "订单当前是「" + current.label() + "」，不能申请退款");
        }

        // 先记下申请前的状态 —— 管理员驳回时要回退到它。
        // 必须在 transition 之前设置：transition 内部的 updateById 会一并写进去。
        order.setStatusBeforeRefund(current.name());
        order.setRefundReason(reason == null ? "" : reason.trim());
        order.setRefundAppliedAt(LocalDateTime.now());
        transition(order, OrderStatus.REFUNDING, t -> { });
        // updateById 不会把字段写成 null；重新申请时显式清掉上一次的处理时间
        orderMapper.update(null, Wrappers.<Order>lambdaUpdate()
                .eq(Order::getId, order.getId())
                .set(Order::getRefundHandledAt, null));
        order.setRefundHandledAt(null);
        return view(order);
    }

    @Override
    @Transactional
    public OrderView approveRefund(Long orderId) {
        return doApproveRefund(requireExists(orderId));
    }

    private OrderView doApproveRefund(Order order) {
        if (OrderStatus.valueOf(order.getStatus()) != OrderStatus.REFUNDING) {
            throw new BizException(ResultCode.BAD_REQUEST, "该订单没有待处理的退款申请");
        }

        order.setRefundHandledAt(LocalDateTime.now());
        transition(order, OrderStatus.REFUNDED, t -> { });

        // 钱退回去了，货也要退回来
        restoreStock(order);
        restoreCoupon(order);

        // 支付流水同步置为已退款（这是退款真正的凭据）
        Payment payment = paymentMapper.selectOne(
                Wrappers.<Payment>lambdaQuery().eq(Payment::getOrderId, order.getId()));
        if (payment != null) {
            payment.setStatus(Payment.STATUS_REFUNDED);
            payment.setRefundedAt(LocalDateTime.now());
            paymentMapper.updateById(payment);
        }

        order.setStatusBeforeRefund(null);
        // updateById 不会写 null：显式清掉申请前状态，同时落处理时间
        orderMapper.update(null, Wrappers.<Order>lambdaUpdate()
                .eq(Order::getId, order.getId())
                .set(Order::getStatusBeforeRefund, null)
                .set(Order::getRefundHandledAt, order.getRefundHandledAt()));
        // 退款通过后，物流模拟停止（已送达的保持已送达）
        shipmentService.cancelForOrder(order.getId());
        return view(order);
    }

    @Override
    @Transactional
    public OrderView rejectRefund(Long orderId) {
        return doRejectRefund(requireExists(orderId));
    }

    private OrderView doRejectRefund(Order order) {
        if (OrderStatus.valueOf(order.getStatus()) != OrderStatus.REFUNDING) {
            throw new BizException(ResultCode.BAD_REQUEST, "该订单没有待处理的退款申请");
        }
        String before = order.getStatusBeforeRefund();
        if (before == null) {
            // 理论上不会发生；真发生了说明数据坏了，别猜，直接拒绝
            throw new BizException(ResultCode.INTERNAL_ERROR, "订单缺少退款前的状态，无法驳回");
        }

        order.setRefundHandledAt(LocalDateTime.now());
        transition(order, OrderStatus.valueOf(before), t -> { });
        order.setStatusBeforeRefund(null);
        orderMapper.update(null, Wrappers.<Order>lambdaUpdate()
                .eq(Order::getId, order.getId())
                .set(Order::getStatusBeforeRefund, null)
                .set(Order::getRefundHandledAt, order.getRefundHandledAt()));
        return view(order);
    }

    /**
     * 取消超时未支付的订单并回滚库存。
     * 先做成管理端手动触发；将来要自动化，挂个定时任务调这个方法即可
     * （注意多实例下要加分布式锁，否则会重复执行 —— 虽然幂等，但白跑）。
     */
    @Override
    @Transactional
    public int cancelExpired(int minutes) {
        int window = minutes > 0 ? minutes : DEFAULT_CANCEL_EXPIRED_MINUTES;

        // ⚠️ 时间基准必须用数据库的 NOW()，不能拿 JVM 的 LocalDateTime.now() 去比。
        // 本机 MySQL 容器跑在 UTC、应用跑在 UTC+8，两者差 8 小时 ——
        // 用应用时间去比的话，刚下单的订单会被当成「已经超时 8 小时」立刻取消掉。
        // （这个 bug 是测试 freshOrderIsNotCancelledByExpiryJob 抓出来的。）
        List<Order> expired = orderMapper.selectList(Wrappers.<Order>lambdaQuery()
                .eq(Order::getStatus, OrderStatus.PENDING_PAYMENT.name())
                .apply("created_at < DATE_SUB(NOW(), INTERVAL {0} MINUTE)", window));

        int cancelled = 0;
        for (Order order : expired) {
            if (cancelPendingOrder(order)) {
                cancelled++;
            }
        }
        if (cancelled > 0) {
            log.info("已取消 {} 笔超时未支付订单（阈值 {} 分钟）", cancelled, window);
        }
        return cancelled;
    }

    @Override
    @Transactional
    public boolean cancelIfExpired(Long orderId, int minutes) {
        int window = minutes > 0 ? minutes : DEFAULT_CANCEL_EXPIRED_MINUTES;
        Order order = orderMapper.selectOne(Wrappers.<Order>lambdaQuery()
                .eq(Order::getId, orderId)
                .eq(Order::getStatus, OrderStatus.PENDING_PAYMENT.name())
                // MQ 的 TTL 到期时刻可能正好等于阈值，用 <= 避免差几毫秒导致漏关
                .apply("created_at <= DATE_SUB(NOW(), INTERVAL {0} MINUTE)", window));
        if (order == null) {
            return false;
        }
        try {
            transition(order, OrderStatus.CANCELLED, order::setCancelledAt);
        } catch (BizException e) {
            // 查询后被支付 / 被取消：CAS 失败，直接 ack 这条消息
            log.warn("取消超时订单失败: orderNo={} err={}", order.getOrderNo(), e.getMessage());
            return false;
        }
        // 库存 / 券回滚失败要让异常冒出去，事务回滚并让 MQ 重投；
        // 不能吞掉后 ack 一条「状态已取消但库存没退」的消息
        restoreStock(order);
        restoreCoupon(order);
        return true;
    }

    /** 单笔取消：条件更新状态 + 回滚库存 / 券；并发下被支付或被别的线程取消时返回 false。 */
    private boolean cancelPendingOrder(Order order) {
        try {
            transition(order, OrderStatus.CANCELLED, order::setCancelledAt);
            restoreStock(order);
            restoreCoupon(order);
            return true;
        } catch (RuntimeException e) {
            // 典型情况：刚好在这一刻被人支付了
            log.warn("取消超时订单失败: orderNo={} err={}", order.getOrderNo(), e.getMessage());
            return false;
        }
    }

    @Override
    @Transactional
    public OrderView cancel(Long userId, Long orderId) {
        Order order = requireOwned(userId, orderId);
        if (OrderStatus.CREATING.name().equals(order.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "订单创建中，请稍候再操作");
        }
        // 已支付订单不能走取消：否则会回滚库存/券但不退钱，形成“已付款又已取消”的坏数据
        if (order.getPaidAt() != null) {
            throw new BizException(ResultCode.BAD_REQUEST, "已支付订单请申请退款/售后");
        }
        OrderStatus current = OrderStatus.valueOf(order.getStatus());
        if (!current.cancellable()) {
            throw new BizException(ResultCode.BAD_REQUEST,
                    "订单当前是「" + current.label() + "」，不能取消");
        }
        transition(order, OrderStatus.CANCELLED, order::setCancelledAt);
        restoreStock(order);
        restoreCoupon(order);
        return view(order);
    }

    @Override
    @Transactional
    public OrderView confirmReceipt(Long userId, Long orderId) {
        Order order = requireOwned(userId, orderId);
        transition(order, OrderStatus.COMPLETED, order::setCompletedAt);
        return view(order);
    }

    @Override
    public PageResponse<Order> pageForAdmin(int page, int size, String status) {
        return pageForAdmin(page, size, status, null);
    }

    @Override
    public PageResponse<Order> pageForAdmin(int page, int size, String status, Long merchantId,
                                            String keyword, LocalDate dateFrom, LocalDate dateTo) {
        Page<Order> result = orderMapper.selectPage(
                new Page<>(normalizePage(page), normalizeSize(size)),
                adminOrderQuery(status, merchantId, keyword, dateFrom, dateTo));
        fillMerchantNames(result.getRecords());
        fillStatusLabels(result.getRecords());
        return PageResponse.of(result);
    }

    @Override
    public List<Order> listForAdminExport(String status, Long merchantId, String keyword,
                                          LocalDate dateFrom, LocalDate dateTo) {
        List<Order> orders = orderMapper.selectList(
                adminOrderQuery(status, merchantId, keyword, dateFrom, dateTo)
                        .last("LIMIT " + MAX_EXPORT_ROWS));
        fillMerchantNames(orders);
        return orders;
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

    @Override
    public OrderView detailForAdmin(Long orderId) {
        return view(requireExists(orderId));
    }

    @Override
    @Transactional
    public OrderView ship(Long orderId, ShipRequest request) {
        Order order = requireExists(orderId);
        // 发货权归店铺：管理端只代发平台自营店订单，第三方店铺必须由商家自己发
        if (!Objects.equals(order.getMerchantId(), Merchant.PLATFORM_MERCHANT_ID)) {
            throw new BizException(ResultCode.FORBIDDEN, "第三方店铺订单由商家自行发货");
        }
        return doShip(order, request);
    }

    // ── 商家端：所有查询与操作都先校验订单归属 ──

    @Override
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

    @Override
    public OrderView detailForMerchant(Long merchantId, Long orderId) {
        return view(requireOwnedByMerchant(merchantId, orderId));
    }

    @Override
    @Transactional
    public OrderView shipForMerchant(Long merchantId, Long orderId, ShipRequest request) {
        return doShip(requireOwnedByMerchant(merchantId, orderId), request);
    }

    @Override
    @Transactional
    public OrderView approveRefundForMerchant(Long merchantId, Long orderId) {
        return doApproveRefund(requireOwnedByMerchant(merchantId, orderId));
    }

    @Override
    @Transactional
    public OrderView rejectRefundForMerchant(Long merchantId, Long orderId) {
        return doRejectRefund(requireOwnedByMerchant(merchantId, orderId));
    }

    private OrderView doShip(Order order, ShipRequest request) {
        transition(order, OrderStatus.SHIPPED, order::setShippedAt);
        order.setTrackingNo(request.trackingNo());
        orderMapper.updateById(order);
        shipmentService.createForOrder(order);
        notifyBuyerAfterShipped(order);
        return view(order);
    }

    /** 发货成功后通知下单顾客；事务提交后再发，失败只记日志、不影响发货 */
    private void notifyBuyerAfterShipped(Order order) {
        Runnable action = () -> {
            try {
                notificationService.notifyUser(order.getUserId(), "ORDER_SHIPPED", "订单已发货",
                        String.format("订单 %s 已发货，物流单号 %s。",
                                order.getOrderNo(), order.getTrackingNo()),
                        "/order/" + order.getId(),
                        "order-shipped:" + order.getOrderNo());
            } catch (Exception e) {
                log.warn("订单 {} 发货成功但通知买家失败（不影响发货）：{}",
                        order.getOrderNo(), e.getMessage(), e);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    /** 取消时把库存和销量都退回去 —— SKU 行、Redis 计数器、商品汇总三处都要动 */
    private void restoreStock(Order order) {
        List<OrderItem> items = orderItemMapper.selectList(
                Wrappers.<OrderItem>lambdaQuery().eq(OrderItem::getOrderId, order.getId()));
        for (OrderItem item : items) {
            skuMapper.restoreStock(item.getSkuId(), item.getQuantity());
            stockService.release(item.getSkuId(), item.getQuantity());
            productMapper.applyRestored(item.getProductId(), item.getQuantity());
        }
    }

    /**
     * 取消/退款时退券：未过期恢复 UNUSED，过期置 EXPIRED。
     * 条件更新本身幂等；**退券失败只记日志，不阻断订单状态回滚** ——
     * 券没退成是账务小问题，订单卡在退款中是大问题。
     */
    private void restoreCoupon(Order order) {
        try {
            userCouponMapper.restoreByOrderId(order.getId());
        } catch (RuntimeException e) {
            log.warn("退还优惠券失败: orderNo={} err={}", order.getOrderNo(), e.getMessage());
        }
    }

    /**
     * 状态流转的唯一入口：先查状态机允许不允许，再改状态和时间戳。
     * 非法流转在这里被挡住（例如「已取消」的订单不能被发货）。
     *
     * ⚠️ **关键在最后那步用的是条件更新而不是 updateById**：
     * 如果写成「transition 里 updateById」，那么「读出来判断」和「写回去」之间是有窗口的 ——
     * 两个并发的支付请求会双双读到 PENDING_PAYMENT、双双通过 canTransitionTo 检查，
     * 结果一个订单产生两条支付流水。改成 {@code WHERE status = 期望值} 之后，
     * 第二个请求影响行数为 0，直接被拒。
     *
     * 这跟库存扣减用的是同一个套路（§3.8）：**把判断和修改合成一条 SQL**。
     */
    private void transition(Order order, OrderStatus target, Consumer<LocalDateTime> stampSetter) {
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

        // M32：订单关注在事务提交后投递（监听器用 AFTER_COMMIT），
        // 避免订单状态还没落库就告诉用户「已发货 / 已退款」。
        eventPublisher.publishEvent(new OrderStatusChangedEvent(
                order.getId(), order.getUserId(), current.name(), target.name()));
    }

    private String generateOrderNo() {
        return generateNo("");
    }

    private String generatePaymentNo(String prefix) {
        return generateNo(prefix);
    }

    private String generateNo(String prefix) {
        return prefix + ORDER_NO_TIME.format(LocalDateTime.now())
                + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
    }

    /** 管理端用：订单不存在就报错，不做归属校验 */
    private Order requireExists(Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BizException(ResultCode.NOT_FOUND, "订单不存在");
        }
        return order;
    }

    private OrderView view(Order order) {
        fillMerchantNames(List.of(order));
        List<OrderItem> items = orderItemMapper.selectList(
                Wrappers.<OrderItem>lambdaQuery().eq(OrderItem::getOrderId, order.getId()));
        if (OrderStatus.COMPLETED.name().equals(order.getStatus())) {
            fillReviewed(items);
        }
        fillMissingProductImages(items);
        return OrderView.full(order, OrderStatus.valueOf(order.getStatus()).label(), items);
    }

    private void fillMerchantNames(List<Order> orders) {
        if (orders.isEmpty()) return;
        // 去重后一次查回所有店铺，避免每个订单查一次
        Set<Long> merchantIds = new HashSet<>();
        for (Order order : orders) {
            if (order.getMerchantId() != null) {
                merchantIds.add(order.getMerchantId());
            }
        }
        if (merchantIds.isEmpty()) return;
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

    private Order requireOwnedByMerchant(Long merchantId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        if (order == null || merchantId == null || !merchantId.equals(order.getMerchantId())) {
            // 别家店铺的订单一律当「不存在」
            throw new BizException(ResultCode.NOT_FOUND, "订单不存在");
        }
        return order;
    }

    /** 已评价标记批量回填；空列表直接返回，避免拼出 IN () */
    private void fillReviewed(List<OrderItem> items) {
        if (items.isEmpty()) return;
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

    private Order requireOwned(Long userId, Long orderId) {
        Order order = orderMapper.selectById(orderId);
        // 别人的订单一律当「不存在」，不泄露数据存在性
        if (order == null || !userId.equals(order.getUserId())) {
            throw new BizException(ResultCode.NOT_FOUND, "订单不存在");
        }
        return order;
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
