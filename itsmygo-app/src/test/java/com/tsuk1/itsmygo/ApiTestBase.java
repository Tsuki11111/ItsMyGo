package com.tsuk1.itsmygo;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.common.RedisCacheHelper;
import com.tsuk1.itsmygo.pojo.dto.category.CategoryRequest;
import com.tsuk1.itsmygo.pojo.dto.auth.LoginRequest;
import com.tsuk1.itsmygo.pojo.dto.merchant.MerchantRequest;
import com.tsuk1.itsmygo.pojo.dto.product.ProductRequest;
import com.tsuk1.itsmygo.pojo.dto.auth.RegisterRequest;
import com.tsuk1.itsmygo.pojo.entity.address.Address;
import com.tsuk1.itsmygo.pojo.entity.cart.CartItem;
import com.tsuk1.itsmygo.pojo.entity.category.Category;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.pojo.entity.order.OrderItem;
import com.tsuk1.itsmygo.pojo.entity.order.Payment;
import com.tsuk1.itsmygo.pojo.entity.product.Product;
import com.tsuk1.itsmygo.pojo.entity.product.ProductSku;
import com.tsuk1.itsmygo.pojo.entity.user.User;
import com.tsuk1.itsmygo.mapper.address.AddressMapper;
import com.tsuk1.itsmygo.mapper.cart.CartItemMapper;
import com.tsuk1.itsmygo.mapper.category.CategoryMapper;
import com.tsuk1.itsmygo.mapper.order.OrderItemMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.mapper.order.PaymentMapper;
import com.tsuk1.itsmygo.mapper.product.ProductMapper;
import com.tsuk1.itsmygo.mapper.product.ProductSkuMapper;
import com.tsuk1.itsmygo.mapper.user.UserMapper;
import com.tsuk1.itsmygo.common.constants.RoleConstants;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
abstract class ApiTestBase {

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected UserMapper userMapper;

    @Autowired
    protected ProductSkuMapper productSkuMapper;

    @Autowired
    protected ProductMapper productMapper;

    @Autowired
    protected CategoryMapper categoryMapper;

    @Autowired
    protected CartItemMapper cartItemMapper;

    @Autowired
    protected OrderMapper orderMapper;

    @Autowired
    protected OrderItemMapper orderItemMapper;

    @Autowired
    protected PaymentMapper paymentMapper;

    @Autowired
    protected AddressMapper addressMapper;

    @Autowired
    protected PasswordEncoder passwordEncoder;

    @Autowired
    protected StringRedisTemplate redisTemplate;

    /**
     * 清掉跨用例共享的状态。
     *
     * - **缓存与限流计数都不参与数据库事务回滚** —— 测试 A 留下的分类树缓存，
     *   或者打满的注册计数，都会让测试 B 莫名其妙地失败。
     * - 放在造数据的方法里而不是只靠 `@BeforeEach`：**每次真正要打接口前都清一次**，
     *   比依赖生命周期回调的时机更可靠（`@TestPropertySource` 在抽象父类上就没能生效）。
     */
    protected void resetRateLimits() {
        var rateKeys = redisTemplate.keys("its-my-go:rate:*");
        if (rateKeys != null && !rateKeys.isEmpty()) {
            redisTemplate.delete(rateKeys);
        }
    }

    /** 走注册接口造一个顾客，返回 token */
    protected String customerToken(String username) throws Exception {
        resetRateLimits();
        String body = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new RegisterRequest(username, "secret123", null))))
                .andReturn().getResponse().getContentAsString();
        return tokenFrom(body);
    }

    /** 注册接口只出顾客，管理员只能直接落库造，再登录取 token */
    protected String adminToken(String username) throws Exception {
        resetRateLimits();
        User admin = new User();
        admin.setUsername(username);
        admin.setPassword(passwordEncoder.encode("secret123"));
        admin.setNickname("admin");
        admin.setPhone("");
        admin.setStatus(1);
        admin.setRole(RoleConstants.ADMIN);
        userMapper.insert(admin);

        String body = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(username, "secret123"))))
                .andReturn().getResponse().getContentAsString();
        return tokenFrom(body);
    }

    protected String bearer(String token) {
        return "Bearer " + token;
    }

    /**
     * 商品的**默认 SKU** id（无规格的那条）。
     *
     * 加购和下单都要求传 skuId，而测试通常是先建商品再操作的 ——
     * 与其在每个测试里查一遍，不如统一从这里拿。
     * 拿不到说明商品没铺 SKU（`create` 会自动建，直插库的才会漏），直接炸掉比默默用错 id 好。
     */
    protected long defaultSkuId(long productId) {
        ProductSku sku = productSkuMapper.selectOne(Wrappers.<ProductSku>lambdaQuery()
                .eq(ProductSku::getProductId, productId)
                .eq(ProductSku::getSpecValueIds, ""));
        if (sku == null) {
            throw new IllegalStateException("商品 " + productId + " 没有默认 SKU —— 数据没铺开？");
        }
        return sku.getId();
    }

    /**
     * 走管理端接口造一个上架商品（自动带分类与默认 SKU）。
     * 收藏/足迹/评价这些顾客侧功能都需要先有商品，统一放这里免得每处抄一遍。
     */
    protected long createProductForTest(String adminToken, String name, String price, int stock) throws Exception {
        String catBody = mockMvc.perform(post("/api/admin/categories")
                        .header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CategoryRequest(null, "C" + name + System.nanoTime(), 0, true))))
                .andReturn().getResponse().getContentAsString();
        long categoryId = objectMapper.readTree(catBody).path("data").path("id").asLong();

        String body = mockMvc.perform(post("/api/admin/products")
                        .header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ProductRequest(
                                categoryId, name, "sub", "", new BigDecimal(price), stock, "", true))))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).path("data").path("id").asLong();
    }

    /**
     * 造一个已审核通过的商家：注册顾客 → 提交入驻 → 平台通过。
     * 返回的仍是顾客注册时拿到的 token —— 授权按数据库实时计算，
     * 审核通过后同一个 token 就能访问 /api/merchant/**。
     */
    protected MerchantSession merchantSession(String username, String shopName) throws Exception {
        String customer = customerToken(username);
        String applyBody = mockMvc.perform(post("/api/merchant-apply")
                        .header("Authorization", bearer(customer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new MerchantRequest(
                                shopName, "", "测试店铺", "店主", "13800000000"))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long merchantId = objectMapper.readTree(applyBody).path("data").path("id").asLong();

        String admin = adminToken("adm" + System.nanoTime());
        mockMvc.perform(post("/api/admin/merchants/" + merchantId + "/approve")
                        .header("Authorization", bearer(admin)))
                .andExpect(status().isOk());
        return new MerchantSession(customer, merchantId);
    }

    protected record MerchantSession(String token, long merchantId) {
    }

    /**
     * 清理「非事务用例」真实提交的数据。
     *
     * <p>{@code @Transactional(propagation = NOT_SUPPORTED)} 的用例要验证「事务提交后」的
     * 缓存失效，数据不会被测试事务回滚。不清理的话，后面期望空库的用例
     * （商品 / 分类列表断言 total）会被这些残留数据污染，重复跑全量必失败。</p>
     *
     * <p>删除顺序必须从子到父：订单项 / 支付 → 订单 → 地址 → 购物车 → SKU → 商品 →
     * 分类 → 用户；最后清掉不跟数据库事务回滚的 Redis 分类树缓存和购物车角标缓存。</p>
     */
    protected void cleanCommittedFixtures(Collection<String> usernames,
                                          Collection<Long> productIds) {
        List<User> users = usernames.isEmpty() ? List.of()
                : userMapper.selectList(Wrappers.<User>lambdaQuery()
                        .in(User::getUsername, usernames));
        List<Long> userIds = users.stream().map(User::getId).toList();
        List<Long> validProductIds = productIds.stream()
                .filter(id -> id != null && id > 0)
                .toList();

        if (!userIds.isEmpty()) {
            // 下单用例会真实提交订单：先删订单项 / 支付，再删订单本身
            List<Long> orderIds = orderMapper.selectList(Wrappers.<Order>lambdaQuery()
                            .in(Order::getUserId, userIds))
                    .stream().map(Order::getId).toList();
            if (!orderIds.isEmpty()) {
                orderItemMapper.delete(Wrappers.<OrderItem>lambdaQuery()
                        .in(OrderItem::getOrderId, orderIds));
                paymentMapper.delete(Wrappers.<Payment>lambdaQuery()
                        .in(Payment::getOrderId, orderIds));
                orderMapper.deleteBatchIds(orderIds);
            }
            addressMapper.delete(Wrappers.<Address>lambdaQuery()
                    .in(Address::getUserId, userIds));
            cartItemMapper.delete(Wrappers.<CartItem>lambdaQuery()
                    .in(CartItem::getUserId, userIds));
        }
        List<Long> categoryIds = List.of();
        if (!validProductIds.isEmpty()) {
            cartItemMapper.delete(Wrappers.<CartItem>lambdaQuery()
                    .in(CartItem::getProductId, validProductIds));
            categoryIds = productMapper.selectBatchIds(validProductIds).stream()
                    .map(Product::getCategoryId)
                    .filter(id -> id != null && id > 0)
                    .distinct()
                    .toList();
            productSkuMapper.delete(Wrappers.<ProductSku>lambdaQuery()
                    .in(ProductSku::getProductId, validProductIds));
            productMapper.deleteBatchIds(validProductIds);
        }
        if (!categoryIds.isEmpty()) {
            categoryMapper.deleteBatchIds(categoryIds);
        }
        if (!userIds.isEmpty()) {
            userMapper.deleteBatchIds(userIds);
        }

        redisTemplate.delete(RedisCacheHelper.key("category:tree"));
        for (Long userId : userIds) {
            // 与 CartCountCache 的 key 前缀一致；用户删了缓存也要一起清
            redisTemplate.delete("its-my-go:cart:count:" + userId);
        }
    }

    private String tokenFrom(String responseBody) {
        return objectMapper.readTree(responseBody).path("data").path("token").asText();
    }
}
