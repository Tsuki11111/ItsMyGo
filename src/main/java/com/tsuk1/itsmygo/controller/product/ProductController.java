package com.tsuk1.itsmygo.controller.product;

import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.pojo.vo.product.BrandView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.vo.product.StockView;
import com.tsuk1.itsmygo.pojo.entity.product.Product;
import com.tsuk1.itsmygo.service.product.ProductService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 顾客端：只看上架商品，无需登录 */
@RestController
@RequestMapping("/api/products")
public class ProductController {

    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    @GetMapping
    public Result<PageResponse<Product>> page(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String keyword,
            /** 品牌专区用：按商品品牌精确筛选 */
            @RequestParam(required = false) String brand,
            /** 店铺主页用：只看该商户的商品 */
            @RequestParam(required = false) Long merchantId) {
        // 顾客端只展示 ACTIVE 店铺的商品
        return Result.ok(productService.page(
                page, size, categoryId, keyword, brand, true, merchantId, true));
    }

    /** 品牌专区：在售商品的品牌与数量 */
    @GetMapping("/brands")
    public Result<List<BrandView>> brands() {
        return Result.ok(productService.brands());
    }

    @GetMapping("/{id}")
    public Result<Product> detail(@PathVariable Long id) {
        return Result.ok(productService.detailForCustomer(id));
    }

    /** 实时库存：数据来自 Redis 计数器，不查库、也不受商品详情缓存影响 */
    @GetMapping("/{id}/stock")
    public Result<StockView> stock(@PathVariable Long id) {
        return Result.ok(productService.stockForCustomer(id));
    }
}
