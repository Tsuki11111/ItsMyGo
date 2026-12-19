package com.tsuk1.itsmygo.task;

import com.tsuk1.itsmygo.cache.ProductBloomFilter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class ProductBloomFilterRefreshJob {

    private final ProductBloomFilter productBloomFilter;

    public ProductBloomFilterRefreshJob(ProductBloomFilter productBloomFilter) {
        this.productBloomFilter = productBloomFilter;
    }

    /**
     * 兜底：即使有人手工插库后忘了调重建接口，每天也会自动修一次。
     *
     * ⚠️ 多实例部署时这个任务会在每个实例上各跑一遍。目前项目是单体所以无所谓；
     * 将来上多实例要么加分布式锁，要么只在指定实例上执行。
     */
    @Scheduled(cron = "0 17 4 * * ?")
    public void scheduledRebuild() {
        try {
            productBloomFilter.rebuild();
        } catch (Exception e) {
            // 定时任务抛异常会让后续调度静默失效，这里必须自己兜住
            log.error("定时重建布隆过滤器失败", e);
        }
    }
}
