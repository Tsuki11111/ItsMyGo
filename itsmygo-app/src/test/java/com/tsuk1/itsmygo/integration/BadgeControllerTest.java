package com.tsuk1.itsmygo.integration;

import com.tsuk1.itsmygo.dto.CartAddRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 顶栏角标聚合接口：一次返回购物车 / 消息未读 / 可领券计数。
 *
 * <p>加购用例不走测试事务（{@code NOT_SUPPORTED}）：角标缓存失效监听器挂的是
 * 「事务提交后」，测试事务一直回滚就永远等不到 afterCommit —— 那样测不到失效。
 * 代价是数据会真实提交；用例在 {@code finally} 里调用 {@code cleanCommittedFixtures}
 * 清掉用户 / 商品 / 分类，避免污染后面期望空库的用例。</p>
 */
class BadgeControllerTest extends ApiTestBase {

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void badgesAggregateCountsAndEvictCartCacheAfterAdd() throws Exception {
        String adminName = "badge-adm" + System.nanoTime();
        String customerName = "badge-c" + System.nanoTime();
        String admin = adminToken(adminName);
        String token = customerToken(customerName);
        long productId = 0;
        try {
            productId = createProductForTest(admin, "Badge产品", "10.00", 100);

            // 第一次读：缓存为空，回源建缓存（此时购物车是空的）
            mockMvc.perform(get("/api/badges").header("Authorization", bearer(token)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.cartCount").value(0))
                    .andExpect(jsonPath("$.data.chat.customerUnread").isNumber())
                    .andExpect(jsonPath("$.data.chat.merchantUnread").isNumber())
                    .andExpect(jsonPath("$.data.claimableCoupons").isNumber());

            mockMvc.perform(post("/api/cart/items")
                            .header("Authorization", bearer(token))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    new CartAddRequest(productId, defaultSkuId(productId), 2))))
                    .andExpect(status().isOk());

            // 加购已自动提交并触发监听器删缓存；再读必须回源拿到 2，读到 0 说明失效没生效
            mockMvc.perform(get("/api/badges").header("Authorization", bearer(token)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.cartCount").value(2));
        } finally {
            cleanCommittedFixtures(List.of(adminName, customerName), List.of(productId));
        }
    }

    @Test
    void badgesRequireLogin() throws Exception {
        mockMvc.perform(get("/api/badges")).andExpect(status().isUnauthorized());
    }
}
