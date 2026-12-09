package com.tsuk1.itsmygo.mapper.report;

import com.tsuk1.itsmygo.pojo.dto.report.AfterSaleSummaryRow;
import com.tsuk1.itsmygo.pojo.dto.report.DayAmountRow;
import com.tsuk1.itsmygo.pojo.dto.report.MerchantAmountRow;
import com.tsuk1.itsmygo.pojo.dto.report.ProductSalesRow;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 数据报表（管理端 / 商家端）的只读聚合查询。
 *
 * <p>与顾客个人消费报告的 {@link ReportMapper} 区分开：那个按 user_id 隔离，
 * 这个按 merchant_id / 全平台聚合，两者的读者和口径都不同。</p>
 *
 * <p>所有查询都带时间范围；merchantId 为空表示全平台（仅管理端），
 * 商家端调用时一定传本店 id。SQL 里的时间列用 DATETIME 直接比较，
 * 与现有 Dashboard 一样按应用服务器本地时区解释。</p>
 *
 * <p>退款口径：售后单按 {@code refunded_at}，旧整单退款按 {@code refund_handled_at}；
 * 旧退款用 {@code NOT EXISTS} 排除已有售后单的订单，避免与售后单重复计算。</p>
 */
public interface DataReportMapper {

    /* ==================== 销售汇总（按日） ==================== */

    /** 支付订单数与成交额：按 paid_at 归日；成交额是毛成交（含后续退款） */
    @Select("""
            <script>
            SELECT DATE(o.paid_at) AS day,
                   COALESCE(SUM(o.total_amount), 0) AS amount,
                   COUNT(*) AS count
            FROM orders o
            WHERE o.paid_at &gt;= #{start} AND o.paid_at &lt; #{end}
              AND o.status IN ('PAID', 'SHIPPED', 'COMPLETED', 'REFUNDING', 'AFTER_SALE', 'REFUNDED')
              <if test="merchantId != null">AND o.merchant_id = #{merchantId}</if>
            GROUP BY DATE(o.paid_at)
            ORDER BY day
            </script>
            """)
    List<DayAmountRow> dailyPaidSales(@Param("start") LocalDateTime start,
                                      @Param("end") LocalDateTime end,
                                      @Param("merchantId") Long merchantId);

    /** 下单数：按 created_at 归日，排除创建中 / 创建失败 */
    @Select("""
            <script>
            SELECT DATE(o.created_at) AS day,
                   COUNT(*) AS count
            FROM orders o
            WHERE o.created_at &gt;= #{start} AND o.created_at &lt; #{end}
              AND o.status NOT IN ('CREATING', 'CREATE_FAILED')
              <if test="merchantId != null">AND o.merchant_id = #{merchantId}</if>
            GROUP BY DATE(o.created_at)
            ORDER BY day
            </script>
            """)
    List<DayAmountRow> dailyCreatedOrders(@Param("start") LocalDateTime start,
                                          @Param("end") LocalDateTime end,
                                          @Param("merchantId") Long merchantId);

    /** 退款额：售后单退款完成 + 旧整单退款，两者不重复 */
    @Select("""
            <script>
            SELECT t.day AS day, COALESCE(SUM(t.amount), 0) AS amount
            FROM (
                SELECT DATE(a.refunded_at) AS day, a.refund_amount AS amount
                FROM after_sales a
                WHERE a.status = 'REFUNDED'
                  AND a.refunded_at &gt;= #{start} AND a.refunded_at &lt; #{end}
                  <if test="merchantId != null">AND a.merchant_id = #{merchantId}</if>
                UNION ALL
                SELECT DATE(o.refund_handled_at) AS day, o.refunded_amount AS amount
                FROM orders o
                WHERE o.status = 'REFUNDED'
                  AND o.refund_handled_at &gt;= #{start} AND o.refund_handled_at &lt; #{end}
                  AND NOT EXISTS (SELECT 1 FROM after_sales x WHERE x.order_id = o.id)
                  <if test="merchantId != null">AND o.merchant_id = #{merchantId}</if>
            ) t
            GROUP BY t.day
            ORDER BY t.day
            </script>
            """)
    List<DayAmountRow> dailyRefunds(@Param("start") LocalDateTime start,
                                    @Param("end") LocalDateTime end,
                                    @Param("merchantId") Long merchantId);

    /* ==================== 商品销售（按商品 / SKU） ==================== */

    /**
     * 商品销售：按订单项快照聚合。
     *
     * <p>商品名 / 规格取区间内快照的最大值（同一 SKU 改名时可能不精确，
     * 但不会因为改名把同一个 SKU 拆成多行）；退款来自售后明细，
     * 旧整单退款没有订单项维度，不参与该报表。</p>
     */
    @Select("""
            <script>
            SELECT o.merchant_id AS merchantId,
                   m.name AS merchantName,
                   oi.product_id AS productId,
                   MAX(oi.product_name) AS productName,
                   oi.sku_id AS skuId,
                   MAX(oi.spec_text) AS specText,
                   COALESCE(SUM(oi.quantity), 0) AS quantity,
                   COALESCE(SUM(oi.subtotal), 0) AS salesAmount,
                   COALESCE(MAX(r.refund_quantity), 0) AS refundQuantity,
                   COALESCE(MAX(r.refund_amount), 0) AS refundAmount,
                   MAX(ps.stock) AS stock
            FROM order_items oi
            JOIN orders o ON o.id = oi.order_id
            LEFT JOIN merchants m ON m.id = o.merchant_id
            LEFT JOIN product_skus ps ON ps.id = oi.sku_id
            LEFT JOIN (
                SELECT a.merchant_id, asi.product_id, asi.sku_id,
                       SUM(asi.quantity) AS refund_quantity,
                       SUM(asi.refund_amount) AS refund_amount
                FROM after_sale_items asi
                JOIN after_sales a ON a.id = asi.after_sale_id
                WHERE a.status = 'REFUNDED'
                  AND a.refunded_at &gt;= #{start} AND a.refunded_at &lt; #{end}
                  <if test="merchantId != null">AND a.merchant_id = #{merchantId}</if>
                GROUP BY a.merchant_id, asi.product_id, asi.sku_id
            ) r ON r.merchant_id = o.merchant_id
                AND r.product_id = oi.product_id
                AND r.sku_id = oi.sku_id
            WHERE o.paid_at &gt;= #{start} AND o.paid_at &lt; #{end}
              AND o.status IN ('PAID', 'SHIPPED', 'COMPLETED', 'REFUNDING', 'AFTER_SALE', 'REFUNDED')
              <if test="merchantId != null">AND o.merchant_id = #{merchantId}</if>
            GROUP BY o.merchant_id, m.name, oi.product_id, oi.sku_id
            ORDER BY salesAmount DESC, oi.product_id, oi.sku_id
            LIMIT #{limit}
            </script>
            """)
    List<ProductSalesRow> productSales(@Param("start") LocalDateTime start,
                                       @Param("end") LocalDateTime end,
                                       @Param("merchantId") Long merchantId,
                                       @Param("limit") int limit);

    /* ==================== 商户经营汇总（仅平台） ==================== */

    @Select("""
            <script>
            SELECT o.merchant_id AS merchantId, COUNT(*) AS count
            FROM orders o
            WHERE o.created_at &gt;= #{start} AND o.created_at &lt; #{end}
              AND o.status NOT IN ('CREATING', 'CREATE_FAILED')
            GROUP BY o.merchant_id
            </script>
            """)
    List<MerchantAmountRow> merchantCreatedOrders(@Param("start") LocalDateTime start,
                                                  @Param("end") LocalDateTime end);

    @Select("""
            <script>
            SELECT o.merchant_id AS merchantId,
                   COALESCE(SUM(o.total_amount), 0) AS amount,
                   COUNT(*) AS count
            FROM orders o
            WHERE o.paid_at &gt;= #{start} AND o.paid_at &lt; #{end}
              AND o.status IN ('PAID', 'SHIPPED', 'COMPLETED', 'REFUNDING', 'AFTER_SALE', 'REFUNDED')
            GROUP BY o.merchant_id
            </script>
            """)
    List<MerchantAmountRow> merchantPaidSales(@Param("start") LocalDateTime start,
                                              @Param("end") LocalDateTime end);

    @Select("""
            <script>
            SELECT t.merchant_id AS merchantId, COALESCE(SUM(t.amount), 0) AS amount
            FROM (
                SELECT a.merchant_id, a.refund_amount AS amount
                FROM after_sales a
                WHERE a.status = 'REFUNDED'
                  AND a.refunded_at &gt;= #{start} AND a.refunded_at &lt; #{end}
                UNION ALL
                SELECT o.merchant_id, o.refunded_amount AS amount
                FROM orders o
                WHERE o.status = 'REFUNDED'
                  AND o.refund_handled_at &gt;= #{start} AND o.refund_handled_at &lt; #{end}
                  AND NOT EXISTS (SELECT 1 FROM after_sales x WHERE x.order_id = o.id)
            ) t
            GROUP BY t.merchant_id
            </script>
            """)
    List<MerchantAmountRow> merchantRefunds(@Param("start") LocalDateTime start,
                                            @Param("end") LocalDateTime end);

    @Select("""
            <script>
            SELECT a.merchant_id AS merchantId, COUNT(*) AS count
            FROM after_sales a
            WHERE a.created_at &gt;= #{start} AND a.created_at &lt; #{end}
            GROUP BY a.merchant_id
            </script>
            """)
    List<MerchantAmountRow> merchantAfterSaleCounts(@Param("start") LocalDateTime start,
                                                    @Param("end") LocalDateTime end);

    /** 在售商品数是当前快照，不受日期区间影响 */
    @Select("""
            SELECT p.merchant_id AS merchantId, COUNT(*) AS count
            FROM products p
            WHERE p.status = 1
            GROUP BY p.merchant_id
            """)
    List<MerchantAmountRow> merchantOnSaleProducts();

    /* ==================== 售后汇总（按日 / 店铺） ==================== */

    @Select("""
            <script>
            SELECT DATE(a.created_at) AS day,
                   COUNT(*) AS afterSaleCount,
                   COALESCE(SUM(a.apply_amount), 0) AS applyAmount,
                   COALESCE(SUM(CASE WHEN a.status = 'REFUNDED'
                                     THEN a.refund_amount ELSE 0 END), 0) AS refundAmount,
                   SUM(CASE WHEN a.type = 'REFUND_ONLY' THEN 1 ELSE 0 END) AS refundOnlyCount,
                   SUM(CASE WHEN a.type = 'RETURN_REFUND' THEN 1 ELSE 0 END) AS returnRefundCount,
                   SUM(CASE WHEN a.status IN ('PENDING_REVIEW', 'WAITING_RETURN', 'RETURN_SHIPPED')
                            THEN 1 ELSE 0 END) AS processingCount,
                   SUM(CASE WHEN a.status = 'REJECTED' THEN 1 ELSE 0 END) AS rejectedCount,
                   SUM(CASE WHEN a.status = 'CANCELLED' THEN 1 ELSE 0 END) AS cancelledCount
            FROM after_sales a
            WHERE a.created_at &gt;= #{start} AND a.created_at &lt; #{end}
              <if test="merchantId != null">AND a.merchant_id = #{merchantId}</if>
            GROUP BY DATE(a.created_at)
            ORDER BY day
            </script>
            """)
    List<AfterSaleSummaryRow> afterSaleSummaryByDay(@Param("start") LocalDateTime start,
                                                    @Param("end") LocalDateTime end,
                                                    @Param("merchantId") Long merchantId);

    @Select("""
            <script>
            SELECT a.merchant_id AS merchantId,
                   MAX(m.name) AS merchantName,
                   COUNT(*) AS afterSaleCount,
                   COALESCE(SUM(a.apply_amount), 0) AS applyAmount,
                   COALESCE(SUM(CASE WHEN a.status = 'REFUNDED'
                                     THEN a.refund_amount ELSE 0 END), 0) AS refundAmount,
                   SUM(CASE WHEN a.type = 'REFUND_ONLY' THEN 1 ELSE 0 END) AS refundOnlyCount,
                   SUM(CASE WHEN a.type = 'RETURN_REFUND' THEN 1 ELSE 0 END) AS returnRefundCount,
                   SUM(CASE WHEN a.status IN ('PENDING_REVIEW', 'WAITING_RETURN', 'RETURN_SHIPPED')
                            THEN 1 ELSE 0 END) AS processingCount,
                   SUM(CASE WHEN a.status = 'REJECTED' THEN 1 ELSE 0 END) AS rejectedCount,
                   SUM(CASE WHEN a.status = 'CANCELLED' THEN 1 ELSE 0 END) AS cancelledCount
            FROM after_sales a
            LEFT JOIN merchants m ON m.id = a.merchant_id
            WHERE a.created_at &gt;= #{start} AND a.created_at &lt; #{end}
              <if test="merchantId != null">AND a.merchant_id = #{merchantId}</if>
            GROUP BY a.merchant_id
            ORDER BY afterSaleCount DESC, a.merchant_id
            </script>
            """)
    List<AfterSaleSummaryRow> afterSaleSummaryByMerchant(@Param("start") LocalDateTime start,
                                                         @Param("end") LocalDateTime end,
                                                         @Param("merchantId") Long merchantId);
}
