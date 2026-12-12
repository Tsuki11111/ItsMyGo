-- ItsMyGo 压测种子数据（**只允许在 its_mygo_test 上执行**）
--
-- JMeter 计划需要至少一个可售商品（列表 / 详情 / 购物车 / 下单都依赖它）。
-- 测试库平时被集成测试清空，没有商品，所以这里用固定 id 插入两条，
-- 重复执行是幂等的（ON DUPLICATE KEY UPDATE），不会越跑越多。
--
-- 用法（在仓库根目录执行）：
--   docker exec -i mysql sh -c 'mysql --default-character-set=utf8mb4 \
--     -utsuk1 -p"$MYSQL_PASSWORD" its_mygo_test' < jmeter/data/seed-test.sql

INSERT INTO categories (id, parent_id, name, sort, status)
VALUES (9001, 0, '压测专用', 0, 1)
ON DUPLICATE KEY UPDATE name = VALUES(name), status = VALUES(status);

INSERT INTO products
    (id, merchant_id, category_id, name, brand, subtitle, main_image, thumb_image,
     price, stock, sales, has_specs, detail, status)
VALUES
    (90001, 1, 9001, 'RS-JM 压测专用打印机', 'RS PRO', '仅用于压测，请勿下架',
     '', '', 99.00, 100000, 0, 0, '压测种子商品', 1),
    (90002, 1, 9001, 'JM-WIFI 压测专用路由器', 'H3C', '仅用于压测，请勿下架',
     '', '', 129.00, 100000, 0, 0, '压测种子商品', 1)
ON DUPLICATE KEY UPDATE
    name = VALUES(name), price = VALUES(price), status = 1,
    stock = VALUES(stock), has_specs = VALUES(has_specs);

-- 单规格商品 = 一条 spec_value_ids 为空的默认 SKU；库存真相在 SKU 上。
-- Redis 的库存 key 不存在时，StockService 会从 DB 懒加载，无需手工预热。
INSERT INTO product_skus
    (id, product_id, spec_value_ids, spec_text, price, stock, sales, image, thumb_image, status)
VALUES
    (900001, 90001, '', '', 99.00, 100000, 0, '', '', 1),
    (900002, 90002, '', '', 129.00, 100000, 0, '', '', 1)
ON DUPLICATE KEY UPDATE
    price = VALUES(price), stock = VALUES(stock), status = 1;
