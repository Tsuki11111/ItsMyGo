package com.tsuk1.itsmygo.cache;

import com.tsuk1.itsmygo.common.cache.RedisCacheHelper;
import com.tsuk1.itsmygo.common.constants.ProductConstants;
import com.tsuk1.itsmygo.entity.Product;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/** 商品详情缓存：封装商品 key、TTL 与失效入口，底层复用通用 Cache-Aside。 */
@Component
public class ProductCache {

    private final RedisCacheHelper cacheHelper;

    public ProductCache(RedisCacheHelper cacheHelper) {
        this.cacheHelper = cacheHelper;
    }

    public Product getOrLoad(Long productId, Supplier<Product> loader) {
        return cacheHelper.getOrLoad(key(productId), ProductConstants.PRODUCT_CACHE_TTL,
                Product.class, loader);
    }

    public void evict(Long productId) {
        if (productId != null) {
            cacheHelper.evict(key(productId));
        }
    }

    private String key(Long productId) {
        return ProductConstants.CACHE_KEY_PREFIX + productId;
    }
}
