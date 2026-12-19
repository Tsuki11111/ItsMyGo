package com.tsuk1.itsmygo.pojo.vo;

import com.tsuk1.itsmygo.pojo.entity.ProductSku;
import com.tsuk1.itsmygo.pojo.entity.ProductSpec;

import java.util.List;

/** 商品的规格与 SKU —— 管理端回显、顾客端详情组装都用它 */
public record ProductSkuView(List<ProductSpec> specs, List<ProductSku> skus) {
}
