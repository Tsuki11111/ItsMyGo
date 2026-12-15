package com.tsuk1.itsmygo.service.admin.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.tsuk1.itsmygo.mapper.admin.AdminOperationsMapper;
import com.tsuk1.itsmygo.mapper.order.OrderMapper;
import com.tsuk1.itsmygo.pojo.dto.admin.AdminDailySales;
import com.tsuk1.itsmygo.pojo.dto.admin.AdminMerchantInventoryRow;
import com.tsuk1.itsmygo.pojo.dto.admin.AdminMerchantSalesRow;
import com.tsuk1.itsmygo.pojo.dto.admin.AdminTopProductRow;
import com.tsuk1.itsmygo.pojo.entity.order.Order;
import com.tsuk1.itsmygo.service.merchant.MerchantAdminQueryPort;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/** 商户管理端只读查询端口的平台层实现（跨订单 / 商品表聚合）。 */
@Service
public class MerchantAdminQueryPortImpl implements MerchantAdminQueryPort {

    private final AdminOperationsMapper operationsMapper;
    private final OrderMapper orderMapper;

    public MerchantAdminQueryPortImpl(AdminOperationsMapper operationsMapper,
                                      OrderMapper orderMapper) {
        this.operationsMapper = operationsMapper;
        this.orderMapper = orderMapper;
    }

    @Override
    public List<AdminMerchantSalesRow> merchantSales(List<Long> merchantIds,
                                                     LocalDateTime start, LocalDateTime end) {
        return operationsMapper.merchantSales(merchantIds, start, end);
    }

    @Override
    public List<AdminMerchantInventoryRow> merchantInventory(List<Long> merchantIds, int threshold) {
        return operationsMapper.merchantInventory(merchantIds, threshold);
    }

    @Override
    public List<AdminDailySales> merchantDailySales(Long merchantId,
                                                    LocalDateTime start, LocalDateTime end) {
        return operationsMapper.merchantDailySales(merchantId, start, end);
    }

    @Override
    public List<AdminTopProductRow> topProducts(Long merchantId, int limit) {
        return operationsMapper.topProducts(merchantId, limit);
    }

    @Override
    public List<Order> recentOrders(Long merchantId, int limit) {
        return orderMapper.selectList(Wrappers.<Order>lambdaQuery()
                .eq(Order::getMerchantId, merchantId)
                .orderByDesc(Order::getId)
                .last("LIMIT " + limit));
    }
}
