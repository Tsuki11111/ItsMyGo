package com.tsuk1.itsmygo.controller.product;

import org.springframework.security.access.prepost.PreAuthorize;
import com.tsuk1.itsmygo.common.product.ProductBloomFilter;
import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.ResultCode;
import com.tsuk1.itsmygo.common.audit.AdminAudit;
import com.tsuk1.itsmygo.common.exception.BizException;
import com.tsuk1.itsmygo.pojo.dto.product.AdjustSkuStockRequest;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.dto.product.ProductBatchStatusRequest;
import com.tsuk1.itsmygo.pojo.dto.product.ProductCleanupReport;
import com.tsuk1.itsmygo.pojo.dto.product.ProductRequest;
import com.tsuk1.itsmygo.pojo.vo.product.ProductSkuView;
import com.tsuk1.itsmygo.pojo.dto.product.SkuSaveRequest;
import com.tsuk1.itsmygo.pojo.entity.product.Product;
import com.tsuk1.itsmygo.pojo.entity.product.ProductSku;
import com.tsuk1.itsmygo.service.product.ProductCleanupService;
import com.tsuk1.itsmygo.service.product.ProductService;
import com.tsuk1.itsmygo.service.product.ProductSkuService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 管理端：含下架商品，需 ADMIN */
@PreAuthorize("hasAuthority('admin:product:view')")
@RestController
@RequestMapping("/api/admin/products")
public class AdminProductController {

    private final ProductService productService;
    private final ProductSkuService productSkuService;
    private final ProductBloomFilter bloomFilter;
    private final ProductCleanupService productCleanupService;

    public AdminProductController(ProductService productService, ProductSkuService productSkuService,
                                  ProductBloomFilter bloomFilter,
                                  ProductCleanupService productCleanupService) {
        this.productService = productService;
        this.productSkuService = productSkuService;
        this.bloomFilter = bloomFilter;
        this.productCleanupService = productCleanupService;
    }

    @GetMapping
    public Result<PageResponse<Product>> page(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long merchantId,
            @RequestParam(required = false) Integer status,
            @RequestParam(defaultValue = "false") boolean lowStock) {
        return Result.ok(productService.pageForAdmin(
                page, size, categoryId, keyword, merchantId, status, lowStock));
    }

    @PreAuthorize("hasAuthority('admin:product:manage')")
    @PutMapping("/batch-status")
    @AdminAudit(action = "PRODUCT_BATCH_STATUS", label = "批量上下架商品", targetType = "PRODUCT")
    public Result<Integer> batchStatus(@RequestBody(required = false) ProductBatchStatusRequest request) {
        if (request == null || request.onSale() == null) {
            throw new BizException(ResultCode.BAD_REQUEST, "缺少上架状态");
        }
        return Result.ok(productService.updateStatusBatch(request.ids(), request.onSale()));
    }

    /** 给存量商品与 SKU 图片补生成缩略图；新上传/修改的图片会自动生成，这个接口用于老数据 */
    @PreAuthorize("hasAuthority('admin:product:manage')")
    @PostMapping("/backfill-thumbnails")
    @AdminAudit(action = "PRODUCT_THUMB_BACKFILL", label = "回填商品缩略图", targetType = "PRODUCT")
    public Result<Integer> backfillThumbnails() {
        return Result.ok(productService.backfillThumbnails());
    }

    @PreAuthorize("hasAuthority('admin:product:manage')")
    @PostMapping
    @AdminAudit(action = "PRODUCT_CREATE", label = "新增商品", targetType = "PRODUCT")
    public Result<Product> create(@Valid @RequestBody ProductRequest request,
                                  @RequestParam(defaultValue = "1") Long merchantId) {
        return Result.ok(productService.create(request, merchantId));
    }

    @PreAuthorize("hasAuthority('admin:product:manage')")
    @PutMapping("/{id}")
    @AdminAudit(action = "PRODUCT_UPDATE", label = "修改商品", targetType = "PRODUCT")
    public Result<Product> update(@PathVariable Long id, @Valid @RequestBody ProductRequest request) {
        return Result.ok(productService.update(id, request));
    }

    /** 手动触发一次归档/清理扫描（默认 dry-run；定时任务见 ProductCleanupJob） */
    @PreAuthorize("hasAuthority('admin:product:manage')")
    @PostMapping("/cleanup")
    @AdminAudit(action = "PRODUCT_CLEANUP", label = "商品归档清理", targetType = "PRODUCT")
    public Result<ProductCleanupReport> cleanup(@RequestParam(defaultValue = "true") boolean dryRun) {
        return Result.ok(productCleanupService.run(dryRun));
    }

    @PreAuthorize("hasAuthority('admin:product:manage')")
    @DeleteMapping("/{id}")
    @AdminAudit(action = "PRODUCT_DELETE", label = "删除商品", targetType = "PRODUCT")
    public Result<Void> delete(@PathVariable Long id) {
        productService.delete(id);
        return Result.ok();
    }

    /** 回显某商品当前的规格与 SKU，供管理端编辑表单用 */
    @GetMapping("/{id}/skus")
    public Result<ProductSkuView> skus(@PathVariable Long id) {
        return Result.ok(productSkuService.get(id));
    }

    /**
     * 保存规格与 SKU —— **整组覆盖**（规格值一改，SKU 组合集合就变了，逐个 CRUD 表达不了）。
     *
     * 已存在的 SKU 会按规格值组合匹配到原来那行，**库存保持不动**；
     * 新建的 SKU 用请求里带的 stock 作为初始值。
     * 新建的规格值请传负数临时 id，服务端插入后会改写引用 —— 详见 {@link SkuSaveRequest}。
     */
    @PreAuthorize("hasAuthority('admin:product:manage')")
    @PutMapping("/{id}/skus")
    @AdminAudit(action = "PRODUCT_SKU_SAVE", label = "保存商品规格", targetType = "PRODUCT")
    public Result<ProductSkuView> saveSkus(@PathVariable Long id,
                                           @Valid @RequestBody SkuSaveRequest request) {
        return Result.ok(productSkuService.save(id, request));
    }

    /**
     * 调整某个 SKU 的库存。
     *
     * 整组保存 SKU 时**故意不动已有行的库存**（库存该由下单/取消来改），
     * 所以补货、盘库单独走这个接口。请求带 {@code expectedStock}，
     * 期间被并发改过就拒绝，避免硬覆盖丢更新。
     */
    @PreAuthorize("hasAuthority('admin:product:manage')")
    @PutMapping("/{productId}/skus/{skuId}/stock")
    @AdminAudit(action = "SKU_STOCK_ADJUST", label = "调整 SKU 库存", targetType = "SKU")
    public Result<ProductSku> adjustStock(@PathVariable Long productId,
                                          @PathVariable Long skuId,
                                          @Valid @RequestBody AdjustSkuStockRequest request) {
        return Result.ok(productSkuService.adjustStock(
                productId, skuId, request.stock(), request.expectedStock()));
    }

    /**
     * 手工重建商品布隆过滤器。
     * 用途：有商品**没走 create 接口**入库（数据迁移、手工 SQL、导入脚本）时，
     * 它们不在过滤器里会被判为「不存在」，调一次这个接口即可修复
     * （应用重启也会自动预热，这里是不重启的补救手段）。
     */
    @PreAuthorize("hasAuthority('admin:product:manage')")
    @PostMapping("/rebuild-bloom")
    @AdminAudit(action = "PRODUCT_BLOOM_REBUILD", label = "重建商品布隆过滤器", targetType = "PRODUCT")
    public Result<Integer> rebuildBloomFilter() {
        return Result.ok(bloomFilter.rebuild());
    }
}
