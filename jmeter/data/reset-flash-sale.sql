-- 抢购测试数据重置（**只允许在 its_mygo_test 上执行**）
--
-- 每次重跑「500 人抢 10 件」之前执行：清掉 500 个测试账号的交易类数据，
-- 并把抢购商品（product 90001 / sku 900001）的库存重置为 10。
-- Redis 的库存键要单独删（SQL 做不了），命令见 README。
--
-- 用法（仓库根目录）：
--   docker exec -i mysql sh -c 'mysql --default-character-set=utf8mb4 \
--     -utsuk1 -p"$MYSQL_PASSWORD" its_mygo_test' < jmeter/data/reset-flash-sale.sql

-- ① 清交易数据（先子表后主表）
DELETE FROM payments
 WHERE user_id IN (SELECT id FROM users
                    WHERE username BETWEEN 'user00001' AND 'user00500');

DELETE FROM order_items
 WHERE order_id IN (SELECT id FROM orders
                     WHERE user_id IN (SELECT id FROM users
                                        WHERE username BETWEEN 'user00001' AND 'user00500'));

DELETE FROM orders
 WHERE user_id IN (SELECT id FROM users
                    WHERE username BETWEEN 'user00001' AND 'user00500');

DELETE FROM cart_items
 WHERE user_id IN (SELECT id FROM users
                    WHERE username BETWEEN 'user00001' AND 'user00500');

DELETE FROM addresses
 WHERE user_id IN (SELECT id FROM users
                    WHERE username BETWEEN 'user00001' AND 'user00500');

-- ② 库存恢复：真相在 SKU 上，products 是列表页用的冗余汇总
UPDATE product_skus SET stock = 10, sales = 0 WHERE id = 900001;
UPDATE products SET stock = 10, sales = 0 WHERE id = 90001;

-- ③ 给 500 个账号预置一条默认收货地址（压测计划只读取，不并发创建）：
--    并发创建「默认地址」会先 UPDATE 再 INSERT，空区间上的间隙锁会互相死锁，
--    这是地址写入的并发特性，与本次要验证的抢购/库存机制无关，准备数据时绕开。
INSERT INTO addresses (user_id, receiver, phone, province, city, district, detail, is_default)
SELECT id, '抢购压测', '13800000000', '浙江省', '杭州市', '西湖区', '文三路 1 号', 1
  FROM users
 WHERE username BETWEEN 'user00001' AND 'user00500';
