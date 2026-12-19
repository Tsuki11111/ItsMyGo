package com.tsuk1.itsmygo.service;

import com.tsuk1.itsmygo.dto.AdminDailySales;
import com.tsuk1.itsmygo.dto.AdminMerchantInventoryRow;
import com.tsuk1.itsmygo.dto.AdminMerchantSalesRow;
import com.tsuk1.itsmygo.dto.AdminTopProductRow;
import com.tsuk1.itsmygo.entity.Order;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 商户管理端只读查询端口。
 * 商户属于基础域，订单 / 商品统计与管理端聚合查询由上层（platform）实现并注入。
 */
public interface MerchantAdminQueryPort {

    List<AdminMerchantSalesRow> merchantSales(List<Long> merchantIds,
                                              LocalDateTime start, LocalDateTime end);

    List<AdminMerchantInventoryRow> merchantInventory(List<Long> merchantIds, int threshold);

    List<AdminDailySales> merchantDailySales(Long merchantId,
                                             LocalDateTime start, LocalDateTime end);

    List<AdminTopProductRow> topProducts(Long merchantId, int limit);

    List<Order> recentOrders(Long merchantId, int limit);
}
