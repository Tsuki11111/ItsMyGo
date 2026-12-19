package com.tsuk1.itsmygo.service.cart.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.cart.CartChangedEvent;
import com.tsuk1.itsmygo.common.cart.CartCountCache;
import com.tsuk1.itsmygo.common.cart.CartCountSnapshot;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.cart.CartAddRequest;
import com.tsuk1.itsmygo.pojo.vo.cart.CartCountView;
import com.tsuk1.itsmygo.pojo.vo.cart.CartItemView;
import com.tsuk1.itsmygo.pojo.dto.cart.CartUpdateRequest;
import com.tsuk1.itsmygo.pojo.vo.cart.CartView;
import com.tsuk1.itsmygo.pojo.entity.cart.CartItem;
import com.tsuk1.itsmygo.pojo.entity.merchant.Merchant;
import com.tsuk1.itsmygo.pojo.entity.product.Product;
import com.tsuk1.itsmygo.pojo.entity.product.ProductSku;
import com.tsuk1.itsmygo.mapper.cart.CartItemMapper;
import com.tsuk1.itsmygo.mapper.merchant.MerchantMapper;
import com.tsuk1.itsmygo.mapper.product.ProductMapper;
import com.tsuk1.itsmygo.mapper.product.ProductSkuMapper;
import com.tsuk1.itsmygo.service.cart.CartService;
import com.tsuk1.itsmygo.common.constants.CartConstants;
import com.tsuk1.itsmygo.common.constants.ProductConstants;
import com.tsuk1.itsmygo.common.constants.MerchantConstants;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class CartServiceImpl implements CartService {

    private final CartItemMapper cartItemMapper;
    private final ProductMapper productMapper;
    private final ProductSkuMapper skuMapper;
    private final MerchantMapper merchantMapper;
    private final CartCountCache cartCountCache;
    private final ApplicationEventPublisher eventPublisher;

    public CartServiceImpl(CartItemMapper cartItemMapper, ProductMapper productMapper,
                           ProductSkuMapper skuMapper, MerchantMapper merchantMapper,
                           CartCountCache cartCountCache, ApplicationEventPublisher eventPublisher) {
        this.cartItemMapper = cartItemMapper;
        this.productMapper = productMapper;
        this.skuMapper = skuMapper;
        this.merchantMapper = merchantMapper;
        this.cartCountCache = cartCountCache;
        this.eventPublisher = eventPublisher;
    }

    @Override
    public CartView list(Long userId) {
        List<CartItem> items = cartItemMapper.selectList(Wrappers.<CartItem>lambdaQuery()
                .eq(CartItem::getUserId, userId)
                .orderByDesc(CartItem::getId));
        return buildView(items);
    }

    @Override
    public CartCountView count(Long userId) {
        long count = cartCountCache.count(userId, () -> loadCountSnapshot(userId));
        return new CartCountView(count);
    }

    @Override
    public CartView add(Long userId, CartAddRequest request) {
        Product product = productMapper.selectById(request.productId());
        if (product == null || !Integer.valueOf(ProductConstants.ON_SALE).equals(product.getStatus())) {
            throw new BizException(ResultCode.NOT_FOUND, "商品不存在或已下架");
        }
        requireActiveMerchant(product.getMerchantId());
        ProductSku sku = requireSkuOf(request.skuId(), product.getId());
        if (request.quantity() > sku.getStock()) {
            throw new BizException(ResultCode.BAD_REQUEST, "库存不足");
        }

        cartItemMapper.addQuantity(userId, product.getId(), sku.getId(), request.quantity());
        eventPublisher.publishEvent(new CartChangedEvent(userId));
        return list(userId);
    }

    @Override
    public CartView update(Long userId, Long itemId, CartUpdateRequest request) {
        CartItem item = requireOwned(userId, itemId);

        Product product = productMapper.selectById(item.getProductId());
        if (product == null || !Integer.valueOf(ProductConstants.ON_SALE).equals(product.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "商品已下架，无法修改数量");
        }
        requireActiveMerchant(product.getMerchantId());
        ProductSku sku = requireSkuOf(item.getSkuId(), item.getProductId());
        if (request.quantity() > sku.getStock()) {
            throw new BizException(ResultCode.BAD_REQUEST, "库存不足");
        }

        item.setQuantity(Math.min(request.quantity(), CartConstants.MAX_QUANTITY));
        item.setSelected(Boolean.TRUE.equals(request.selected()) ? 1 : 0);
        cartItemMapper.updateById(item);
        eventPublisher.publishEvent(new CartChangedEvent(userId));
        return list(userId);
    }

    @Override
    public CartView remove(Long userId, Long itemId) {
        requireOwned(userId, itemId);
        cartItemMapper.deleteById(itemId);
        eventPublisher.publishEvent(new CartChangedEvent(userId));
        return list(userId);
    }

    /** 只取角标需要的两列：总数 = 各行数量之和，明细供重建 Hash 的 sku 字段 */
    private CartCountSnapshot loadCountSnapshot(Long userId) {
        List<CartItem> rows = cartItemMapper.selectList(Wrappers.<CartItem>lambdaQuery()
                .select(CartItem::getSkuId, CartItem::getQuantity)
                .eq(CartItem::getUserId, userId));
        Map<Long, Integer> skuQuantities = new LinkedHashMap<>(rows.size());
        long total = 0;
        for (CartItem row : rows) {
            total += row.getQuantity();
            skuQuantities.put(row.getSkuId(), row.getQuantity());
        }
        return new CartCountSnapshot(total, skuQuantities);
    }

    /**
     * 组装视图：购物车行 + 商品与 SKU 的当前信息。
     * 商品和 SKU 各按 id **批量**查一次再内存拼装，避免逐行查库（N+1）。
     */
    private CartView buildView(List<CartItem> items) {
        if (items.isEmpty()) {
            return new CartView(List.of(), BigDecimal.ZERO);
        }

        // 商品 / SKU / 店铺各批量查一次，避免逐行查库（N+1）
        Set<Long> productIds = new HashSet<>();
        Set<Long> skuIds = new HashSet<>();
        for (CartItem item : items) {
            productIds.add(item.getProductId());
            skuIds.add(item.getSkuId());
        }
        Map<Long, Product> products = new HashMap<>();
        for (Product product : productMapper.selectByIds(productIds)) {
            products.put(product.getId(), product);
        }
        Map<Long, ProductSku> skus = new HashMap<>();
        for (ProductSku sku : skuMapper.selectByIds(skuIds)) {
            skus.put(sku.getId(), sku);
        }

        Set<Long> merchantIds = new HashSet<>();
        for (Product product : products.values()) {
            if (product.getMerchantId() != null) {
                merchantIds.add(product.getMerchantId());
            }
        }
        Map<Long, Merchant> merchants = new HashMap<>();
        if (!merchantIds.isEmpty()) {
            for (Merchant merchant : merchantMapper.selectByIds(merchantIds)) {
                merchants.put(merchant.getId(), merchant);
            }
        }

        BigDecimal selectedTotal = BigDecimal.ZERO;
        List<CartItemView> views = new ArrayList<>(items.size());

        for (CartItem item : items) {
            Product product = products.get(item.getProductId());
            ProductSku sku = skus.get(item.getSkuId());
            boolean selected = item.getSelected() == 1;

            // 商品或规格没了：**不隐藏这一行**，让用户自己看到并删掉，比静默消失好
            if (product == null || sku == null) {
                views.add(new CartItemView(item.getId(), item.getProductId(), item.getSkuId(),
                        product == null ? "商品已删除" : product.getName(),
                        product == null ? "" : product.getMainImage(),
                        sku == null ? "" : sku.getSpecText(),
                        BigDecimal.ZERO, 0, item.getQuantity(), BigDecimal.ZERO,
                        selected, false, false, null, "", false));
                continue;
            }

            Merchant merchant = merchants.get(product.getMerchantId());
            boolean merchantActive = merchant != null && MerchantConstants.ACTIVE.equals(merchant.getStatus());

            // 商品、规格、店铺三者都正常才算在售
            boolean onSale = Integer.valueOf(ProductConstants.ON_SALE).equals(product.getStatus())
                    && Integer.valueOf(ProductConstants.ON_SALE).equals(sku.getStatus())
                    && merchantActive;
            boolean available = onSale && sku.getStock() >= item.getQuantity();
            BigDecimal subtotal = sku.getPrice().multiply(BigDecimal.valueOf(item.getQuantity()));

            if (selected && available) {
                selectedTotal = selectedTotal.add(subtotal);
            }

            String image = StringUtils.hasText(sku.getImage()) ? sku.getImage() : product.getMainImage();

            views.add(new CartItemView(item.getId(), item.getProductId(), item.getSkuId(),
                    product.getName(), image, sku.getSpecText(),
                    sku.getPrice(), sku.getStock(), item.getQuantity(), subtotal,
                    selected, onSale, available,
                    product.getMerchantId(),
                    merchant == null ? "" : merchant.getName(), merchantActive));
        }

        return new CartView(views, selectedTotal);
    }

    private void requireActiveMerchant(Long merchantId) {
        Merchant merchant = merchantId == null ? null : merchantMapper.selectById(merchantId);
        if (merchant == null || !MerchantConstants.ACTIVE.equals(merchant.getStatus())) {
            throw new BizException(ResultCode.NOT_FOUND, "店铺不存在或已停用");
        }
    }

    /** SKU 必须存在、属于这个商品、且在售 —— 三者缺一都不该进购物车 */
    private ProductSku requireSkuOf(Long skuId, Long productId) {
        ProductSku sku = skuMapper.selectById(skuId);
        if (sku == null || !productId.equals(sku.getProductId())) {
            throw new BizException(ResultCode.NOT_FOUND, "商品规格不存在");
        }
        if (!Integer.valueOf(ProductConstants.ON_SALE).equals(sku.getStatus())) {
            throw new BizException(ResultCode.BAD_REQUEST, "该规格已停售");
        }
        return sku;
    }

    /** 越权校验的唯一出口：别人的购物车行一律当「不存在」 */
    private CartItem requireOwned(Long userId, Long itemId) {
        CartItem item = cartItemMapper.selectById(itemId);
        if (item == null || !userId.equals(item.getUserId())) {
            throw new BizException(ResultCode.NOT_FOUND, "购物车项不存在");
        }
        return item;
    }
}
