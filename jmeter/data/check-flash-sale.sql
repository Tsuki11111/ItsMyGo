-- 抢购结果对账（**只读**，只对 its_mygo_test 执行）
--
-- 期望：成功订单 10、订单项 10、SKU 库存 0、商品汇总库存 0 / 销量 10。
-- 前提：本轮开始前用 reset-flash-sale.sql 重置过，否则计数会包含历史数据。
--
-- 用法（仓库根目录）：
--   docker exec -i mysql sh -c 'mysql --default-character-set=utf8mb4 \
--     -utsuk1 -p"$MYSQL_PASSWORD" its_mygo_test' < jmeter/data/check-flash-sale.sql

SELECT '成功订单数（期望 10）' AS metric, COUNT(*) AS value
  FROM orders o
  JOIN order_items i ON i.order_id = o.id
 WHERE i.product_id = 90001
   AND o.status IN ('PENDING_PAYMENT', 'PAID', 'SHIPPED', 'COMPLETED');

SELECT '订单项总数（期望 10）' AS metric, COUNT(*) AS value
  FROM order_items
 WHERE product_id = 90001;

SELECT 'SKU 库存（期望 0）' AS metric, stock AS value
  FROM product_skus
 WHERE id = 900001;

SELECT '商品汇总库存 / 销量（期望 0 / 10）' AS metric,
       CONCAT(stock, ' / ', sales) AS value
  FROM products
 WHERE id = 90001;
