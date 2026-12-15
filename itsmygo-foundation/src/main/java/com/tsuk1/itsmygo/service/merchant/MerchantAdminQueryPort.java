package com.tsuk1.itsmygo.service.merchant;

import com.tsuk1.itsmygo.pojo.dto.admin.AdminDailySales;
import com.tsuk1.itsmygo.pojo.dto.admin.AdminMerchantInventoryRow;
import com.tsuk1.itsmygo.pojo.dto.admin.AdminMerchantSalesRow;
import com.tsuk1.itsmygo.pojo.dto.admin.AdminTopProductRow;
import com.tsuk1.itsmygo.pojo.entity.order.Order;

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
