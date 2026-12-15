# JMeter 压测计划 · 核心业务接口

单文件测试计划 [`its-mygo-core.jmx`](its-mygo-core.jmx)，覆盖「公开浏览 → 登录读链路 → 购物车写链路 → 下单支付闭环」四段核心业务。
**只能对测试实例（`its_mygo_test` + Redis db1）运行** —— 计划会真实写购物车、地址、订单与支付流水，禁止指向开发库或生产。

## 覆盖范围

| 线程组 | 场景 | 请求 |
|---|---|---|
| TG0 健康检查 | 基线延迟 | `GET /api/health` |
| TG1 公开浏览（匿名） | 首页 / 列表 / 详情 / 库存 / 品牌 / 领券中心 | `GET /api/categories`、`/products`、`/products/{id}`、`/products/{id}/stock`、`/products/brands`、`/coupons` |
| TG2 登录读链路 | 顶栏角标与用户中心高频读 | `POST /auth/login`（仅首次）、`/user/profile`、`/badges`、`/cart`、`/cart/count`、`/orders`、`/notifications/unread-count`、`/coupons/mine`、`/favorites`、`/footprints` |
| TG3 购物车写链路 | 加购 → 改数量 → 删除 | `POST /api/cart/items`、`PUT /api/cart/items/{id}`、`DELETE /api/cart/items/{id}` |
| TG4 下单支付闭环 | 领令牌 → 下单 → 查单 → 支付 | `GET /api/orders/token`、`POST /api/orders`、`GET /api/orders/{id}`、`POST /api/orders/{id}/pay` |

断言：全局校验 HTTP 状态码 200 与响应体 `$.code == 200`（本项目的业务错误多数走 HTTP 200，必须看 body）。
商品 ID / SKU ID / 购物车行 ID / 订单 ID / token 全部从上一响应中提取，不写死。

## 前置条件

1. **中间件在跑**（共用容器，不另起）：
   ```bash
   docker start mysql redis minio
   ```
2. **种子数据**：测试库平时没有商品，先灌两条压测专用商品（幂等，只写 `its_mygo_test`）：
   ```bash
   docker exec -i mysql sh -c 'mysql --default-character-set=utf8mb4 \
     -utsuk1 -p"$MYSQL_PASSWORD" its_mygo_test' < jmeter/data/seed-test.sql
   ```
3. **测试实例**：8082，显式指向 `its_mygo_test` + Redis db1，关闭 MQ / 扫描 / 异步补账
   （`itsmygo-app/src/test/resources` 不参与 `spring-boot:run` 的运行时 classpath，所以用环境变量覆盖，别依赖 test profile 的 yml）：
   ```bash
   SERVER_PORT=8082 \
   SPRING_DATASOURCE_URL="jdbc:mysql://localhost:3306/its_mygo_test?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true" \
   SPRING_DATA_REDIS_DATABASE=1 \
   ORDER_TIMEOUT_MQ_ENABLED=false ORDER_TIMEOUT_SCAN_ENABLED=false \
   ORDER_CREATE_ASYNC=false ORDER_CREATE_SCAN_ENABLED=false \
   node scripts/mvn.mjs spring-boot:run
   ```
   启动日志里必须看到 `Database: jdbc:mysql://localhost:3306/its_mygo_test`，否则立刻停掉——
   计划会写订单，绝不能落到开发库。
4. **账号**：`jmeter/data/users-*.csv` 使用 `user00001`–`user00007`，密码 `Test@123456`，
   由 `npm run seed:users` 生成（只写测试库）。

## 运行

```bash
# GUI 调试（先看一遍结构再压）
jmeter -t jmeter/its-mygo-core.jmx

# 命令行 + HTML 报告（推荐）
jmeter -n -t jmeter/its-mygo-core.jmx -l jmeter/result.jtl -e -o jmeter/report

# 覆盖目标 / 并发
jmeter -n -t jmeter/its-mygo-core.jmx -Jhost=127.0.0.1 -Jport=8082 \
  -Jthreads.browse=20 -Jthreads.read=8 -Jloops.read=10 -Jthreads.cart=4 -Jthreads.order=1
```

可覆盖参数：`host`、`port`、`protocol`、`basePath`、`threads.browse/read/cart/order`、`loops.browse/read/cart/order`。
CSV 与 JMX 的相对路径以 JMX 所在目录为基准；`result.jtl` / `report/` 已在 `.gitignore` 中。

## 限流约束（默认值就是按它配的）

| 场景 | 限额 | 计划中的处理 |
|---|---|---|
| 登录 | 10 次/分钟/**IP** | 三个线程组登录次数合计 7 次（4+2+1）≤ 9；`ramp-time` 分散登录 |
| 下单 | 10 次/分钟/**用户** | TG4 每个订单前等待 7 秒 |
| 其他写接口 | 见 `docs/api.md` §20 | 默认并发低，不会触发 |

**加线程前先加账号**（每个虚拟线程要独占一行账号），并保证同一分钟内登录总数不超过 9 ——
账号文件不够时宁可拆成多轮跑。确实要压更大吞吐时，给测试实例加
`ITSMYGO_RATELIMIT_ENABLED=false` 关闭限流（只允许在测试库上这么做）。

## 下单链路说明

- 计划里 TG4 会在登录后自动创建一条收货地址（每个虚拟用户每轮一次，测试库会累积少量地址）。
- 测试实例是 `order-create.async=false`（同步建单），`POST /api/orders` 直接返回 `PENDING_PAYMENT`，随后支付。
  若目标是默认异步模式的实例，刚下单是 `CREATING`，本次迭代会**跳过支付**（IfController 判定非待支付），
  这是预期行为；等补账完成后再压一轮即可覆盖支付。
- 支付是模拟支付：只改状态 + 写 `payments` 流水，不依赖外部渠道。

## 抢购场景（500 人抢 10 件）

独立计划 [`its-mygo-flash-sale.jmx`](its-mygo-flash-sale.jmx)，专门验证**防超卖**：
500 个账号各自登录、建地址、领下单令牌，在 JMeter 同步定时器（集合点）处对齐，
然后同一瞬间对同一 SKU 下单。预期：恰好 **10 单成功（WON）**、**490 单「库存不足」（STOCK_OUT）**，
数据库与 Redis 库存都归零。

### 与核心计划的区别

- **必须关闭限流**：500 个账号同一 IP 登录，登录限流是 10 次/分钟/IP —— 不关的话只有前 10 个能登进来。
  启动测试实例时加 `ITSMYGO_RATELIMIT_ENABLED=false`。
- 建议连接池调大（见 HANDOFF §4.8）：`SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE=50`。
- 只适合同步建单实例（`ORDER_CREATE_ASYNC=false`）：Redis 预扣与 MySQL 条件扣减在同一次请求内完成；
  异步实例要等补账结束后再对账。
- 500 线程需要约 1GB JMeter 堆；客户端与服务端同机会互相抢 CPU，结果偏保守。

### 步骤

1. **重置数据**（清 500 个账号的交易数据 + 把 SKU 库存恢复为 10）：
   ```bash
   docker exec -i mysql sh -c 'mysql --default-character-set=utf8mb4 \
     -utsuk1 -p"$MYSQL_PASSWORD" its_mygo_test' < jmeter/data/reset-flash-sale.sql
   ```
2. **删 Redis 库存键**（不删会继续读到上一轮扣剩的值）：
   ```bash
   docker exec redis redis-cli -n 1 del its-my-go:stock:sku:900001 its-my-go:stock:sku:900001:loading
   ```
3. **运行**：
   ```bash
   jmeter -n -t jmeter/its-mygo-flash-sale.jmx -l jmeter/flash-sale.jtl -e -o jmeter/flash-sale-report
   # 冒烟（50 人）：-Jthreads.flash=50 -Jramp.flash=3，集合点自动按实际线程数对齐
   ```
4. **看结果分布**（JTL 的 `responseMessage` 列）：
   ```bash
   python - <<'EOF'
   import csv, collections
   rows = list(csv.DictReader(open('jmeter/flash-sale.jtl', encoding='utf-8')))
   print(collections.Counter(r['responseMessage'] for r in rows if 'orders' in r['label']))
   EOF
   ```
   期望 `WON: 10`、`STOCK_OUT: 490`、无 `UNEXPECTED`。
5. **数据库与 Redis 对账**：
   ```bash
   docker exec -i mysql sh -c 'mysql --default-character-set=utf8mb4 \
     -utsuk1 -p"$MYSQL_PASSWORD" its_mygo_test' < jmeter/data/check-flash-sale.sql
   docker exec redis redis-cli -n 1 get its-my-go:stock:sku:900001   # 期望 0
   ```

### 说明

- 500 个账号的默认收货地址由重置 SQL **预置**，计划里只调 `GET /api/addresses` 读取。
  不在计划里并发创建地址：并发创建「默认地址」会先 UPDATE 再 INSERT，空区间的间隙锁会互相死锁，
  这是地址写入的并发特性，与抢购/库存验证无关，准备数据时绕开。
- JMeter 断言把「400 + 库存不足」视为**预期结果**，所以 HTML 报告里 500 个样本全部显示成功 ——
  不代表 500 单都成交；成交数看 `responseMessage=WON` 的计数和数据库对账。
- 集合点 `groupSize=0` 表示等待线程组内全部线程，用 `-Jthreads.flash` 改线程数不用改计划。
- 每次重跑前都要执行步骤 1–2，否则库存为 0、整轮全是 STOCK_OUT。

## 数据清理（只对测试库执行）

```sql
-- 订单 / 订单项 / 支付流水按压测账号删除（payments 与 orders 都有 user_id）
DELETE FROM its_mygo_test.payments
 WHERE user_id IN (SELECT id FROM its_mygo_test.users WHERE username LIKE 'user0000%');
DELETE FROM its_mygo_test.order_items
 WHERE order_id IN (SELECT id FROM its_mygo_test.orders
                     WHERE user_id IN (SELECT id FROM its_mygo_test.users WHERE username LIKE 'user0000%'));
DELETE FROM its_mygo_test.orders
 WHERE user_id IN (SELECT id FROM its_mygo_test.users WHERE username LIKE 'user0000%');
DELETE FROM its_mygo_test.cart_items
 WHERE user_id IN (SELECT id FROM its_mygo_test.users WHERE username LIKE 'user0000%');
-- 恢复种子 SKU 库存（含 Redis 实时计数）
UPDATE its_mygo_test.product_skus SET stock = 100000 WHERE id IN (900001, 900002);
```

```bash
docker exec redis redis-cli -n 1 --scan --pattern 'its-my-go:stock:sku:900001*' | \
  xargs -r docker exec -i redis redis-cli -n 1 del
docker exec redis redis-cli -n 1 --scan --pattern 'its-my-go:stock:sku:900002*' | \
  xargs -r docker exec -i redis redis-cli -n 1 del
```

也可以按 HANDOFF §5 的约定直接 `DROP DATABASE its_mygo_test`，Flyway 下次启动会重建。
