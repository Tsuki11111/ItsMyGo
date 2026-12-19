package com.tsuk1.itsmygo.cache;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.entity.Product;
import com.tsuk1.itsmygo.mapper.ProductMapper;
import com.tsuk1.itsmygo.common.constants.ProductConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 商品布隆过滤器 —— 挡「查不存在的商品」这类请求，防缓存穿透。
 *
 * 缓存穿透与缓存击穿是两回事：击穿是**热 key 过期**导致并发回源；
 * 穿透是查询**压根不存在的数据**，缓存永远不命中，每次都打数据库。
 *
 * 布隆过滤器的特性：说「不存在」一定准，说「存在」有小概率误判（假阳性）。
 * 所以它只能用来**挡掉确定不存在的请求**，命中的仍要正常查库。
 *
 * 用 Redis bitmap 自己实现（而不是 Guava 本地布隆过滤器）：
 * 本地布隆过滤器在**多实例部署下各存一份**，商品上下架后无法同步，
 * 且重启就丢。放 Redis 里天然是分布式共享的。
 *
 * 误判率：{@code BIT_SIZE} = 2^20 位（128 KB），商品数远小于此，
 * 配 6 个 hash 函数，万级商品量下误判率在千分之一量级，够用。
 */
@Slf4j
@Component
public class ProductBloomFilter {

    /** 一次往返把 6 个 bit 全写上并续期，避免 6 次网络调用。ARGV[1] 是 TTL，其后是各位的偏移 */
    private static final RedisScript<List> ADD_SCRIPT = new DefaultRedisScript<>("""
            -- 先续期，再把每个偏移位置的 bit 置 1
            redis.call('EXPIRE', KEYS[1], ARGV[1])
            for i = 2, #ARGV do
                redis.call('SETBIT', KEYS[1], ARGV[i], 1)
            end
            return {1}
            """, List.class);

    private static final RedisScript<List> MIGHT_CONTAIN_SCRIPT = new DefaultRedisScript<>("""
            -- 只要有一个 bit 是 0，就说明「一定没加过」
            for i = 1, #ARGV do
                if redis.call('GETBIT', KEYS[1], ARGV[i]) == 0 then
                    return {0}
                end
            end
            -- 所有 bit 都是 1：可能加过（布隆过滤器允许小概率误判）
            return {1}
            """, List.class);

    private final StringRedisTemplate redisTemplate;
    private final ProductMapper productMapper;

    public ProductBloomFilter(StringRedisTemplate redisTemplate, ProductMapper productMapper) {
        this.redisTemplate = redisTemplate;
        this.productMapper = productMapper;
    }

    public void add(Long productId) {
        if (productId == null) {
            return;
        }
        addTo(ProductConstants.BLOOM_KEY, productId);
    }

    /** @return false 表示**一定不存在**（可以放心拒掉）；true 只是「可能存在」，仍需查库 */
    public boolean mightContain(Long productId) {
        if (productId == null) {
            return false;
        }
        List<String> values = new ArrayList<>(ProductConstants.BLOOM_HASH_COUNT);
        for (int i = 0; i < ProductConstants.BLOOM_HASH_COUNT; i++) {
            values.add(String.valueOf(bitOffset(productId, i)));
        }
        List<?> result = redisTemplate.execute(MIGHT_CONTAIN_SCRIPT, List.of(ProductConstants.BLOOM_KEY), values.toArray());
        return result != null && !result.isEmpty() && "1".equals(String.valueOf(result.get(0)));
    }

    /**
     * 全量重建 —— 用于「有商品没走 create 接口入库」的场景（数据迁移、手工 SQL、导入脚本）。
     *
     * **建到临时 key 再 RENAME 切换，绝不能「先删再建」**：
     * 先删的话，重建完成前过滤器是空的，那一小段时间里**所有商品都会被判为「不存在」**，
     * 比不重建还糟。
     */
    public int rebuild() {
        String tempKey = ProductConstants.BLOOM_KEY + ":rebuilding";
        redisTemplate.delete(tempKey);

        int total = 0;
        long lastId = 0;
        while (true) {
            // 按主键游标分批取，避免一次性把全表读进内存
            List<Product> batch = productMapper.selectList(Wrappers.<Product>lambdaQuery()
                    .select(Product::getId)
                    .gt(Product::getId, lastId)
                    .orderByAsc(Product::getId)
                    .last("LIMIT 1000"));
            if (batch.isEmpty()) {
                break;
            }
            for (Product product : batch) {
                addTo(tempKey, product.getId());
                lastId = product.getId();
                total++;
            }
        }

        if (total > 0) {
            redisTemplate.rename(tempKey, ProductConstants.BLOOM_KEY);   // 原子切换
        } else {
            redisTemplate.delete(tempKey);
        }
        log.info("布隆过滤器重建完成，共 {} 个商品 ID", total);
        return total;
    }

    private void addTo(String key, Long productId) {
        List<String> values = new ArrayList<>(ProductConstants.BLOOM_HASH_COUNT + 1);
        values.add(String.valueOf(ProductConstants.BLOOM_TTL.toSeconds()));
        for (int i = 0; i < ProductConstants.BLOOM_HASH_COUNT; i++) {
            values.add(String.valueOf(bitOffset(productId, i)));
        }
        redisTemplate.execute(ADD_SCRIPT, List.of(key), values.toArray());
    }

    /**
     * 把商品 ID 映射到 bitmap 上的第几个 bit。
     *
     * <p>同一个 ID + 同一个 seed 每次算出来都一样，所以「加过」的 ID 一定能被查出来。
     * 不同 seed 得到不同位置，一个 ID 占 6 个 bit。</p>
     *
     * <p>下面的位运算是 MurmurHash3 的混合函数，作用只是**把相邻的商品 ID 尽量打散**，
     * 避免它们落在相近的位置上。不需要推导细节，可以当成一个「打散数字」的黑盒。</p>
     */
    private long bitOffset(Long productId, int seed) {
        long h = productId + (long) seed * 0x9E3779B97F4A7C15L;
        h ^= (h >>> 33);
        h *= 0xff51afd7ed558ccdL;
        h ^= (h >>> 33);
        h *= 0xc4ceb9fe1a85ec53L;
        h ^= (h >>> 33);
        return Math.abs(h % ProductConstants.BLOOM_BIT_SIZE);
    }
}
