package com.tsuk1.itsmygo.service.order.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.TransactionCallbacks;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.common.order.OrderCreateProperties;
import com.tsuk1.itsmygo.common.order.OrderCreatedMqPublisher;
import com.tsuk1.itsmygo.pojo.dto.order.CreateOrderRequest;
import com.tsuk1.itsmygo.pojo.entity.address.Address;
import com.tsuk1.itsmygo.pojo.entity.cart.CartItem;
import com.tsuk1.itsmygo.pojo.entity.coupon.UserCoupon;
import com.tsuk1.itsmygo.pojo.entity.merchant.Merchant;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;
import com.tsuk1.itsmygo.pojo.entity.order.OrderStatus;
import com.tsuk1.itsmygo.pojo.entity.product.Product;
import com.tsuk1.itsmygo.pojo.entity.product.ProductSku;
import com.tsuk1.itsmygo.pojo.vo.order.CheckoutView;
import com.tsuk1.itsmygo.pojo.vo.order.OrderView;
import com.tsuk1.itsmygo.mapper.address.AddressMapper;
import com.tsuk1.itsmygo.mapper.cart.CartItemMapper;
import com.tsuk1.itsmygo.mapper.merchant.MerchantMapper;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.mapper.product.ProductMapper;
import com.tsuk1.itsmygo.mapper.product.ProductSkuMapper;
import com.tsuk1.itsmygo.mapper.coupon.UserCouponMapper;
import com.tsuk1.itsmygo.service.order.OrderSettlementService;
import com.tsuk1.itsmygo.service.product.StockService;
import com.tsuk1.itsmygo.common.constants.ProductConstants;
import com.tsuk1.itsmygo.common.constants.CouponConstants;
import com.tsuk1.itsmygo.common.constants.MerchantConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 下单：校验 → 按店铺拆单、算钱、验券 → Redis 预扣 → 落占位订单。
 *
 * <p>数据库扣库存 / 占用券 / 清购物车不在这一步，而是由
 * {@link OrderSettlementService} 在补账阶段完成（异步 MQ 或同步降级都走它），
 * 这样下单请求不用等 SKU 行更新，落占位单即可返回。</p>
 */
@Slf4j
@Service
public class OrderCreationService {

    private final OrderTokenService tokenService;
    private final AddressMapper addressMapper;
    private final CartItemMapper cartItemMapper;
    private final ProductMapper productMapper;
    private final ProductSkuMapper skuMapper;
    private final MerchantMapper merchantMapper;
    private final OrderMapper orderMapper;
    private final OrderItemMapper orderItemMapper;
    private final UserCouponMapper userCouponMapper;
    private final StockService stockService;
    private final OrderCreateProperties orderCreateProperties;
    private final OrderCreatedMqPublisher orderCreatedMqPublisher;
    private final OrderSettlementService orderSettlementService;
    private final OrderNoGenerator orderNoGenerator;

    public OrderCreationService(OrderTokenService tokenService,
                                AddressMapper addressMapper,
                                CartItemMapper cartItemMapper,
                                ProductMapper productMapper,
                                ProductSkuMapper skuMapper,
                                MerchantMapper merchantMapper,
                                OrderMapper orderMapper,
                                OrderItemMapper orderItemMapper,
                                UserCouponMapper userCouponMapper,
                                StockService stockService,
                                OrderCreateProperties orderCreateProperties,
                                OrderCreatedMqPublisher orderCreatedMqPublisher,
                                OrderSettlementService orderSettlementService,
                                OrderNoGenerator orderNoGenerator) {
        this.tokenService = tokenService;
        this.addressMapper = addressMapper;
        this.cartItemMapper = cartItemMapper;
        this.productMapper = productMapper;
        this.skuMapper = skuMapper;
        this.merchantMapper = merchantMapper;
        this.orderMapper = orderMapper;
        this.orderItemMapper = orderItemMapper;
        this.userCouponMapper = userCouponMapper;
        this.stockService = stockService;
        this.orderCreateProperties = orderCreateProperties;
        this.orderCreatedMqPublisher = orderCreatedMqPublisher;
        this.orderSettlementService = orderSettlementService;
        this.orderNoGenerator = orderNoGenerator;
    }

    /**
     * 下单入口，整体分三步：
     * 1. 先消费「提交令牌」，挡住重复提交；
     * 2. 执行业务逻辑 doCreate（校验、算钱、Redis 预扣、落占位订单）；
     * 3. 注册事务回调：事务最终回滚时，把令牌和预扣的库存还回去。
     *
     * <p>为什么用事务回调而不是只靠 try/catch：方法正常返回后，
     * Spring 提交事务时仍可能失败，那种异常不会进入这里的 catch。</p>
     */
    @Transactional
    public CheckoutView create(Long userId, CreateOrderRequest request) {
        // 令牌校验放在最前面：重复提交在这里就被挡住，一个字节的业务逻辑都不会执行
        tokenService.consume(userId, request.token());

        // 提交阶段失败（业务方法已返回、代理提交时才报错）不会进下面的 catch，
        // 所以令牌归还也挂到事务回滚回调上；restore 是幂等的。
        TransactionCallbacks.afterRollback(() -> tokenService.restore(userId, request.token()));

        try {
            return doCreate(userId, request);
        } catch (RuntimeException e) {
            // 注意：这是「业务失败」，不是「重复提交」——令牌要还回去
            tokenService.restore(userId, request.token());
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
        TransactionCallbacks.afterRollback(releaseReserved);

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
            if (product == null || !Integer.valueOf(ProductConstants.ON_SALE).equals(product.getStatus())) {
                throw new BizException(ResultCode.BAD_REQUEST,
                        fromCart ? "商品已下架，请先移出购物车" : "商品已下架");
            }
            ProductSku sku = skus.get(line.skuId());
            if (sku == null || !line.productId().equals(sku.getProductId())) {
                throw new BizException(ResultCode.BAD_REQUEST, "商品规格不存在，请重新选择");
            }
            if (!Integer.valueOf(ProductConstants.ON_SALE).equals(sku.getStatus())) {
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
            if (merchant == null || !MerchantConstants.ACTIVE.equals(merchant.getStatus())) {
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
        if (CouponConstants.TYPE_RATE.equals(coupon.getDiscountType())) {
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

    /**
     * 同步段只做 Redis 预扣（挡并发）；**数据库条件扣减在补账阶段完成**
     * （{@link OrderSettlementService}，异步 MQ 或同步降级都走它）。
     */
    private void reserveStock(ProductSku sku, int quantity, Map<Long, Integer> reserved) {
        if (!stockService.tryReserve(sku.getId(), quantity)) {
            throw new BizException(ResultCode.BAD_REQUEST, "库存不足");
        }
        reserved.merge(sku.getId(), quantity, Integer::sum);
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
            order.setOrderNo(orderNoGenerator.nextOrderNo());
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
            if (!CouponConstants.UNUSED.equals(coupon.getStatus())) {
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
    }

    private List<OrderLine> selectedCartLines(Long userId) {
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
}
