package com.tsuk1.itsmygo.runner;

import com.tsuk1.itsmygo.cache.ProductBloomFilter;
import com.tsuk1.itsmygo.entity.Product;
import com.tsuk1.itsmygo.mapper.ProductMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Slf4j
@Component
public class ProductBloomFilterWarmupRunner implements ApplicationRunner {

    private final ProductMapper productMapper;
    private final ProductBloomFilter productBloomFilter;

    public ProductBloomFilterWarmupRunner(ProductMapper productMapper, ProductBloomFilter productBloomFilter) {
        this.productMapper = productMapper;
        this.productBloomFilter = productBloomFilter;
    }

    /**
     * 启动时把库里已有的商品 ID 灌进去。
     * 不做这一步，重启后（或 Redis 过期后）过滤器是空的，
     * 会**把所有请求都判为「不存在」** —— 比没有过滤器还糟。
     */
    @Override
    @Transactional(readOnly = true)
    public void run(ApplicationArguments args) {
        try {
            List<Product> products = productMapper.selectList(null);
            if (products.isEmpty()) {
                return;
            }
            for (Product product : products) {
                productBloomFilter.add(product.getId());
            }
            log.info("布隆过滤器已预热 {} 个商品 ID", products.size());
        } catch (Exception e) {
            // 预热失败不该拦住应用启动；之后新商品仍会被增量加入
            log.warn("布隆过滤器预热失败，将退化为不放行过滤: {}", e.getMessage());
        }
    }
}
