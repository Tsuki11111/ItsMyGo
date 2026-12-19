# HANDOFF · 一次买够（ItsMyGo）

> **读者**：下一个接手本项目的 Claude 会话
> **性质**：本项目**状态层的权威源** —— 做到哪、下一步做什么、踩过哪些坑。
> **文档已按四层归并**（2026-11-05）：需求与范围在 [docs/requirements.md](docs/requirements.md)，
> 选型与架构、契约概览在 [docs/architecture.md](docs/architecture.md)（数据结构设计在其 §3.6；决策记录在 [docs/decisions.md](docs/decisions.md)），
> 实现细节在 [docs/implementation.md](docs/implementation.md)，[README.md](README.md) 是门面。
> 原 `docs/decisions-ecommerce.md` 已 **2026-11-05 删除**
> （内容全部并入 requirements / architecture，原文可用 `git log` 查）。
>
> **改动本项目时**：按 **§4.9「新功能开发流程」** 执行 ——
> 需求 → 自评审 → 架构 → 代码 → 实现 → HANDOFF / README → **自动提交推送**（顺序固定）。

---

## 0. 先读这些（按顺序）

1. **[README.md](README.md)** —— 项目是什么、技术栈、架构、部署方式。**先读它**。
2. **本文件** —— 现在做到哪、下一步做什么、哪里有坑。
3. **[docs/requirements.md](docs/requirements.md)** —— **需求与范围的权威**：定位、角色与场景、
   功能 / 非功能需求、平台对接前提、验收标准、范围外、里程碑与待定问题。
   **只要涉及「接下来做什么」，先读它。**
4. **[docs/architecture.md](docs/architecture.md)** —— **选型与架构**：技术栈与理由、总体架构、
   接口契约概览、关键取舍、MySQL / Redis / RabbitMQ 数据结构设计（§3.6）、跨仓库协作流程；
   决策记录 D1–D71 已抽离到 [docs/decisions.md](docs/decisions.md)。
5. **[docs/implementation.md](docs/implementation.md)** —— **代码具体怎么实现的**：
   一条请求怎么流转、认证全链路、各业务模块的实现要点与关键取舍、测试怎么写的。
   **动代码之前先读它**，别重复造已有的机制。
6. **涉及客服 / agent / gRPC 对接时**，还必须读外部仓库
   `D:\PycharmProjects\rag_helper`（2026-11-05 那边的文档已归并，旧 `evolution-plan.md`
   与 `docs/decisions-evolution.md` **已删除**，内容并入 `docs/requirements.md` /
   `docs/architecture.md`；历史章节号映射见那边的 `implementation.md` 头部）：
   - `proto/agent.proto` —— **契约字段的唯一权威**，Java 侧据此生成 stub
   - `docs/architecture.md` **§4** —— gRPC / 事件 / 内部回调 / 动作流程的说明性概览
   - `docs/requirements.md` **§4** —— 平台对接前提（身份、票据、写操作、隔离边界）
   - `HANDOFF.md` —— 那边的进度与踩坑

---

## 1. 当前状态一句话

**交易闭环、多商户、AI 客服、运营后台、平台政策、压测、售后、下单异步补账、三端站内通知、
活动中心与抽奖、签到系统、短信验证码登录、数据报表导出、Docker 部署均已完成（2026-12-08）。**
2026-12-19 合并为 3 个 Maven 模块（common / model / app，D65 取代 D63，仍为单体、单进程，根 `./mvnw spring-boot:run` 不变）；同日目录按标准 Spring Boot 分层扁平化并把 `app.common` 并入共享内核（D67），随后细化分层收口（D68：`service.support`、监听/任务/MQ 归位、common 纯化、model 去 `pojo`、controller 按访问面分组、agent client/support、测试 integration），随后按分层职责校正名不副实的类名（D69），明确 common.cache / app.cache 边界（D70），并将 Redis Lua 脚本统一外置到根目录 `lua/`（D71）。
2026-12-16 订单号 / 支付流水号改用雪花 ID（D64：MyBatis-Plus `Sequence`，订单号 19 位数字、支付号 `PAY` 前缀，节点号走 `.env` 的 `SNOWFLAKE_*`）。
后端自动化测试 **434 条**（本地；CI 跳过 4 条依赖 MinIO 的用例），前端 Vitest **95 条**；
数据库 schema **v49**。

- **交易**：商品 / SKU、跨店购物车、按店拆单、支付、发货、收货、取消、超时关单、退款；
  库存与优惠券回滚；下单异步补账（M31 / D1：同步落占位单 + RabbitMQ 补账 + 扫描兜底，
  `async=false` 可退回旧同步链路）。
- **登录**：用户名 / 密码 + 手机号验证码（D62，仿黑马点评）——6 位码 Redis 存 2 分钟、
  同一手机号 60 秒发送冷却、验错 5 次作废、未注册手机号自动建顾客号；演示环境验证码
  随接口响应回显，前端在顶部通知里直接显示（真实上线需删掉回显）。
- **售后（M30，V31）**：独立售后单 —— 仅退款 / 退货退款、按订单项部分退款、原因字典、
  凭证图、商家 48h 超时自动同意 / 退货 7 天自动确认、平台介入；旧整单退款接口保留并存。
  **售后申请即切换订单状态（2026-12-06，D59）**：`PAID` / `SHIPPED` / `COMPLETED` →
  `AFTER_SALE`（售后中），售后全部结束整单退完进 `REFUNDED`、否则恢复申请前状态
  （`status_before_refund`），订单状态始终单值；售后中仍可对其他订单项继续申请。
  顾客端订单列表「退款/售后」标签覆盖 `AFTER_SALE` / 旧整单退款 / 有有效售后单的订单
  （D58 的 `scope=after-sale` 继续兼容未切换状态的存量数据），卡片附带售后单细分状态。
  **AI 客服催退款对 `REFUNDING` 与 `AFTER_SALE` 都开放**（2026-12-06 修正），用户抱怨
  退款慢 / 问「怎么还不退款」会直接催商家（rag_helper §3.162）；订单详情页
  售后中不显示「申请售后」按钮。
- **营销与运营**：活动中心 + 抽奖（V40–V45：奖品下发、奖项编辑、无限期、首页轮播）、
  签到与招财树宝箱（V46：Redis Bitmap，MySQL `checkin_records` 为事实源）、
  数据报表导出（V47：四类报表，CSV + Excel）、商品社区（评价 + 问大家）、
  购物车角标 Redis 缓存（D37）、商品归档 / 清理（默认关闭 + dry-run）。
- **后台**：管理端数据概览、订单筛选 / CSV、用户管理与操作审计、商户商品运营、品牌 / 缩略图、
  管理员邀请审批；商家端经营看板；三端站内通知（未读角标 + 最近 20 条，30s 可见轮询，D24）。
- **权限**：RBAC P1/P2 基础（V36 四表 + 权限码）；`itsmygo.rbac.enabled` 默认 **false**，
  P2.1（邀请选子角色）已确认不做。
- **AI 客服「买小购」**：Java → gRPC → agent，SSE 回传答案 / 执行流 / 商品卡；
  查订单物流、导购、下单退款草稿（可改规格）、催发货 / 催退款（**免确认，直接发商家平台通知**，
  D56）、知识库导入、智能体评测；会话删除（D54：消息 / 归属 / 检查点一起清，
  `query_runs` 保留）；对话流挂在应用级 store，切页面继续生成（D55）；
  商家 / 管理员任意页面顶部有催办提示条（最新一条、创建后最多 60 秒）。
  **M32 订单进展主动回访已实现（2026-12-06）**：复用 `agent_actions`
  （`ORDER_WATCH` / `PENDING`）关注催办过的订单，发货 / 退款完成时由
  `OrderStatusChangedEvent` + `AFTER_COMMIT` 触发，经内部事件 `order-watch-fired`
  让 agent 在原会话按固定模板写回访消息；用户显式「告诉我」走 `watch_order` 工具。
  退款完成另发 `AGENT_FOLLOWUP` 通知，会话每 10s 静默刷新、通知链接直达会话
  （需求 §2.19 / D57 / implementation §3.27.1）。**联合栈 E2E 已验证**
  （2026-12-06：催办 → 商家发货 / 退款 → 回访消息与通知落库 → 点通知直达会话）。
  **AI 客服查售后（2026-12-06，D60）**：`query_after_sales` 工具按 `AS` 售后单号 / 订单号
  查本人售后单（状态、金额、商品、进度时间）；`query_orders` 支持 `keyword` 按商品名找单。
  内部接口 `POST /internal/agent/after-sales/query`，票据鉴权、只查本人、不返回 PII。
  **AI 会话实时更新（2026-12-06，D61）**：`GET /api/agent/events`（SSE，按用户订阅）在
  回访写入后推 `session-updated`，当前会话秒级刷新；更新属于别的会话时弹站内提示、
  点击直达（关注会被最近一次催办的会话刷新，2026-12-06 补）；断线 3 秒重连，10 秒轮询兜底。
  联合栈 E2E 已验证（2026-12-06：商家同意售后 → 自动退款 → SSE 帧到达 945ms 内，
  当前会话自动出现回访消息，全程未刷新 / 未点击；跨会话同日实测：停在会话 B 时收到
  会话 A 的更新，右上角站内提示出现，点击直达 A 并看到回访）。
- **包结构（2026-12-19，D67–D71）**：按标准 Spring Boot 技术层组织，不再按业务域分子包：
  `controller` 按访问面分 `admin`(20) / `merchant`(10) / `internal`(2) / `api`(27)；`service` 放接口(48)，
  `service.impl` 只放接口实现(52)，`service.support` 放无接口服务 / 协作组件(25)；`mapper`(52) 平铺；
  `task`(8，仅 `@Scheduled`) / `mq`(9，RabbitMQ 拓扑 + 发送 + 消费) / `listener`(2，事务事件监听) /
  `runner`(3，启动初始化) / `cache`(8，业务缓存) / `security`(3，安全配置 + JWT 过滤器 + 身份服务) /
  `properties`(13 个 `@ConfigurationProperties`) / `util`(2) / `agent`(`client` 5 + `support` 4，买小购)。
  `ProductBloomFilter` 只留缓存读写，预热在 `runner.ProductBloomFilterWarmupRunner`、每日重建在
  `task.ProductBloomFilterRefreshJob`；SSE 心跳调度在 `task.AgentSessionHeartbeatJob`。
  common 只留通用基础设施：根包 `Result`/`ResultCode`，`common.cache`(RedisCacheHelper 通用 Cache-Aside)、`common.lock`(RedisLock 通用分布式锁)、
  `common.security`(含 CurrentUser)、`common.storage`、`common.event`、`common.util`(TransactionCallbacks / RedisScriptUtils) 等，
  不放业务配置 / 业务缓存；model 去掉 `pojo` 层，改为 `dto`(100) / `entity`(46) / `vo`(80，含 ChatEvent) /
  `enums`(11)。测试：集成测试统一在 `integration` 包（含 `ApiTestBase`），单元测试跟随被测类包名。
  管理端审计切点 `controller..Admin*Controller` 仍匹配。
  项目根目录 `lua/`（11 个 Redis Lua 脚本，由 `itsmygo-common` 打包到 classpath `lua/`，
  经 `common.util.RedisScriptUtils` 加载；D71）。
- **统一 Redis 锁（2026-12-09）**：新增 `common.lock.RedisLock`（`SET NX + TTL` 抢锁，
  `Handle.unlock()` 用 Lua 比对 token 做 CAS 释放，可重复调用）；9 个文件十余处手写的
  `setIfAbsent` + `delete` 全部迁移（缓存加载、库存加载、抽奖奖池、催办 / 关注投递、
  5 个扫描任务），顺带修掉非 CAS 释放可能误删他人锁的隐患。一次性幂等键
  （表单 `AgentFormGuard`、短信冷却、推广去重）不是锁，保持原样；`RedisLockTest` 3 条。
- **锁可重入（2026-12-10）**：`RedisLock` 由 String 值改为 Hash（field = 实例 id + 线程 id，
  value = 重入次数）：同一线程重复 `tryLock` 计数 +1 并刷新 TTL，每次 `unlock()` 递减，
  归零才删；不同线程 / 实例互斥，调用方 API 不变。
- **订单类拆分（2026-12-10）**：`OrderServiceImpl` 由 1,381 行拆成门面 + 9 个职责类
  （`OrderTokenService` / `OrderCreationService` / `OrderQueryService` / `OrderPaymentService` /
  `OrderRefundService` / `OrderCancelService` / `OrderShipService` / `OrderStateService` /
  `OrderNoGenerator`），对外接口 `OrderService` 不变；顺手去掉未使用的 `OrderTimeoutPublisher` 注入。
- **售后类拆分（2026-12-10）**：`AfterSaleServiceImpl` 由 1,126 行拆成门面 + 6 个职责类
  （`AfterSaleApplyService` / `AfterSaleQueryService` / `AfterSaleReviewService` /
  `AfterSaleReasonService` / `AfterSalePricingService` / `AfterSaleStateService`），
  对外接口 `AfterSaleService` 不变；`executeRefund` 的库存 / 券补偿与自动扫描的
  「每笔单独事务」原样保留。
- **可读性简化（2026-12-10）**：按苍穹外卖 / 黑马点评的直白风格分块改写，**机制不变、只改写法与注释**。
  已完成：Redis 组件（Lua 全部加中文注释、`readCache`、`bitOffset`、锁去旧兼容分支）、
  营销 Lua（签到 / 限流 / 抽奖注释、奖池灌入抽 `seedInBatches`）、订单核心
  （`common/TransactionCallbacks` 统一 9 处事务回调样板）。AI 客服按小方法拆分，未动结构；
  售后随后按订单同样方式拆分（见上）。
- **环境分层（2026-11-07）**：开发 = `dev-infra/` + 本机应用（5173 / 8080）；演示 =
  `./deploy.sh`（8088）；生产 = 内网 VM 离线包。三者不能同时启动（§4.0.0）。

**下一步**：M32 已完成（关注单 / 状态事件 / 回访消息 / 前端刷新）；可选售后 P3
（AI 客服查售后 / 代申请）、M14 导购增强，或按演示反馈补场景。
**已确认不做（2026-11-08，用户决定）**：商户与商品运营二期（商品审核 / 券运营 / 对账）、
RBAC P2.1。
**详细历史见 §6；已知坑见 §5；部署细节见 [docs/deployment.md](docs/deployment.md)。**

---

## 2. 下一步与已确认不做

**当前优先级（2026-12-16，用户决定）**：当前先不管生产环境（内网 VM / 上线部署相关：HTTPS、备份、监控、离线包、VM 等）的问题，精力放在本地开发与演示环境；后续恢复生产环境事项时再回看 [deployment.md](docs/deployment.md) 的缺口表。

**已确认不做（2026-11-08，用户决定）**：

1. **RBAC P2.1**：邀请管理员时选择子角色 —— 不做；`RBAC_ENABLED` 保持默认 **false**，
   避免新管理员无角色行被当成 SUPER_ADMIN。
2. **商户与商品运营二期**：商品审核、券运营分析、商户维度对账 / 导出 —— 不做。

**剩余可选（按需，不承诺）**：

- **售后 P3**：AI 客服查售后进度 / 代申请售后（跨仓库契约）；
  以及把旧整单退款接口统一下线（两者并存的技术债，见 architecture §7）。
- **M14 导购增强**（商品对比 / 加购）。
- **技术债**：CI 里 MinIO 镜像拉不到（`SKIP_MINIO_TESTS` 跳过 4 条）、
  连接池默认值；**测试库自污染**（2026-12-06 发现并修复）：`BadgeControllerTest` /
  `CartControllerTest` / 下单清车用例的 `NOT_SUPPORTED` 用例会真实提交商品 / 分类 / 用户 / 订单，
  重复跑全量会污染期望空库的断言；三条用例已在 `finally` 里调用
  `ApiTestBase.cleanCommittedFixtures` 删掉自己造的数据并清分类树 / 购物车角标缓存；
  V44 之前的历史中奖记录奖品类型迁移时统一默认 `PHYSICAL` 的问题
  已由 V48 修复（按「已绑券模板 / 与平台券模板同名」回填 `COUPON`、补发历史中奖券、
  清理未发货领取单；已发货的实物奖项保持原样）。
  签到：宝箱档位固定 5 档（管理端只能改门槛 / 启停 / 奖励，不能增删档位）；
  券类奖励数量固定 1 张（想要多张券请配置不同券模板）；签到 / 能量按服务器本地时区计算；
  签到页动画与开箱交互没有自动化测试，靠实际浏览器验证。
  客服召回图片：生产/联合栈下 `/rag-images/` 写死反代到宿主机 9000，而 rag_helper 自己的
  MinIO 映射在 9002（2026-12-01 实测该路径 502）；修法待定（改反代端口，或让前端直连
  `rag-helper-minio:9000`，需接入 `rag-helper-net`）。开发环境用共用 MinIO 9000，不受影响。
  前端巨型组件待拆分（2026-11-30 审计）：AgentChatPanel 1564 行、admin/AgentEval 1252、
  ProductCommunity 844、ProductDetail 814、ProductList 794、OrderDetail 752、admin/Knowledge 742、
  Lottery 710 —— 改动这些文件时优先抽子组件，不要再往里加逻辑；商家后台 8 个页面没有测试账号，
  审计未覆盖。
  智能推广遗留（2026-12-09 清理提示词时发现）：`ProductPricePeak` 与
  `AgentSessionMapper.selectLatestByUser` 已无调用方，可后续删除；本次只清相关注释，未删代码。
  **技术栈版本（2026-12-11 用户决定）**：维持 Boot 4.1.1，不因 Redisson 等第三方库的兼容性
  回退 Boot 3（3.5 已过 OSS 支持期，回退等于半年后再升级一次）。确需 Redisson 时先验证
  starter 是否支持 Boot 4；不适配则手写 `RedissonClient` Bean（参照 `MinioConfig` /
  `AgentGrpcClient` 的先例），不降版本。

⚠️ **四个对接约定**（细节见 implementation §4.3）：
响应拦截器按 **body 的 `code`** 判断而不是 HTTP 状态码；库存走独立接口；
下单必须先领提交令牌；**401 会自动清登录态**。

⚠️ **登录态统一走 `stores/user.ts`**（细节见 implementation §4.5）——
判断登录用 `userStore.isLoggedIn`，别在组件里直接读 localStorage。

⚠️ **管理端硬删除有引用保护**：有订单 / 售后 / 购物车 / 评价 / 问答 / 收藏 / 足迹引用时
`DELETE /api/admin/products/{id}` 返回 409；无引用才允许删，日常运营只上下架 / 归档。

⚠️ **管理员账号**：首次部署用 `BOOTSTRAP_ADMIN_*`，后续走邀请审批；
**角色变更后必须重新登录** —— JWT 里的 role 是登录时签进去的，改库不会刷新已签发的 token。

---

## 3. 项目结构

> **本文只记结构，不解释实现** —— 每个机制具体怎么落地的见
> [docs/implementation.md](docs/implementation.md)。

### 3.1 模块与包结构（多模块 Maven）

```
itsmygo-common/       共享内核：common 根包（Result/ResultCode）+ audit / cache（RedisCacheHelper）/ lock（RedisLock）/ constants / event / exception / logging / ratelimit / security / storage / util；无 service 包
itsmygo-model/        dto(100) / entity(46) / vo(80) / enums(11)（包根 com.tsuk1.itsmygo.*，无 pojo 中间层）
itsmygo-app/          服务端：ItsMyGoApplication / controller(admin20/merchant10/internal2/api27) / service(48 接口) / service.impl(52) / service.support(25) / mapper(52) / aspect(2) / config(3) / task(8) / mq(9) / runner(3) / listener(2) / cache(8) / security(3) / properties(13) / util(2) / agent(client5/support4) / resources / src/main/proto/agent.proto / src/test（integration + 同构单测）
```

依赖单向：`app → model → common`（三模块，D65 替代 D63，见 architecture §3.2）。
`ChatCardProvider`、`MerchantAdminQueryPort` 接口保留为域间契约；model 在 `itsmygo-model` 共享。
目录按标准 Spring Boot 技术层组织，**不再按业务域分子包**（D67–D71）；**模块归属以 Maven 模块目录为准**，
业务配置在 app 的 `properties`，业务缓存统一在 app 的 `cache`（通过缓存组件访问，复用 `common.cache` / `common.lock`），买小购运行时适配在
`com.tsuk1.itsmygo.agent.client` / `agent.support`。依赖图与各模块职责见 [docs/architecture.md](docs/architecture.md) §3.2。

**controller 分组**（59 个，按访问面分布在 `controller.admin` / `controller.merchant` / `controller.internal` / `controller.api`）：

| 端 | 控制器 |
|---|---|
| 顾客端 | `Auth` `User` `Address` `Category` `Product` `ProductReview` `ProductQa` `Review` `Cart` `Order` `AfterSale` `Favorite` `Footprint` `Coupon` `Shop` `Chat` `Agent` `AgentAction` |
| 商家端 | `MerchantApply` `Merchant` `MerchantProduct` `MerchantOrder` `MerchantAfterSale` `MerchantCoupon` `MerchantReview` `MerchantChat` `MerchantStats` `MerchantFile` |
| 管理端 | `AdminCategory` `AdminProduct` `AdminOrder` `AdminAfterSale` `AdminAfterSaleReason` `AdminMerchant` `AdminUser` `AdminAudit` `AdminCoupon` `AdminReview` `AdminDashboard` `AdminFile` `AdminKnowledge` `AdminInvitation` `AdminAgentEval` `AdminChat` |
| 内部 / 健康 | `Health`；`AgentTool`（`/internal/agent/**`，agent 回调专用） |

**接口分层**（以 `SecurityConfig` 为准）：

| 路径前缀 | 权限 |
|---|---|
| `/api/health`、`/api/auth/register`、`/api/auth/login` | 匿名 |
| **GET** `/api/products/**`、`/api/categories/**`、`/api/shops/**`、`/api/coupons` | 匿名（浏览、领券中心） |
| **GET** `/api/chat/stream` | 匿名，凭 60 秒一次性票据（EventSource 带不了 JWT） |
| `/internal/agent/**` | `permitAll`，凭 `X-Agent-Ticket`（**只在内网用**，别暴露公网） |
| `/api/merchant/**` | `hasRole("MERCHANT")` |
| `/api/admin/**` | `hasRole("ADMIN")` |
| 其余（含 `/api/agent/**`、聊天写接口） | 登录即可 |

⚠️ **JWT 里的 role 不能当权限**：`JwtAuthenticationFilter` 只取 userId，
role / merchantId 由 `AuthIdentityResolver` 按数据库实时推导（60 秒缓存 + 变更 evict），
所以商家被禁用后旧 token 立即失效 —— 见 §5.24 ①。

**代码约定**：

- Controller 只做参数接收与响应包装，业务判断一律在 Service
- 取当前用户统一用 `@AuthenticationPrincipal CurrentUser user`，
  **不要**自己去读 `SecurityContextHolder`
- **越权校验只在 Service 里做**（例：`AddressService.requireOwned`）；
  别人的数据一律当「不存在」返回 **404，不用 403** —— 403 等于告诉调用方
  「这条数据存在，只是不属于你」

### 3.2 配置与凭据

- 配置文件是 `itsmygo-app/src/main/resources/application.yml` —— **原来的 `application.properties` 已删除**
- 凭据放项目根目录的 **`.env`**，由 `application.yml` 的
  `spring.config.import: optional:file:.env[.properties]` 引入
- 前端 Vite 也读同一个 `.env`：`vite.config.ts` 的 `envDir` 指向仓库根目录，
  `envPrefix` 限定 `VITE_`，后端密钥不会被注入浏览器
- `.env` 已被 `.gitignore` 排除；仓库里只留 `.env.example`
- 变量名：`DB_USERNAME`、`DB_PASSWORD`；雪花节点号 `SNOWFLAKE_WORKER_ID` / `SNOWFLAKE_DATACENTER_ID`
  （0–31，默认 0，多实例必须各不相同，D64）

### 3.3 数据库

- 开发库 `its_mygo`、测试库 `its_mygo_test`（都在共用 `mysql` 容器里；为什么分开见 §5.20）
- 迁移脚本 `itsmygo-app/src/main/resources/db/migration/V{n}__*.sql`，**当前 v49**，**只增不改** ——
  已执行过的脚本再改内容会让 Flyway 校验失败
- 主要表：`users` / `merchants` / `addresses` / `categories` / `products` / `product_specs` /
  `product_spec_values` / `product_skus` / `cart_items` / `orders` / `order_items` / `payments` /
  `reviews` / `product_questions` / `product_answers` / `user_favorites` / `user_footprints` /
  `coupons` / `user_coupons` / `conversations` / `messages` / `agent_sessions` / `agent_actions` /
  `shipments` / `admin_audit_logs` / `admin_invitations` / `notifications` / `activities` /
  `lottery_*` / `checkin_records` / `after_sales` / `platform_policy(_section)`。
  字段与索引演进直接看迁移脚本
- 注意：V9 给存量商品回填默认 SKU（新直插 `products` 仍要自己补，见 §5.21）；
  V26 / V47 给订单、售后补了统计索引；`flyway_schema_history` 是迁移记录表，**不要动**
- 容器时区已设为 +08:00（见 §5.14），与开发机一致

---

### 3.4 前端结构

```
frontend/
├── vite.config.ts          # /api 代理到后端（`.env` 的 SERVER_PORT，默认 8080）；端口读 `PORT` 环境变量
├── src/
│   ├── api/http.ts         # axios 封装：拦截器按 body 的 code 判断 + 登录凭据存取
│   ├── api/types.ts        # 与后端 DTO 对应的类型（手写）
│   ├── api/{product,cart,auth,address,order,user}.ts
│   ├── api/admin.ts        # 平台管理端：分类 / 商户 / 商品 / SKU / 上传 / 订单 / 券 / 评价
│   ├── api/merchant.ts     # 商家后台：资料 / 商品 / 订单 / 店铺券 / 评价
│   ├── api/shop.ts         # 公开店铺信息
│   ├── api/{favorite,footprint,review,coupon}.ts
│   ├── stores/user.ts      # 登录态
│   ├── utils/orderStatus.ts # 订单状态中文名与标签色（管理端列表只有原始 status）
│   ├── components/ProductImage.vue   # 商品图 + 无图占位
│   ├── styles/theme.css    # 色板 + Element Plus 主题覆盖（必须在 element-plus 之后引入）
│   ├── router/ · App.vue · main.ts
│   ├── views/              # 顾客端页面 + user/ 用户中心 + Shop.vue / CheckoutResult.vue
│   ├── views/admin/        # 平台管理端：Merchants + 分类 / 商品 / 订单 / 券 / 评价 + components/
│   └── views/merchant/     # 商家后台：Apply / Products / Orders / Coupons / Reviews / Profile
```

**启动**（后端要同时跑着）：

```bash
npm run dev          # → http://localhost:5173（在 frontend/ 下；仓库根也有同名转发脚本）
```

**演示账号**：`testuser` / `123456`（顾客）
**管理员**：
- **首次部署**：`.env` 配 `BOOTSTRAP_ADMIN_USERNAME` / `BOOTSTRAP_ADMIN_PASSWORD`，
  启动时**只有库中没有活跃管理员才会创建**，已有管理员绝不覆盖；密码至少 8 位且含字母和数字。
- **后续开通**：管理员在 `/admin/invitations` 发起邀请 → **另一位管理员**批准 →
  被邀请人登录后打开邀请链接接受，接受后重新登录生效。
- **本地兜底 SQL**（仅测试/恢复用；提权后必须重新登录）：
```bash
docker exec -i mysql sh -c 'mysql --default-character-set=utf8mb4 -utsuk1 -p"$MYSQL_PASSWORD" its_mygo' -e "UPDATE users SET role='ADMIN' WHERE username='testuser';"
```
管理端入口：登录后顶栏用户面板里的「管理后台」，或直接访问 `/admin`。
**种子数据**（两条 SQL，按顺序都要导）：
[sql/seed-data.sql](sql/seed-data.sql)（**8 个分类、44 个商品 + 规格/SKU**）与
[sql/seed-product-details.sql](sql/seed-product-details.sql)（**44 个商品的 `products.detail`
商品详情文案**，按商品名 UPDATE；`seed-data.sql` 不带 detail 字段）。导入方式：

```bash
# 1) 基础种子（清空重建分类/商品/SKU）
docker exec -i mysql sh -c 'mysql --default-character-set=utf8mb4 -utsuk1 -p"$MYSQL_PASSWORD" its_mygo' < sql/seed-data.sql
# 2) 补商品详情（必须在上一步之后，按 name 匹配）
docker exec -i mysql sh -c 'mysql --default-character-set=utf8mb4 -utsuk1 -p"$MYSQL_PASSWORD" its_mygo' < sql/seed-product-details.sql
```

> ⚠️ **只导第一条会出现“商品详情空白”**（2026-11-07 踩过：开发库只导了 seed-data.sql，
> `products.detail` 全 NULL，详情页没内容）。两条都导完后再清缓存（`its-my-go:product:*`）。

> ⚠️ **导完种子数据要重启后端** —— 布隆过滤器只在启动时预热，
> 应用运行期间手工插的商品不在过滤器里，点详情会被判"不存在"（见 §5.12 的说明）。

> **本地商品图（2026-10-24，仅本机数据、不在 Git 里）**：44 个种子商品现已全部配图，
> 其中 40 张通过 Bing 图片搜索抓取，上传到 MinIO `products/seed/<id>.<ext>`，
> 并同步更新 `products.main_image` 与对应 `product_skus.image`；其余 4 个商品
> （1762–1765）沿用原有上传图。抓取按“商品名 + 官方 / 产品图”多轮检索，
> **系列型号（如联想海豚、H3C MSR 系列）不保证精确对应，匹配度从宽**。
> 另抓取 8 个品牌图标，统一裁成 160×160 PNG，存 `brands/<slug>.png`；
> 并为商品图生成 45 张 400×400 缩略图，存 `products/thumbs/`（DB 里是 `thumb_image`）。
> **`seed-data.sql` 里没有图片 URL**，换机器导种子数据后图片不会自动恢复，
> 需重新上传或另写导入脚本。图片来源为搜索引擎结果，仅作本地演示。

**页面要点**（细节见 [implementation.md](docs/implementation.md) §4）：

- 首页首屏「品类栏 + 轮播 + 品牌专区」三栏（190px + 1fr + 240px，高 428px —— 由品类内容
  `scrollHeight` 375 + 头部量出来的，少了会出滚动条）；`el-carousel` 的 `height` 只认像素，
  需用 `:deep(.el-carousel__container){height:100%}` 撑满；≤820px 品类栏收横向滚动条；
  品牌专区再点已选中的品牌即取消筛选（回全部商品）
- 商品详情「左图右信息」：规格按钮组按**数值升序的 `specValueIds`** 匹配 SKU（必须与后端
  生成顺序一致）；库存取详情 `skus[]` 的实时值，`GET /api/products/{id}/stock` 只给加购失败后刷新；
  同类商品取同分类 8 条后内存排掉自己、留 4 条
- 结算页两种来源共用：带 `?productId=&skuId=&quantity=` 是立即购买，不带从购物车勾选行下单；
  **提交令牌进页面时先领**、提交时复用（提交时才领，连点两次会各领一个，防重就失效）
- 登录 / 注册同页签、`?redirect=` 回跳；用户名 / 密码为空时提交按钮置灰；
  注册需二次确认密码，并勾选《用户协议》《隐私政策》后才能提交（链接新标签打开，
  点击不会误切换勾选）；页脚演示账号上线前要拿掉
- 用户中心 `/user` 是嵌套路由 + `meta.requiresAuth` 守卫；订单页六个 Tab 是一个列表按状态筛
- 顶栏角标：登录后前端 30 秒轮询 `GET /api/badges` 一次拿齐购物车 / 消息未读 / 可领券；
  消息未读另每 10 秒调 `/api/chat/unread-count` 补一轮，`visibilitychange` / 窗口 `focus`
  时立即刷新（聊天页外没有 SSE，不能等定时器）。**角标只计数，不做任何过期 / 自动清零**。
  购物车角标缓存失效走 Spring 事务事件（`CartChangedEvent` → `CartBadgeEvictListener`，
  `AFTER_COMMIT` + `fallbackExecution`：有事务的写路径提交后删，无事务的写路径立即删）

### 3.5 会话内表单协议（refund_reason，2026-11-07）

`itsmygo-app/src/main/proto/agent.proto` 从 rag_helper 原样复制；`final.forms` / `formResult` 由
`AgentEventConverter` 与 `AgentChatServiceImpl` 透传，不落 Java 表、无数据库迁移。
退款原因的选项在 Java 侧用 `AfterSaleService.reasons()` 补全并按同一字典校验；
`formResult` 用 Redis SETNX 一次性消费（TTL 660 秒，Redis 故障降级放行）；
`address_edit` 走内部工具 `POST /internal/agent/actions/address`。

**完整机制、验证与遗留见 [implementation.md](docs/implementation.md) §3.38。**

---

## 4. 环境与约定（已就绪，勿重复劳动）

### 4.0.0 ⛔ 铁律：开发 / 演示 / 生产环境只能同时启动一个（2026-11-07 用户定）

三个环境**不允许并行运行**，切换前必须先停掉当前环境：

| 环境 | 启动方式 | 停止方式 |
|---|---|---|
| **开发** | `npm run dev:joint`（dev-infra 中间件 + 本机 ItsMyGo 前后端 + rag_helper venv） | `npm run dev:joint:stop`（应用进程 + dev-infra 容器一起停，只停不删） |
| **演示** | `./deploy.sh joint`（本机 Docker 全栈，8088） | `./deploy.sh joint-down`（或 `./deploy.sh down`） |
| **生产** | VM 离线包 `~/itsmygo-offline/start.sh` | VM 上 `~/itsmygo-offline/stop.sh` |

原因：开发与演示抢 3306/6379/9000/5672，并行会端口冲突、连错库、出现“两套数据”的假故障
（2026-11-07 已因并行排查浪费两次）；生产虽在独立 VM，切换环境时也按同一规矩串行操作，
避免“本机在跑一套、VM 又改一套”造成的状态混乱与误发版。

### 4.0 ⚡ 动手前先确认这些在不在跑

上一次会话结束时**后台跑着这些进程**，但它们随会话结束就可能没了 ——
**先确认再动手，别直接重复启动，会撞端口**：

| 服务 | 端口 | 起来的方式 | 怎么确认 |
|---|---|---|---|
| 后端 | 8080，或项目根 `.env` 的 `SERVER_PORT`（本机 8083） | `./mvnw spring-boot:run` | `curl http://localhost:<端口>/api/health` |
| 前端 | 5173 | `cd frontend && npm run dev` | 浏览器开 http://localhost:5173 |
| MySQL / Redis / MinIO | — | `docker start mysql redis minio` | `docker ps` |

- **后端端口是项目级配置**（2026-12-05）：`application.yml` 的 `server.port` 读
  `${SERVER_PORT:8080}`，Vite 的 `/api` 代理与 `dev-joint` 的健康检查也读同一个值。
  本机 8080 被 Tomcat 11.0.7 占用，`.env` 里写 `SERVER_PORT=8083`。
  踩过的坑：Vite 代理默认写死 8080，Tomcat 一起，页面就报「网络异常 / 分类下没有商品」。
  Docker 部署不受影响（容器内固定 8080，由 `BACKEND_PORT` 映射宿主机）。
- 临时指向另一套后端（如 Apifox 测试库实例 8082）时，起前端可加
  `API_TARGET=http://localhost:8082`，优先级高于 `.env`。
- **客服回调**：rag_helper 的工具回调靠它的 `ITS_MYGO_BASE_URL` 找 Java。
  `dev:joint` 启动 rag_helper 时会按本项目的 `SERVER_PORT` 自动注入；手工单独起
  rag_helper 时要在那边 `.env` 同步配（本机 8083），否则 Agent 回「商品数据取不到 / 接口暂时不可用」。

**端口被占但进程是僵尸时**（我踩过两次：停后台任务没杀干净 Java 进程）：

```bash
netstat -ano | grep ":8080" | grep LISTENING     # 查 PID
taskkill //PID <pid> //F                          # 杀
```

**启动后端时不要加 `| tail`** —— tail 要等进程结束才输出，会把日志全憋住，
出问题的时候什么都看不到。让日志直接落到后台任务文件里。

### 4.1 JDK 与 Maven

- **dev-joint 的 JDK 改为项目级解析**（2026-12-05）：优先读项目根 `.env` 的 `JAVA_HOME`，
  其次进程环境变量 `JAVA_HOME`，最后按 PATH 探测；三者都校验主版本 ≥ 17，不合格直接报错，
  不会静默用 Java 8/11。子进程里还会清掉 `JRE_HOME`（它曾被 Tomcat 启动脚本优先采用，
  把 JVM 引到 Java 8 —— 2026-12-05 踩过）。换机器改 `.env` 一行即可。
- 本机 `.env` 已配 `JAVA_HOME=C:/Users/28470/.jdks/jbr-17.0.14`；用户级 `JAVA_HOME`
  也指向它（2026-10 改），但启动脚本不再依赖用户环境变量。
- 本机 JDK 清单：`~/.jdks/jbr-17.0.14`（17）、`~/.jdks/ms-11.0.27`（11）、
  `D:\Java`（23）、`C:\Program Files\Java\jdk1.8.0_201`（8）
- 命令行直接跑 Maven 时若 `java -version` 显示 1.8，说明继承了旧环境，
  可显式指定 `JAVA_HOME="C:/Users/28470/.jdks/jbr-17.0.14"`

### 4.2 Maven 镜像

- `C:\Users\28470\.m2\settings.xml` 已配**阿里云镜像**
  （`https://maven.aliyun.com/repository/public`，`mirrorOf=central`）
- 起因：直连 `repo.maven.apache.org` 下载被截断，报
  `java.io.EOFException: Unexpected end of file from server`
- 若再遇下载类错误，先查镜像配置；必要时用 `-U` 强制重试

### 4.3 开发环境中间件（已统一到 `dev-infra/`）

日常开发用的所有基础设施（ItsMyGo + rag_helper 共用）统一在**仓库内 `dev-infra/`**：
一个 compose 项目 `dev-infra`，Docker Desktop 只显示一个分组。

```bash
cd dev-infra
docker compose --env-file .env up -d
docker compose --env-file .env ps
# 可选知识图谱（默认不启动）
docker compose --env-file .env --profile kg up -d neo4j
```

容器名 / 端口 / 数据卷都与旧的一致：`mysql` 3306、`redis` 6379、`minio` 9000/9001、
`its-my-go-rabbitmq` 5672/15672、`mongo` 27017、`milvus-standalone` 19530
（另含 `mongo-express` / `attu` / `milvus-etcd`）；`neo4j` 7687 是**可选组件，默认不启动**，
放在 `kg` profile 下，`NEO4J_ENABLED=false` 时无需拉起。

- **演示环境**不用这份：`./deploy.sh`（根 `docker-compose.yml`，独立 `its-my-go-*` 卷，8088）；
- **生产环境**在 VM 上用离线包（同款根 compose + offline 覆盖），与 `dev-infra` 无关；
- 数据卷全部声明为 `external`，`down` 不会删数据；`.env` / `backup/` 已 gitignore。

**开工前先确认这些容器都在跑**（Docker Desktop 重启后不保证自动拉起）：

```bash
docker ps --filter "name=^(mysql|redis|minio)$" --format "table {{.Names}}\t{{.Status}}"
```

| 容器 | restart policy | 实际行为 |
|---|---|---|
| `mysql` | `unless-stopped` | 一般能自动起；**但被显式 stop 过就不会** —— 它曾停摆两个月（2026-10-12 才拉起） |
| `redis` | `no` | **不会**自动起，必须手动 |
| `minio` | `no` | **不会**自动起，必须手动 |

| 中间件 | 连接 | 本项目隔离方式 |
|---|---|---|
| MySQL 8.0（`mysql`） | `localhost:3306` | 开发库 `its_mygo`；**测试库 `its_mygo_test`** |
| Redis 7（`redis`） | `localhost:6379` | 开发 db 0、**测试 db 1**；key 前缀一律 `its-my-go:` |
| MinIO（`minio`） | `localhost:9000`（Console `:9001`） | 独立 bucket `its-my-go-product-images` |

**测试库**（为什么这么分见 §5.20）：测试跑在自己的库和 Redis db 上，与开发数据互不影响。
**库要事先建好** —— Flyway 只建表不建库；建库命令写在
`itsmygo-app/src/test/resources/application-test.yml` 顶部的注释里，直接复制执行即可。

- `mysql` 容器里还有 `dw` / `meta` / `pharma_db` 三个**别的项目**的库，**不要动**
- **MinIO 是 rag_helper 在用的实例**：它的 bucket 是 `rag-helper-knowledge-files`
  （已配公网只读策略），本项目**不许读写它**；本项目一律用 `its-my-go-product-images`
- MinIO 凭据与 rag_helper 共用（在容器环境变量里），M2 落地对象存储时写进 `.env`
- ⚠️ 该实例用的是 MinIO **默认凭据**，且端口绑定在 `0.0.0.0`。
  本机开发可接受，但**别把 9000 / 9001 暴露到公网**

### 4.4 命名约定（硬约束）

本项目**若**创建任何 Docker 资源（卷 / 网络 / 容器）或其他外部资源（MinIO bucket、
数据库 schema），名字一律以 **`its-my-go`** 开头。

⚠️ **前缀是 `its-my-go`（三个词、两个连字符）** —— 不是 `itsmygo`，也不是 `its-mygo`。
用户最初口述时写的是 `its-mygo`，2026-10-13 已确认统一用 `its-my-go`。

**不依赖 Compose 从目录名推导的默认前缀**（那会得到 `itsmygo_`）。

来源：`rag_helper/docker/redis-compose.yml` 的注释 —— 本机同时存在
`docker_mysql_data` / `docker_qdrant_data` / `docker_es_data` 等看不出归属的旧卷。

### 4.5 凭据

数据库口令走 `.env`，**绝不提交进 Git** —— ItsMyGo 的 GitHub 仓库是**公开**的。

### 4.6 提交信息

Conventional Commits，**描述用中文**（与 `rag_helper` 保持一致）：

```
<type>(<scope>): <subject>
```

`type` 取 `feat` / `fix` / `docs` / `style` / `refactor` / `perf` / `test` /
`build` / `ci` / `chore` / `revert`；`scope` 用短词（如 `order` / `product` / `auth`）。

### 4.7 Docker 部署（2026-10-25 新增，2026-11-07 更新环境分层）

> ⚠️ **三个环境只能同时启动一个**，见 §4.0.0；切换前先停当前环境。

**三种环境并存**：

| 环境 | 适用 | 命令 |
|---|---|---|
| 开发 | 日常改代码 | `npm run dev:joint`（dev-infra 中间件 + ItsMyGo 前后端 + rag_helper venv，一键联合）；或手动 `cd dev-infra && docker compose --env-file .env up -d` + 本机跑应用（§4.0） |
| 演示（本地全栈） | 新克隆、演示 | `./deploy.sh`（8088）；联合客服用 `./deploy.sh joint` / `npm run deploy:joint` |
| 生产（内网 VM） | 离线包部署 | `~/itsmygo-offline/start.sh`（=`install.sh`，幂等拉起两套栈）；`status.sh` / `stop.sh`；发版换镜像仍按 [docs/deployment.md](docs/deployment.md) 流程 |

**`deploy.sh` 做了什么**（`deploy.ps1` 等价）：复制 `.env.example` 为 `.env` →
补齐 JWT / DB / RabbitMQ / MinIO 随机密码 → 生成 `admin` 初始密码并打印一次 →
`docker compose up -d --build` → 等 `/api/health` → 商品表为空时导入 44 个演示商品。
`up --no-seed` 跳过演示数据；密码都写在 `.env`，重复执行不会重新生成。

**生产（演示）环境是一台内网 VM**（DHCP、离线镜像包、图片同源）—— 机器与网络、
部署形态、已知缺口都记在 [docs/deployment.md](docs/deployment.md) 的
「生产（演示）部署：内网 VM」一节，本文不重复。
✅ **VM 上的后端跑的是 `prod` profile**：compose 已透传 `SPRING_PROFILES_ACTIVE`，
VM 的 `ItsMyGo/.env` 设了 `prod`（日志级别/关 SQL 明细按 `application-prod.yml`）。

**Compose 服务与端口**（都可用 `.env` 覆盖）：

| 服务 | 容器 | 宿主机端口 | 变量 |
|---|---|---|---|
| MySQL 8 | `its-my-go-mysql` | 3306 | `MYSQL_PORT` |
| Redis 7 | `its-my-go-redis` | 6379 | `REDIS_PORT` |
| MinIO | `its-my-go-minio` | 9000 / 9001 | `MINIO_PORT` / `MINIO_CONSOLE_PORT` |
| RabbitMQ | `its-my-go-rabbitmq` | 5672 / 15672 | `RABBITMQ_PORT` / `RABBITMQ_CONSOLE_PORT` |
| 后端 | `its-my-go-backend` | 8080 | `BACKEND_PORT` |
| 前端 Nginx | `its-my-go-frontend` | 8088 | `FRONTEND_PORT` |

**地址分离（关键）**：`itsmygo.minio.endpoint` 是**后端容器**访问 MinIO 的地址
（`http://minio:9000`）；`itsmygo.minio.public-endpoint` 是**浏览器**访问图片的地址
（`http://localhost:9000` 或内网 IP）。`StorageServiceImpl` 只把后者拼进返回 URL；
若混用，浏览器会拿到 `minio:9000` 这种解析不了的地址。

**前端构建**：`VITE_TMAP_KEY` 在 `npm run build` 时写进静态文件，因此通过 Compose
build args 传入，改运行时环境变量无效。

**命名**：容器/卷/网络全部 `its-my-go-*`；网络 `its-my-go-net` 同时用于联合部署。
**seed profile**：`docker compose --profile seed run --rm seed`，依次导入
`sql/seed-data.sql` + `sql/seed-product-details.sql`（后者补商品详情，缺了详情页会空白）。

**联合部署**：ItsMyGo 的 backend 在 `its-my-go-net` 上有别名 `its-my-go-backend`；
rag_helper 的 `agent-grpc` / `agent-import` / `agent-http` 分别别名
`rag-agent` / `rag-import` / `rag-chat`。
Java 侧用 `RAG_AGENT_GRPC_TARGET=rag-agent:8003`、`RAG_AGENT_IMPORT_URL=http://rag-import:8001`、
`RAG_AGENT_EVAL_URL=http://rag-chat:8002`（注意：Compose 读的是 `RAG_` 前缀变量，
避免 `.env` 里本地调试的 `AGENT_GRPC_TARGET=127.0.0.1:8003` 泄漏进容器）。
完整命令见 README「与客服智能体联合部署」。

### 4.8 性能基线与压测方法（2026-11-02）

**环境**：Windows 11 / JDK 17 / 后端 `java -jar` / 共用 MySQL 8 + Redis 7 + MinIO /
本项目 RabbitMQ；`ab` 与后端**同机**（客户端与服务端抢 CPU，结果偏保守）。

**连接池**：压测时用启动参数 `--spring.datasource.hikari.maximum-pool-size=50
--spring.datasource.hikari.minimum-idle=10`，没有改 `application.yml`。
默认 10 连接是压测前的瓶颈，正式压测必须调大。

**读接口基线**（`ab -k`，预热后）：

| 接口 | 并发 | QPS | P50 | P95 | P99 |
|---|---:|---:|---:|---:|---:|
| `GET /api/products` | 50 / 100 / 200 | 1181 / 2255 / **2631** | 35 / 42 / 74ms | 68 / 62 / 119ms | 185 / 76 / 137ms |
| `GET /api/products/{id}` | 50 / 100 / 200 | 1989 / 3222 / **3466** | 24 / 30 / 56ms | 34 / 39 / 67ms | 41 / 42 / 75ms |
| `GET /api/categories` | 50 | **6969** | 7ms | 10ms | 12ms |
| `GET /api/products/brands` | 50 | 4254 | 12ms | 16ms | 19ms |
| `GET /api/products/{不存在}` | 50 | **8505** | 5ms | 10ms | — |
| `GET /api/orders/token` | 50 | **7354** | 6ms | 9ms | 10ms |

全部零失败。缓存效果：商品列表首访 151ms，命中后 21ms。布隆过滤器把不存在的商品
挡在 DB 之前（8505 QPS）。JVM：Full GC 0 次，年轻代 75 次共 0.35 秒，堆 148MB / 364MB。

**下单链路**（库存临时设为 5，10 个并发抢）：

- 5 成功 / 5 库存不足，总耗时 342ms，成功请求 332–339ms
- 数据一致：DB 库存 0、Redis 库存 0、订单 +5、订单项 +5、订单号无冲突
- 支付幂等：同一订单 5 并发支付 → 1 成功、4 被状态机拒绝、`payments` 只有 1 条
- 300ms 级延迟来自同一 SKU 行的串行更新（Redis 预扣 + DB 条件更新），不是锁缺陷

**压测时注意**：

1. **`ab` 的 `Failed requests` 会把响应长度变化算成失败**。加购接口返回购物车快照，
   数量累加后 body 长度变化，500 次里有 496 次被 ab 标成失败，但日志里没有任何业务异常。
   判断失败要看 `Non-2xx` 和日志，不能只看 `Failed requests`。
2. **下单限流 10 次/60s/用户**（`@RateLimit(scene="order")`）。单用户最多 10 并发，
   想压更大吞吐要多用户，或只压令牌接口。
3. **压测前必须记录基线并准备清理**：订单/订单项/支付要按订单号前缀删除，库存要恢复，
   Redis 的 `its-my-go:stock:sku:*` 与 `its-my-go:order-token:*` 要清。
4. 本轮测试数据全部清理，订单 34 / 订单项 36 / 支付 20 与压测前一致。

**可复现计划（2026-12-12）**：核心业务接口的 JMeter 计划在
[jmeter/its-mygo-core.jmx](jmeter/its-mygo-core.jmx)，覆盖公开浏览 / 登录读 / 购物车 /
下单支付，前置条件、限流约束与清理 SQL 见 [jmeter/README.md](jmeter/README.md)。

### 4.9 新功能开发流程（文档先行 + 自动推送，2026-11-05 定）

**总原则**：**先读需求再动手；需求由用户敲定后才落文档；文档先行、代码其后；改完自动提交推送。**
这条是「怎么做新功能」的唯一权威流程 —— 其他文档（CLAUDE.md、README）只做一句话引用，不再各自表述。

1. **先读需求文档**：开工前读 [docs/requirements.md](docs/requirements.md)
   （当前范围 / 验收标准 / 范围外 / 待定问题），确认要做的功能落在哪一档。
2. **等用户敲定功能**：**不要自行扩需求**。用户明确说「要做 X」之后才进入下一步；
   讨论中、脑暴中的想法只留在对话里，不往文档里写。
3. **把敲定的功能补进 requirements**：按章节落到对的地方 —— 功能需求 / 非功能需求 /
   范围外 / 待定问题；已实现的标状态。**这一步在写代码之前完成。**
4. **自评审新增需求**（代理自己过一遍，必要时向用户确认）：
   - 与现有能力是否重叠？能不能复用已有机制（缓存 / 令牌 / 限流 / 动作层…）而不是新造？
   - 边界与验收到不到「能写成测试断言」的程度？写不出来就是需求没想清；
   - 是否触碰**跨仓库契约**（`rag_helper/proto/agent.proto`、`/internal/agent/**`、内部事件）？
     碰了要先跟用户确认并同步改 rag_helper，禁止单方面改；
   - 是否引入新的并发 / 一致性风险？对照 §5 末尾的高并发清单；
   - 是否与 requirements 的「明确不做」冲突？冲突就先回用户确认；
   - 评审结论写回 requirements（待定问题或备注），或直接在回复里跟用户确认。
5. **再改架构选型文档**：影响选型 / 总体架构 / 契约概览 / 决策记录时，**先改
   [docs/architecture.md](docs/architecture.md) 再写代码**（新决策补 D 编号并写理由与代价）。
6. **开发代码**：含测试；过程中发现的新坑随手记下来（最后统一进 HANDOFF §5）。
7. **开发完再改技术实现文档**：[docs/implementation.md](docs/implementation.md) 是**代码的镜像**，
   必须同步机制、关键取舍与踩到的坑（实现变了却不更新 = 文档失真）。
8. **最后处理 HANDOFF 与 README**：HANDOFF 记进度 / 下一步 / 坑（§6 加一条历史记录，
   含「背景 / 改动 / 验证」）；README 只同步门面级信息（进度表、技术栈、文档表）。
9. **自动提交并推送**：Conventional Commits（描述用中文，见 §4.6）→ `git add` 相关文件 →
   `commit` → `git push` → 用 `git fetch` + `git status -sb` 验证结果。
   **push 报错时先核对真实状态**（本机有过「报错但已成功」，见 §5.18），**禁止 `--force`**。

**为什么是这个顺序**：需求没敲定就写代码 = 返工；架构没想清就写代码 = 后面翻结构；
实现文档不跟上 = 文档失真、后来人按旧做法改新代码；HANDOFF / README 最后写 = 避免每一步
都去改状态层，产生噪音提交。

**与其他约定的关系**：本文顶部的「改动顺序」、CLAUDE.md 的「同步文档」条目都**以本节为准**
（已合并）；提交信息规范见 §4.6；git / 推送的坑见 §5.18。

---

## 5. 踩过的坑

### 5.1 ★ Spring Boot 4 把自动配置拆成了独立模块（2026-10-12 踩到）

**这是 Boot 4 与 Boot 2/3 最大的实操差异，不知道就会卡住。**

第三方库只加「库本身」的依赖**不会激活它的自动配置**，必须同时引入 Spring Boot 官方的
对应模块 / starter：

| 想做的事 | Boot 2/3 的写法 | **Boot 4 必须这样** |
|---|---|---|
| 引入 Flyway | `org.flywaydb:flyway-core` | **`org.springframework.boot:spring-boot-starter-flyway`** |
| MockMvc 测试 | `spring-boot-starter-test` 自带 | 另加 **`spring-boot-starter-webmvc-test`** |

**症状**：加了 `flyway-core` 后应用照常启动、测试照常跑，但 **Flyway 一条迁移都不执行**，
日志里连 Flyway 字样都没有 —— 因为 `FlywayAutoConfiguration` 根本不在 classpath 上。

**排查陷阱**：Spring Boot 启动时如果**没有任何组件用到 DataSource**，
HikariPool 会推迟到首次使用时才初始化。日志里 `Started ItsMyGoApplicationTests`
出现在 `HikariPool - Starting...` **之前**，就是「数据源没人用」的信号 ——
所以**「应用启动成功」不代表数据源和迁移就绪**。

**包路径也变了**（Boot 4 模块化后）：

| 类 | Boot 3 及以前 | Boot 4 |
|---|---|---|
| `AutoConfigureMockMvc` | `org.springframework.boot.test.autoconfigure.web.servlet` | **`org.springframework.boot.webmvc.test.autoconfigure`** |

**规矩**：以后加任何新集成（Spring Security、springdoc 等），**先确认 Boot 4 里它的自动配置
在哪个模块**，别直接照抄 Boot 3 的教程。

### 5.2 ★ Spring Boot 4 默认用 Jackson 3，包名变了（2026-10-12 踩到）

**`ObjectMapper` 的包名从 `com.fasterxml.jackson.databind` 变成了 `tools.jackson.databind`。**

Boot 4.1.1 的 JSON 实现是 **Jackson 3**（依赖树里是 `tools.jackson.core:jackson-databind:3.1.5`）。
照抄 Boot 3 的代码写 `import com.fasterxml.jackson.databind.ObjectMapper`，
**编译直接失败**：`程序包 com.fasterxml.jackson.databind 不存在`。

**最容易误判的地方**：依赖树里**同时存在** `com.fasterxml.jackson.core:jackson-databind:2.21.5` ——
那是 `jjwt-jackson` 带进来的 **Jackson 2**，scope 是 `runtime`，**不是** Boot 自己用的那个。
别被它误导以为包名没变。

**规矩**：在 Boot 4 项目里写 Jackson 相关代码，一律用 **`tools.jackson.*`**。

### 5.3 ★ MyBatis-Plus 3.5.9+ 把分页插件拆出去了（2026-10-13 踩到）

**只加 `mybatis-plus-spring-boot4-starter` 是不够的。** 从 3.5.9 起，分页等功能连同
JSqlParser 一起被拆成独立模块，得显式补：

```xml
<dependency>
    <groupId>com.baomidou</groupId>
    <artifactId>mybatis-plus-jsqlparser</artifactId>
    <version>${mybatis-plus.version}</version>
</dependency>
```

**症状**：编译报 `找不到符号: 类 PaginationInnerInterceptor` ——
`mybatis-plus-extension` 的 `plugins/inner` 包下只剩 `OptimisticLockerInnerInterceptor` 等。

**还有一件必须做的事**：分页拦截器**不会自动注册**。不写下面这个 bean，
`selectPage` 既不拼 `LIMIT` 也不查总数，**`total` 恒为 0**：

```java
@Bean
public MybatisPlusInterceptor mybatisPlusInterceptor() {
    MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
    interceptor.addInnerInterceptor(new PaginationInnerInterceptor(DbType.MYSQL));
    return interceptor;
}
```

### 5.4 ★ MinIO SDK 8.6.0 带的 okhttp 5 拉不到实际 class（2026-10-13 踩到）

`io.minio:minio:8.6.0` 依赖 `okhttp:5.1.0`，但那个 jar **只有 1528 字节、3 个文件**
（`kotlin-project-structure-metadata.json` 之类）—— 它是 **Kotlin Multiplatform 的元数据空壳**，
真正的 class 在 `okhttp-jvm` 变体里。**Maven 不读 Gradle Module Metadata**，
所以只拿到壳，编译时报 `无法访问 okhttp3.HttpUrl`。

（`okio` 没这问题，因为它的 pom 显式声明了 `okio-jvm`；okhttp 没有。）

**本项目的解法：用 `io.minio:minio:8.5.17`** —— 依赖纯 Java 的 okhttp 4.12，
依赖链干净，也不会把 Kotlin 运行时拖进 classpath。

将来若要升到 8.6+，得显式补 `com.squareup.okhttp3:okhttp-jvm`。

### 5.5 共用 Redis 的内存策略约束

`redis` 容器以 `--maxmemory 256mb --maxmemory-policy volatile-lru` 启动。
该策略下**只有带 TTL 的 key 会被淘汰** —— 本项目若写入**不带 TTL 的 key**，
内存打满时写入会**直接报错失败**，而不是被淘汰。

**因此：本项目所有 Redis key 必须带 TTL，且一律以 `its-my-go:` 开头。**
（已有回归用例 `SharedRedisTest` 守着这两条。）

### 5.6 库存扣减（M3 已实现，细节见 implementation §3.8）

并发下不能超卖。已落地**两层防线**：Redis Lua 原子预扣（挡流量）+
数据库 `UPDATE ... WHERE stock >= ?`（**最终真相**）。

**不要**写成「先 select 查库存、再 update 扣减」—— 那是面试必被问穿的两步竞态，
并发下会互相覆盖（丢更新）。

回归保障：`StockConcurrencyTest` —— 10 个买家并发抢 5 件，断言恰好 5 成功。

### 5.7 ★ Redis 和数据库不在同一个事务里（2026-10-15 立规矩）

**`@Transactional` 只回滚数据库，不会回滚 Redis。** 任何「先动 Redis 再动数据库」
的写入逻辑，都必须在 catch 里手动补 Redis。

本项目下单流程的做法：用一个 `Map<Long, Integer> reserved` 记下已扣过的商品，
异常时 `reserved.forEach(stockService::release)`；数据库那边交给 `@Transactional`。

**回补时只补已存在的键** —— 键过期后再 `INCRBY` 会凭空造出一个错误的库存值。

### 5.8 订单快照

`order_items` 必须冗余存下单时的**商品名、单价、图片**；`orders` 还要冗余存
**收货人/电话/地址**。商品改价、用户改地址，历史订单都不能跟着变。

**图片快照可能为空**（历史数据 / seed 重置后商品被删）。读取订单时只对空图用
当前 SKU / 商品图兜底（`fillMissingProductImages`），其余快照字段绝不兜底；
商品已删除的订单保持无图，前端显示首字占位。

### 5.9 Boot 4 把 AOP 的 starter 改名了（2026-10-15 踩到）

**`spring-boot-starter-aop` 在 `4.0.0-M2` 之后就不发布了**，现在叫
**`spring-boot-starter-aspectj`**。按老名字加依赖会解析不到。

这是本项目踩到的**第四个** Boot 4 模块化差异，前三个见 §5.1（自动配置拆模块）、
§5.2（Jackson 3 包名）、§5.3（MyBatis-Plus 分页拆包）。

**规矩不变**：加任何新集成前，先去 Maven 仓库确认 Boot 4 里它叫什么、还在不在。

### 5.10 测试类继承基类要一致（2026-10-15 踩到）

`ApiTestBase` 是 M2 才引入的，而 `AuthControllerTest` / `AddressControllerTest`
是 M1 写的 —— 它们**没继承基类**，导致基类里的清理逻辑对它们从来没生效过。

加了限流之后这个问题才暴露：这两个类的用例累积注册计数，跑几个就撞 429。
排查绕了很久，因为「单独跑通过、全量跑失败」很容易误判成顺序问题或残留数据。

**教训**：
1. 引入基类后要**回头把老测试类也接上**，别只给新测试用
2. 共享状态（Redis 计数器、缓存）的清理放在**实际要打接口的 helper 里**，
   比依赖 `@BeforeEach` 可靠 —— 后者在抽象父类上的行为不如预期
3. **抽象父类上的 `@TestPropertySource` / `@ActiveProfiles` 不要指望它可靠**：
   实测出现过同一个类里既有 `开关=true` 又有 `开关=false` 的情况

### 5.11 Windows 开发 + Linux CI：`mvnw` 缺可执行位（2026-10-15 踩到）

CI 跑 `./mvnw` 报 **`Permission denied`（exit 126）**。

**Windows 上的 git 不记录 Unix 可执行位**，checkout 出来是 `100644`，
到了 Linux 就不能直接执行。

修法是改 **git 索引里的模式**，而不是在 CI 里 `chmod +x` 绕过去：

```bash
git update-index --chmod=+x mvnw
git ls-files -s mvnw        # 应该显示 100755
```

这样任何人 clone 下来都是可执行的。同理适用于任何需要在 Linux 上执行的脚本。

### 5.12 MinIO 在 CI 里起不来（2026-10-15 踩到，尚未解决）

**MinIO 2025 年停止了官方镜像与二进制的公开分发**：

| 源 | 结果 |
|---|---|
| `minio/minio`（Docker Hub） | `denied: requested access to the resource is denied` |
| `bitnami/minio:latest` | `manifest unknown`（tag 已下架） |
| `dl.min.io/.../minio`（二进制） | **`410 Gone`** |

你本地能跑是因为镜像早就拉下来了，CI 上从零开始就拉不到。

**当前的应对**：`StorageServiceTest` 用 `@DisabledIfEnvironmentVariable(SKIP_MINIO_TESTS)`
跳过（该类共 4 条用例），CI 里设 `SKIP_MINIO_TESTS=true` ——
**CI 跑 320 条，本地跑全部 324 条**。
这是**已知并记录的缺口，不是遗漏**。

**将来要补的话**，可选方向：找 MinIO 的历史镜像 tag、换成别的 S3 兼容实现
（如 LocalStack / SeaweedFS）、或者把上传逻辑抽象成接口后在测试里用假实现。

### 5.13 缓存击穿：用互斥锁护住缓存加载（2026-10-15 补）

库存键过期的那一瞬间，N 个并发会同时发现键不存在、**一起打向数据库** ——
而「不让请求打到数据库」恰恰是这层缓存存在的意义。
`setIfAbsent` 只能保证写入唯一，**挡不住重复查询**。

解法：**SETNX 抢加载锁 + 双重检查 + 落锁的线程自旋等待**（细节见 implementation §3.8）。

**实测**：`StockCacheBreakdownTest` 用 20 并发 + 故意 200ms 慢查询，
有锁时数据库只被查 **1** 次，临时去掉锁会变成 **20** 次。

**写任何「缓存未命中就回源」的逻辑都要过一遍这个检查** —— 不只是库存，
商品详情、分类树将来加缓存时同样适用。

## 本项目已知但**尚未处理**的高并发问题

按优先级记在这里，动手前先看有没有已解决的：

| 接口限流 | ✅ 已解决 | 注解式（AOP + Redis Lua 固定窗口），见 implementation §3.11 |
| ~~重复提交订单~~ | ✅ 已解决 | 一次性提交令牌（`GET /api/orders/token` + `DEL` 原子消费），见 implementation §3.7 |
| ~~缓存穿透~~ | ✅ 已解决 | 布隆过滤器（`ProductBloomFilter`），见 implementation §3.9 |
| ~~缓存雪崩~~ | ✅ 已解决 | 缓存 TTL 统一带 ±抖动，见 implementation §3.9 |
| ~~查询无缓存~~ | ✅ 已解决 | 商品详情 + 分类树上 Cache-Aside，见 implementation §3.10 |
| ~~库存显示滞后~~ | ✅ 已解决 | 独立库存接口，直读 Redis 计数器，见 implementation §3.10 |
| ~~订单号冲突~~ | ✅ 已解决 | 雪花 ID（D64：MyBatis-Plus `Sequence`，订单号 19 位数字 / 支付号 `PAY` 前缀），见 implementation §3.7 |
| 连接池 | ⚠️ 用默认 | HikariCP 默认 10 连接，压测前要调 |
| 限流多实例 | ⚠️ 单体无碍 | 当前限流按 IP/用户计数，多实例下共享 Redis 所以正确；但 `@Scheduled` 建布隆过滤器会各跑一遍 |

**高并发清单到此清空**（剩下的两项都是「知道但暂时不必做」）。

⚠️ **前端接下单时必须先领令牌**：`POST /api/orders` 现在要求 `token` 字段，
不传会被拒。流程是「进结算页 → `GET /api/orders/token` → 提交时带上」。

**三个缓存相关的坑**（当天全踩了，细节见 implementation §3.10 末尾）：

1. **库存显示**已彻底与缓存解耦：新增 `GET /api/products/{id}/stock` 走 Redis 计数器
   （不查库），详情接口里的 `stock` 也换成实时值。
   **代价是新增一个同步点** —— `ProductServiceImpl.update` 改完库存必须
   `stockService.reload(id)`，否则管理员补货后顾客仍看到旧数字（这个 bug 是测试抓出来的）
2. **布隆过滤器漏手工插库的商品**：`POST /api/admin/products/rebuild-bloom` 手动重建 +
   `@Scheduled` 每天兜底。**重建必须「临时 key + RENAME」原子切换**，
   不能「先删再建」（那样中间所有商品都会被判为不存在）
3. **缓存不参与事务回滚** —— 测试里 `@Transactional` 回滚了数据库，缓存里那份还在；
   生产环境回滚事务后同样要记得缓存可能已脏

⚠️ **布隆过滤器有两个维护点**，改商品逻辑时别漏（细节见 implementation §3.9）：
新商品创建要增量 `add`；应用启动要 `ApplicationRunner` 预热 ——
预热失败会让过滤器把**所有**请求判为「不存在」，比没有过滤器更糟。

### 5.14 ★ 数据库和应用差 8 小时：MySQL 容器跑在 UTC（2026-10-16 踩到）

**症状**：刚下的订单被超时任务当成「已经放了 8 小时」**立刻取消**。

**根因**：`mysql` 容器时区是 `SYSTEM`（容器内 = UTC），开发机是 UTC+8。
`orders.created_at` 由数据库默认值写入（UTC），而 `paid_at` 等由应用写（UTC+8）——
**同一行订单里的时间戳互相差 8 小时**。

**已修**（不用重建容器，那会丢配置，而且里面还有别的项目的库）：

```bash
docker exec mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" \
  -e "SET PERSIST time_zone = \"+08:00\";"'
```

`SET PERSIST` 会写进 `mysqld-auto.cnf`，**容器重启后仍然生效** ✓
（`SET GLOBAL` 只改内存，重启就没了。）

⚠️ 两个注意点：
1. **只对新连接生效**。已建立的连接（比如正在跑的应用）还是旧时区，改完要重启应用
2. 用 `+08:00` 而不是 `Asia/Shanghai` —— 后者需要容器里导入时区表，默认没有。
   中国没有夏令时，写死偏移量没副作用

**即使时区统一了，规矩仍然成立**：比较时间时**让两边来自同一个时钟源**。
超时判断已经改成用数据库的 `NOW()`（`created_at < DATE_SUB(NOW(), INTERVAL ? MINUTE)`），
而不是拿 JVM 的 `LocalDateTime.now()` 去比 —— 后者默认两边时区一致，这个假设迟早会破。

⚠️ **历史数据**：改时区前写入的 `created_at` 是按 UTC 存的，现在按 +08:00 读会显示早 8 小时。
本地都是测试数据，无所谓；真项目里这种改动要连带做数据迁移。

### 5.15 测试并发要挑「没有唯一索引兜底」的场景（2026-10-16 踩到）

修状态流转的原子性时写了个并发支付测试，跑绿了。**但变异验证（把条件更新去掉）发现它照样通过** ——
因为 `payments.uk_order_id` 唯一索引把并发挡住了，测试**根本没测到状态机**。

换成**并发取消**才抓出问题：没有唯一索引兜底，五个并发请求会执行五次 `restoreStock`，
**库存凭空多出 4 件**。去掉条件更新后这条测试立刻失败（期望 1 个成功，实际 5 个）。

**教训**：写并发测试先问一句「这里有没有别的机制会兜住？」——
被兜底掩盖的"通过"比失败更危险，它会让人以为防线已经生效了。

### 5.16 ★ TypeScript 7 刚发布，前端工具链还没跟上（2026-10-16 踩到）

`npm install -D typescript` 默认装的是 **7.0.2**（Go 重写的那版），
而 `vue-tsc` 还不支持它，跑类型检查直接抛：

```
Error [ERR_PACKAGE_PATH_NOT_EXPORTED]: Package subpath './lib/tsc' is not defined
  by "exports" in .../typescript/package.json
```

**降到 TypeScript 5.x** 解决：`npm install -D typescript@5`。

这和 §5.1–§5.4、§5.9 是同一类问题：**依赖的"最新版"不一定是"能用的版本"**。
装之前先去 npm 看一眼生态跟没跟上。

### 5.17 在 Windows Git Bash 里给数据库/接口传中文会乱码（2026-10-16 踩到）

两个现场：

| 做法 | 结果 |
|---|---|
| `docker exec mysql -e "INSERT ... '中文'"` | 库里存成 `å¥”å›¾`（latin1 解释 UTF-8） |
| `curl -d '{"nickname":"测试用户"}'` | 后端抛 `Invalid UTF-8 start byte 0xb2` |

**都不是应用的问题**——是 Git Bash 把中文按 GBK 发出去了。
`mysql` 客户端还会另报一个 `character_set_client = latin1`（表本身是 utf8mb4，没毛病）。

**绕法**：
- SQL：写成 UTF-8 文件，`docker exec -i mysql mysql --default-character-set=utf8mb4 ... < file.sql`
- HTTP：测试时用 ASCII；要发中文就用文件 `curl -d @body.json`

**排查提示**：遇到这类问题先确认「是不是我这条命令的编码」，别一上来就怀疑应用。
看 `SHOW VARIABLES LIKE 'character_set_client'` 和响应里的错误字节，能很快定位。

### 5.18 `git push` 报错但实际成功（本机网络特征，遇见别慌）
本项目已**三次**出现「push 返回错误，但远端其实已经更新成功」：

| 时间 | 报错 | 实际结果 |
|---|---|---|
| 2026-10-12 首次推送 | `remote: Your repository is disabled`（403） | 提交已上传，远端 ref 已建 |
| 2026-10-12 M0 推送 | `cannot lock ref 'refs/heads/main': is at <新值> but expected <旧值>` | 已在远端，本地与远端一致 |
| 2026-10-16 测试库那次 | 同上，`cannot lock ref ... is at <新值> but expected <旧值>` | 已在远端，本地与远端一致 |

**第三种报错尤其有迷惑性**：它说「远端现在停在 `<新值>`，我却以为它在 `<旧值>`」——
`<新值>` 正是**你这次要推的提交**，等于直接告诉你「远端已经是新的了」。

疑似与**本机到 GitHub 的网络链路**有关（响应被截断或延迟）。

**排查规矩**：push 报错后**先 `git fetch origin`、再看 `git status -sb`** 确认真实状态。
**绝不因为报错就 `--force` 强推** —— 那才是真会丢东西的操作。

### 5.19 ★ 测试把整张订单表清空了（2026-10-16 踩到并修复）

`StockConcurrencyTest` / `PaymentConcurrencyTest` 的 `@AfterEach` 里原本写着：

```java
orderMapper.delete(null);
cartItemMapper.delete(null);
addressMapper.delete(null);
```

**MyBatis-Plus 的 Wrapper 传 `null` 不是「无条件匹配」，而是「没有 where 条件」** ——
生成的 SQL 就是 `DELETE FROM orders`，整张表清空。

这两个测试刻意不加 `@Transactional`（并发要的是真实提交），所以清理是**真删**；
而**当时开发库和测试库还是同一个库**（当天晚些就分开了，见 §5.20）—— 跑一次测试，
开发时下的订单、加过的购物车、
存过的收货地址全都没了。

**发现过程**：改完「立即购买」跑了一次全量测试，之后发现页面上的购物车空了、
`orders` 表只剩刚下的那一单，而自增 id 已经到 721（说明历史上确实有过很多订单）。

**修法**：按「本次测试造的那些行」删 —— 测试本来就维护了 `createdUserIds`，
顺着它删订单、订单项、支付流水、购物车行、地址即可。
`StockConcurrencyTest` 里那句 `orderMapper.selectCount(null)` 同理，
数全表的话库里只要有别的订单就恒真，等于没测，改成只数本次测试的买家。

**修完验证过**：跑全量测试前后对比开发数据，一条没少。

**教训**：`delete(null)` 长得像「删全部」，所以不容易被当成 bug ——
问题不在于它删了什么，而在于它删了**不属于这次测试**的东西。
写测试清理时都问一句：**这条 SQL 会碰到别人造的数据吗**。

### 5.20 ★ 测试和开发共用一个库，互相踩（2026-10-16 记录并解决）

**症状**：开发库里导入种子数据之后，
`CategoryControllerTest` / `ProductControllerTest` 有 5 条会失败 ——
它们断言的是**全表条数**，以为库里只有自己造的那一条：

```java
.andExpect(jsonPath("$.data.total").value(1));
```

报 `expected:<1> but was:<24>`。反过来也一样：测试里那些**不加 `@Transactional`**
的并发用例会往库里真写数据，污染开发环境。

**解法：测试跑在自己的库和 Redis database 上。**

| | 开发 | 测试 |
|---|---|---|
| MySQL | `its_mygo` | `its_mygo_test` |
| Redis | db 0 | **db 1** |

配置都在 `itsmygo-app/src/test/resources/` 下，两个文件：

- **`application.properties`** —— 只写一句 `spring.profiles.active=test`。
  **刻意不写成测试类上的 `@ActiveProfiles`**：两个并发测试类不继承 `ApiTestBase`
  （它们要的是另一套注解组合），用注解一定会漏掉谁。放这里对 classpath 上所有
  `@SpringBootTest` 一视同仁，也不依赖注解在父类上的继承行为
- **`application-test.yml`** —— 覆盖数据源

**Redis 也要分 db 的原因**：库存计数器、商品缓存这些 key 都按**商品 id** 命名。
两个库各自维护自己的自增序列，迟早会撞到同一个 id —— 共用 db 的话，
测试会读到开发环境的库存，反之亦然。

**效果**：本地 76 条全绿（之前 5 红），**连跑两次稳定**，跑完开发库数据一条没少。

**测试库脏了怎么办**：正常不会 —— `@Transactional` 的用例自动回滚，
并发用例自己在 `@AfterEach` 里清理（见 §5.19），实测跑完 `products` / `orders` 都是 0。
真跑脏了就 `DROP DATABASE its_mygo_test` 再重建，Flyway 下次启动会重新建表。

### 5.21 ★ SKU 化时最容易漏的两处（2026-10-16 踩到）

把价格和库存下沉到 SKU 这一轮，实际绊到的就是这两处 —— 和动手前的预判完全一致。

**① 直插库的商品没有 SKU**

「每个商品都必须有 SKU」这条规矩，走管理端 `create` 接口会自动建，
但**测试里直插 `products`、以及 `seed-data.sql` 这类直接 SQL** 都会绕过它。
症状是详情页总库存显示 0、下单永远报「库存不足」—— 看着像库存 bug，其实是数据没铺开。

这一轮里 `StockConcurrencyTest` / `PaymentConcurrencyTest` / `StockCacheBreakdownTest` /
`CacheProtectionTest` / `CacheAsideTest` **五个测试类全栽在这上面**，各补了一条默认 SKU。
`ApiTestBase.defaultSkuId(productId)` 就是为这个加的。

**② `reload` 传了商品 id**

`ProductServiceImpl.update` 里原本是 `stockService.reload(id)` —— 那时计数器按商品建，
没问题。改成按 SKU 之后，`id` 是**商品 id 却被当成 SKU id 去查**，刷新的键根本不是对的那个。

**是测试抓出来的**：`OrderControllerTest.adminStockChangeIsVisibleImmediately`
期望改完库存后详情显示 50，实际还是 5。

**教训**：这类「同一个参数名换了含义」的改造，**编译器帮不上忙**（`Long` 还是 `Long`），
只能靠「改完之后读回来对不对」的断言兜住。所以改粒度时，
优先补端到端读回来的用例，而不只是改签名。

### 5.22 ★ 管理端接 SKU / 订单时最容易漏的三点（2026-10-18 踩到 / 补齐）

**① 多规格商品的已有 SKU 库存根本没有接口能改。** 整组保存（`PUT .../skus`）
**故意不碰已有行的 stock**（否则商户改个价格就把库存冲掉），而商品更新里的
`syncDefaultSku` 对多规格是 no-op。结果是管理端能改价、能加规格，**唯独不能补货**。
本轮补了 `PUT /api/admin/products/{productId}/skus/{skuId}/stock`：
请求带 `expectedStock`，服务端用 `UPDATE ... WHERE stock = ?` 做条件更新，
被并发改过就拒绝（「库存已变化，请刷新后重试」），成功后刷 SKU 行 / 汇总 / Redis 三处。

**② 回显的 `specValueIds` 是升序串，不是规格顺序。**
后端存的是数值升序的 `"11,12"`，而展示要按「颜色、版本」的规格顺序排。
不回排就会列错位（颜色列显示出版本的值）。做法：先建 `valueId → specIndex` 映射重排，
匹配已有 SKU 时再按数值升序拼 key —— 两处都不能用字符串 `sort()`。

**③ 管理端订单列表和顾客端不是同一套返回。**
`/api/admin/orders` 返回原始 `Order`，**没有 `statusLabel`**（前端要自己映射），
而且 `status` 只支持**单个枚举精确匹配，不支持逗号分隔**（顾客端支持）。
详情要单独请求 `/api/admin/orders/{id}` 才有明细。

### 5.23 ★ 用户中心后续功能的五个坑（2026-10-18 踩到 / 补齐）

**① 重复领券默认会变成 500。** `user_coupons` 的唯一键会抛 `DuplicateKeyException`，
而 `GlobalExceptionHandler` 只认 `BizException`。必须在 `CouponServiceImpl.claim` 里
catch 并转 400「该优惠券已领取」；否则用户看到的是服务器错误。

**② 退券必须覆盖 `cancelExpired`。** 超时取消不走 `cancel()`，而是 `cancelExpired` 自己的循环。
退券逻辑抽成 `restoreCoupon(order)`，在 `cancel`、`approveRefund`、`cancelExpired`
**三处**都调；`WHERE used_order_id=? AND status='USED'` 保证幂等。
方法内部 catch + 日志，退券失败不阻断订单状态回滚。

**③ 退券后「已过期」筛选会漏。** `restoreByOrderId` 把过期券置成 `status='EXPIRED'`，
而最初「已过期」查询只认 `status='UNUSED' AND valid_to < NOW()`，两者对不上，
退回过期券在「已过期」Tab 里查不到。改成
`status='EXPIRED' OR (status='UNUSED' AND valid_to < NOW())`。
展示状态统一在 SQL 里按数据库 `NOW()` 算，不用 JVM 时间（§5.14）。

**④ 足迹清理 SQL 有两个 MySQL 8 坑。** `IN (SELECT ... LIMIT)` 报 1235，
同表 DELETE 的直接子查询报 1093 —— 必须用**双层派生表**
（见 `UserFootprintMapper.trimToLatest`）。另外只在 `count > 110` 时才清理，
否则每次浏览都要扫一遍该用户的所有足迹。

**⑤ 订单列表回填「已评价」不能 N+1，也不能循环依赖。**
`OrderQueryService` 只注入 `ReviewMapper`（不要再注入 `ReviewService`，会形成 Service 环）；
`pageForCustomer` 先把本页所有已完成订单的 itemIds 收集起来、一次 `IN` 查询，
再回填 `reviewed`。`previewLimit` 截断必须在回填之后。

### 5.24 ★ 多商户改造的五个坑（2026-10-19 踩到 / 补齐）

**① JWT 里的 role 不能当权限。** 商家审核通过/禁用后，旧 token 里的 claim 不会变。
`JwtAuthenticationFilter` 只取 userId，角色与店铺状态交给 `AuthIdentityResolver`
按数据库查（60 秒 Redis 缓存 + 变更时 evict）；店铺非 ACTIVE 时有效角色降为 CUSTOMER。
`merchantId` 也永远从身份推导，不能信任请求体。

**② 拆单必须一个事务 + 事务回调回补 Redis。** 一次结算生成 N 个订单；业务 catch
只能覆盖方法内异常，**提交阶段失败不会进 catch**。Redis 预扣和提交令牌归还都要挂
`TransactionSynchronization.afterCompletion(ROLLED_BACK)`，并用 `AtomicBoolean`
防止业务 catch 与事务回调重复回补（`release` 是 INCRBY，重复会多补）。

**③ 平台券重复选择要在扣库存前拦住。** 同一张平台券被分配给多个子订单时，
靠第二次 `markUsed` 返回 0 虽然能回滚，但报错含混、依赖执行顺序。正确做法是
**先校验所有券再预扣库存**：userCouponId 全局去重、每组最多一张、店铺券匹配本店、
门槛按该组商品总额算。

**④ 商品详情缓存不含店铺状态。** 店铺被禁用后，`its-my-go:product:{id}` 可能还在；
`detailForCustomer` / `stockForCustomer` 命中缓存后必须**再查一次店铺 ACTIVE**，
否则禁用店铺的商品还能继续卖。

**⑤ 下单响应改了结构但测试大量依赖旧路径。** `CheckoutView` 顶层保留
`order/statusLabel/items/itemCount` 镜像第一个子订单，同时新增 `orders` 数组 ——
旧测试的 `$.data.order` / `$.data.items` 不用改，新前端用 `$.data.orders`。
另外测试方法本身在 `@Transactional` 里时，服务层扣减会加入测试事务，
**看不到生产环境的整单回滚**；这类断言只能测 Redis 回补。

### 5.25 ★ 在线聊天的五个坑（2026-10-19 踩到 / 补齐）

**① EventSource 带不了 Authorization。** 不能把 JWT 塞进 URL（会进访问日志）。
做法：JWT 换 **60 秒一次性票据**（Redis，带 TTL），`GET /api/chat/stream?ticket=`
用 `getAndDelete` 消费；SecurityConfig 只精确放行这一条 GET。票据被消费后
EventSource 自动重连会 401，前端必须 `close()` 后重新取票（指数退避）。

**② SseEmitter 不是线程安全的，且断线不会立刻被发现。** 每条连接单独加锁发送；
发送失败即摘除。客户端 kill 后服务端往往要等下一次心跳（25 秒）才能发现，
所以**在线状态最多滞后 25 秒**，验证时别在 kill 后立刻断言离线。

**③ 未读不能用「直接置 0」。** 已读和并发新消息竞争时会丢未读。正确顺序：
指针 `GREATEST` 只前进 → 用 `COUNT(messages.id > 指针 AND sender_type <> 我)` 重算。
发消息时未读用原子 `+1`；`last_message_*` 只允许更大消息 id 覆盖。
SSE 事件与已读接口返回的是**全局未读总数**，不是单会话未读数 —— 否则顶栏角标会算错。

**④ 推送只能挂在事务提交后。** 用 `TransactionSynchronization.afterCommit`，
回滚不推送；推送失败只记日志、不回滚消息。客户端重连后用 `afterId` 补齐，
不能假设 SSE 一定送达。

**⑤ 注册表是单实例内存态。** 在线状态和连接表都在本进程；多实例部署需要
Redis Pub/Sub 或粘性会话。本期明确单机，不要顺手加 MQ。
另外 Windows Git Bash 下 curl 直接传中文会变 GBK（§5.17），
接口联调优先用 ASCII 或由前端发送。

### 5.26 ★ 客服智能体接入的六个坑（2026-10-20 踩到 / 补齐）

**① Boot 4 的依赖管理会拆散 grpc 版本。** 只给 `grpc-netty-shaded` 写 1.68.2，
Boot 仍会把 `grpc-core/api/util` 管到 1.83.1，运行时报
`INTERNAL Panic! This is a bug!`，日志里是
`NoSuchMethodError: KeepAliveManager$ClientKeepAlivePinger.<init>`。
解决：子 POM 里 `<dependencyManagement>` 导入 `grpc-bom:${grpc.version}` 锁死整套版本。
protobuf 也保持 3.25.5 与 protoc 一致。

**② SseEmitter 完成时会走 ASYNC dispatch。** 原始请求已鉴权，但异步分派没有 JWT，
`/api/agent/converse` 会报 403，且因为响应已提交变成
`Unable to handle the Spring Security Exception because the response is already committed`。
SecurityConfig 必须放行 `DispatcherType.ASYNC/ERROR`。

**③ 取消 gRPC Context 停不掉 Python worker。** Python 的 Converse 阻塞在队列上，
不检查 context；用户停止/断线/超时必须用 `run_id` 调 `Stop`（best-effort）。
`CancellableContext` 只用于尽快断开 HTTP/2 流。

**④ rag_helper/admin-key.txt 不是只有密钥。** 第一行是 64 位密钥，后面是使用说明；
把整个文件 `tr -d '\n'` 塞进 `.env` 会导致 gRPC metadata
`Illegal header value`。只取第一行，密钥长度必须是 64。

**⑤ 多用户隔离必须双侧做。** agent 的 `chat_message` 每条带 `user_id`，
`chat_session`（session_id 唯一）记录 owner；ListSessions/GetHistory 按 `x-user-id`
过滤，Converse/Stop/GetHistory 先校验归属。Java 侧 `agent_sessions` 再挡一层，
`/api/agent/sessions` 用两边结果取交集。只在 Java 挡、或只在 agent 挡都不够：
前者挡不住密钥泄露后的直接 gRPC 调用，后者挡不住旧数据的会话 id 猜测。
密钥仍然只能进 `.env`。

**⑥ final 之后还可能来 usage。** 收到 final 不能立刻 break，要继续读到 EOF，
再发 `done{reason}`；否则前端拿不到用量，且 Stop 逻辑可能误判本轮未结束。

### 5.27 ★ M7 订单查询工具回调的五个坑（2026-10-21 踩到 / 补齐）

**① ContextVar 不会自动跨 `threading.Thread`。** gRPC 层在 `Converse` 里读 metadata，
但真正跑 `run_main_agent` 的是新起的 worker 线程；在 gRPC 线程里 `set_tool_context`
对 worker 不可见。正确做法：把票据作为 `run_main_agent(tool_ticket=...)` 参数传进去，
**在 worker 线程内部**设置 ContextVar。这是最容易「本机测试通过、线上查订单无权限」的地方。

**② 工具票据必须按 Converse 签发，不能复用 `x-user-id`。** 只传 userId 等于把身份
交给 agent 进程；票据是 Java 签发、10 分钟过期、只经 gRPC metadata 下发的短期凭证，
Java 回调接口只认它。TTL 必须 ≥ Converse deadline（240s），否则长回合末尾的工具调用会 401。

**③ `/internal/agent/**` 是 permitAll，票据是唯一凭证。** 路径只在内网用，
不要把它暴露到公网；如果以后要加静态服务密钥，也别忘了保留票据这层用户身份。

**④ 工具不能抛异常。** Python 工具抛错会打断整轮对话；`query_orders` 对无票据、
HTTP 失败、401、业务错误都返回可读字符串，让主 agent 能正常转述。

**⑤ `AgentOrderView` 不要顺手加 PII。** agent 只需要订单号 / 状态 / 店铺 / 金额 / 物流，
收货人、电话、地址一律不进响应；新增字段前先问「模型真的需要吗」。

### 5.28 ★ 智能下单 / 退款动作层的六个坑（2026-10-21 踩到 / 补齐）

**① 令牌 key 必须和 actionNo 一致。** `newAction()` 内部会生成 actionNo；如果在外面
再生成一个并覆盖，提交令牌存的是旧 key，确认时取不到，报「草稿已过期」。
正确做法：先 `newAction`，再用 `action.getActionNo()` 拼 Redis key。

**② 确认方法不要整体包 `@Transactional`。** 业务执行失败时要落 `FAILED` 状态；
如果 CAS、执行、失败回写都在一个大事务里，业务异常会把 FAILED 一起回滚，
用户看到的是永远卡在 EXECUTING。让 CAS 和业务 Service 各自独立提交。

**③ 准备时的库存检查只是 UX 提示。** 真正的库存真相在 `OrderService.create`
（Redis 预扣 + DB 条件更新）；准备到确认之间库存可能变，确认失败要给出明确原因。

**④ 过期用 JVM 时钟，保持同一时钟源。** `expires_at` 由应用写入、由应用比较；
不要一半 JVM、一半数据库 `NOW()`，否则又会出现 §5.14 那种时区问题。

**⑤ 卡片的 source of truth 是 Java。** 前端在 `done` / 历史加载时拉
`GET /api/agent/actions?sessionId=`，不依赖模型在回复里写 actionNo 或卡片内容；
模型说「已下单」也骗不了用户。

**⑥ 当前刻意不支持优惠券。** 智能下单走 `coupons = []`，避免准备页和
`OrderService.create` 的优惠计算出现两套口径。要加时先抽一个共享的试算方法。

**⑦ 动作结果是执行时的快照。** 用户支付 / 商家发货 / 退款后，`result_json`
不会自己变；`list` 时必须按订单当前状态覆盖 `result.orders[].status / statusLabel`
（退款动作覆盖 `result.status`），前端再按状态改标题、只在 `PENDING_PAYMENT`
时显示「去支付」。否则卡片会永远停在「待支付」，看起来像订单还没处理。

### 5.29 ★ 长执行流会把整个聊天面板顶出窗口（2026-10-21 修）

**症状**：展开执行流后偶发横向撑破，整个聊天面板比 `ChatCenter` 宽，甚至把页面
撑出横向滚动条。不是执行流 `max-height` 的问题，也不是文字换行没写。

**根因**：`ChatCenter` 的网格是 `grid-template-columns: 300px 1fr`。`1fr` 的
最小尺寸默认是 `auto`（= min-content），执行流里一旦出现长 URL / 长 JSON /
无空格串，轨道会按最小内容宽度撑宽；面板、消息区、气泡再按百分比跟着放大，
形成越撑越宽的循环。

**修法**：
- `grid-template-columns: 300px minmax(0, 1fr)`（窄屏 `minmax(0, 1fr)`）
- `.agent-panel` / `.messages` / `.msg-row` / `.trace-box` / `.trace-list` /
  `.trace-line` 全部补 `min-width: 0`
- `.trace-list` 加 `overflow-x: hidden`，`.trace-detail` 加 `max-width: 100%`
- 验证：注入 400 个汉字 + 600 个无空格字母，桌面端气泡 712px、面板 854px、
  消息区 839px 均保持不变；执行流内部 200px 滚动，窗口无横向溢出。

**教训**：只要用了 `1fr` / `auto` 网格或 flex 且右列内容来自模型，就必须写
`minmax(0, 1fr)` 或 `min-width: 0`；否则再多的 `overflow-wrap` 也挡不住
「最小内容宽度」把容器撑开。

### 5.30 ★ 导购商品卡的两个坑（2026-10-21 踩到 / 补齐）

**① 多次搜索会把中间候选全塞进 final。** 导购为了找对商品会换关键词、分类浏览、
语义检索，工具每次调用都把商品卡放进收集桶；如果收尾不按最终回复裁剪，
用户会看到一堆无关商品卡。`_reconcile_reply_products` 按 `/product/{id}` 或
精确商品名保留，零引用时才回退前 3 张。

**② 语义检索只按 `score > 0` 会把整目录塞给模型。** 余弦分数对不相关商品也可能
是正数；用相对阈值（最高分 × 0.8，且不低于 0.15）只保留接近的候选。

### 5.31 ★ 虚拟物流的五个坑（2026-10-21 踩到 / 补齐）

**① ETA 必须是“等于”，不是“约等于”。** 本项目约定：到点后状态必为 `DELIVERED`，
`delivered_at = eta`。不要再生成一个独立的“实际送达”随机值，否则前端两个时间对不上。

**② 阶段用分钟取整会把短演示吃掉。** 2 分钟送达时 `totalMinutes / 4 = 0`，
`max(1, ...)` 让「运输中」和「派送中」挤在同一分钟。改用**秒**计算，
2 分钟也能看到完整的四个阶段。

**③ MySQL DATETIME 是秒精度。** 测试里构造的 `eta` 带纳秒，写库后会被舍入，
`delivered_at` 和内存里的 `eta` 可能差 1 秒。测试时间戳用 `.withNano(0)`。

**④ 腾讯地图 Key 是 Web 端（JavaScript API GL）Key。** 放仓库根目录 `.env`
的 `VITE_TMAP_KEY`（前后端共用；Vite 通过 `envDir` 读取根目录，只暴露 `VITE_` 前缀）；
在腾讯位置服务控制台把域名限制到 localhost / 部署域名。
`TMap.service.Geocoder` 需要 Key 开通 WebServiceAPI 权限；没开通时地图仍能显示，
收货地址退回城市中心兜底。没有 Key 时页面显示配置提示，时间线不受影响。

**⑤ 老订单没有运单。** V22 之前发货的订单没有 `shipments` 行；
`logisticsForCustomer` 和 agent 查询会按 `shipped_at` 懒生成，ETA 可能已过，
直接显示「已送达」。**不要给未发货订单生成运单**（`shippedAt == null` 时跳过）。

### 5.32 ★ 发货地址与腾讯地理编码的四个坑（2026-10-21 踩到 / 补齐）

**① `TMap.service` 要 `libraries=service`。** 只引 `gljs?v=1.exp&key=...` 时
`window.TMap` 有 `Map` / `MultiMarker`，但**没有 `service`**，`new TMap.service.Geocoder()`
直接报「不可用」。加载 URL 必须带 `&libraries=service`；物流地图和发货地址弹窗
统一走 `frontend/src/utils/tencentMap.ts` 的 `loadTMap()`，不要再各写一份加载器。

**② 腾讯 Key 的 WebService 地理编码有独立日额度。** 额度用完时 `getLocation`
reject 的是普通对象 `{status:121, message:"此key每日调用量已达到上限"}`，不是 `Error`；
前端 catch 要读 `e.message`，否则只会显示笼统的「坐标解析失败」。
额度耗尽不影响保存地址，只是物流回退虚拟仓。

**③ MyBatis-Plus `updateById` 不会把字段更新成 null。** 清空发货坐标必须用
`LambdaUpdateWrapper.set(Merchant::getShipLng, null)`；用实体 set null 再 `updateById`
会保留旧坐标，导致地址改了、地图起点还在老地方。

**④ 地址文字与坐标是两回事。** 商家只填了省市区 + 详细地址、没解析坐标时，
`ship_lng/ship_lat` 为空，发货仍然从虚拟转运中心出发 —— 不要用 `ship_address` 非空
来判断“已定位”。前端分别展示「已定位」和「未定位，物流使用虚拟转运中心兜底」。

**⑤ 公开店铺接口要脱敏。** `GET /api/shops/{id}` 复用了 `MerchantView`；
给 `MerchantView` 加发货仓字段后，`publicShop` 必须走 `toView(merchant, false)`
把 `ship_*` 置空 / null，否则任何人都能看到商家的仓库地址和坐标。
`MerchantApplyControllerTest` 已加断言防止回归。

### 5.33 ★ 催发货动作的七个坑（2026-10-22 踩到 / 补齐）

**① 确认时必须重新校验订单状态。** 用户看到卡片时订单是 `PAID`（待发货），点确认前商家
可能已发货（待收货）；只在 prepare 校验会让待收货订单收到催单。agent 回调的发送工具
`executeUrgeShipment` 重新查订单，非 `PAID` 直接失败且不发消息。

**② 防重复要同时做并发锁 + 成功冷却（2026-12-06 免确认后）。** prepare 先按
「用户 + 动作类型 + 订单」加 Redis 锁（30 秒），避免并发请求各插一条动作；动作内发送
再有一层按 actionNo 的锁。成功发送后 10 分钟内拒绝再次催同一单，避免刷商家通知。
旧确认链路的「未过期草稿复用 + startExecution CAS」只作为历史兼容保留。

**③ 催发货走商家站内通知，不要复用顾客—商家聊天链路（2026-11-08 修正）。**
旧实现调 `ChatService.sendAgentText` 写 `messages(senderType=AGENT)`，买家能在顾客—商家
会话里看到内部催办；现在改为 `NotificationService.notifyMerchant(type=URGE_SHIPMENT,
title=买家催发货, link=/merchant/orders?orderId=...)`，商家端铃铛接收、点击直达订单；
平台自营店（merchantId=1）通知全部管理员。催退款当时仍走聊天链路；
**2026-12-06 起催退款也已改为平台通知 `URGE_REFUND`**（D56），不再写聊天消息，
下面 ④ 只适用于其它 AGENT 消息。

**④ AGENT 消息的未读方向不能按「CUSTOMER / 其他」分。**（催退款仍适用）
AGENT 是买小购替顾客发给商家的通知，应该加 `merchant_unread`、不加 `customer_unread`；
`ChatWindow.mine` 也要排除 AGENT，否则顾客侧会把客服通知显示成「我发的」。
测试断言 `merchant_unread = 1`。

**⑤ 完成回复不要伪装成用户消息。** Java 用 gRPC metadata
`x-agent-internal-event: urge-shipment-confirmed` 触发 agent；agent 不存用户消息、不跑主模型，
只跑 rag_helper 的 `shipment_graph.py`（`send_merchant_message → compose_reply → save_reply`）。
浏览器消息无法伪造该 metadata。

**⑥ 内部事件必须带 tool ticket。** `confirm` 用 `AgentToolTicketStore.issue` 签发票据，
经 gRPC metadata 下发给 agent；图回调 Java 发送工具时带回 `X-Agent-Ticket`。
没有票据会被 `/internal/agent/**` 拒绝；票据同时绑定 userId/session。

**⑦ `confirm` 不要加 `@Transactional`。** confirm 线程要等 agent 回调 HTTP 更新同一个动作行；
如果 confirm 包事务并锁住该行，回调线程会等锁，形成互相等待。当前 confirm 不包事务，
CAS 与执行更新各自提交。

### 5.34 ★ RabbitMQ 超时关单的七个坑（2026-10-23 踩到 / 补齐）

**① 延迟要用队列级 TTL，不要用逐消息 TTL。** 本项目所有订单共用同一个超时分钟数，
延迟队列统一 `x-message-ttl`，先进先过期，不会出现「短 TTL 消息排在长 TTL 消息后面」
的队头阻塞。将来若不同订单要不同超时，才考虑 delayed-message-exchange 插件。

**② 队列参数不可变。** 修改 `ORDER_TIMEOUT_MINUTES` 后，已存在的延迟队列
`x-message-ttl` 不会更新，声明会报 `PRECONDITION_FAILED`；启动日志能看到，
监听器无法就绪。处理方式是删掉延迟队列再重启：

```bash
docker exec its-my-go-rabbitmq rabbitmqctl delete_queue its-my-go-order-timeout-delay-queue
```

**③ 不要依赖 guest 从 Docker 端口连进来。** RabbitMQ 的 guest 默认只允许本机，
经 Docker 端口映射的来源地址不是 loopback，会被拒。compose 必须用
`RABBITMQ_DEFAULT_USER/PASS` 建独立账号；账号从 `.env` 读，不写进仓库。
数据卷首次初始化后才建用户，改账号要 `down -v` 重置。

**④ 发送失败不能影响下单，也不能只靠 MQ。** 消息在事务 `afterCommit` 后发；
`RabbitMqOrderTimeoutSender` 捕获所有异常只 warn；没有 outbox，进程崩溃或
RabbitMQ 挂掉会丢消息，所以保留 `OrderTimeoutScanJob` 做最终兜底。
消费端按 `status + DB NOW()` 幂等，重复消息只会 ack。
MQ 到期时刻可能正好等于阈值，`cancelIfExpired` 用 `<=` 避免差几毫秒漏关。

**⑤ 消费失败不要无限 requeue。** 数据库等临时异常抛
`AmqpRejectAndDontRequeueException`，消息直接 reject，不进入热循环重投；
扫描会在下一轮兜底。若将来要求消息不丢，再加失败 DLQ + 有限重试。

**⑥ 应用启动不能依赖 RabbitMQ 就绪。** 拓扑声明和监听器由 Spring AMQP
后台重连；RabbitMQ 没起来时应用照常启动，发送走 catch + 扫描兜底。
`connection-timeout=3s` 限制 `afterCommit` 的最长阻塞。

**⑦ 测试与 CI 不能依赖 RabbitMQ。** `application-test.yml` 关掉
`itsmygo.order-timeout.mq-enabled` 与 `scan-enabled`，并设
`spring.rabbitmq.listener.simple.auto-startup=false`；MQ 装配用
`@ConditionalOnProperty`，测试上下文不会创建拓扑或监听器。CI 仍只起 MySQL + Redis。

### 5.35 ★ 催退款的五个坑（2026-10-23 踩到 / 补齐）

**① 只认 REFUNDING，不能把「可退款」当「退款中」。** `PAID/SHIPPED/COMPLETED`
只是能申请退款，还没提交；催退款必须等订单进入 `REFUNDING`。已 `REFUNDED` 直接提示
「商家已处理退款，无需再催」，不写商家消息。

**② 商家可能在确认前抢先处理。** prepare 只是快照；确认后 agent 调发送工具时，
Java 的 `sendUrgeRefundMessage` 会重新查订单，只有仍是 `REFUNDING` 才发消息。
已退款 / 已驳回 → 动作 FAILED，agent 回复失败 + 致歉。

**③ 复用催发货的执行骨架，但别共用冷却/锁。** 两类催办共用 `UrgeKind` 的
confirm/execute 逻辑，事件名、Redis 锁前缀、错误文案各自独立：
`urge-refund-confirmed`、`its-my-go:agent:urge-refund-send:`。催发货的
`urge-shipment-confirmed` 和旧错误文案保持不变，用原测试锁定。

**④ summary 里要带退款原因和申请时间。** 用户确认卡片需要看到「催的是什么退款」；
`refundAppliedAt` 为空时回退 `updatedAt`，避免老数据卡片空白。

**⑤ 冷却与幂等是四层，不是一层。** 未过期草稿复用、成功后 10 分钟冷却、
Redis 执行锁、`finishExecution` CAS；双击确认不会重复发商家消息。

### 5.36 ★ 用户管理与操作审计的六个坑（2026-10-24 踩到 / 补齐）

**① 「最后管理员」必须用 `FOR UPDATE` 锁。** 只查 `count` 再更新，两个并发禁用
请求可能同时通过检查。`UserMapper.selectActiveAdminIdsForUpdate()` 锁住活跃管理员
再判断数量，和禁用更新在同一事务里。

**② 禁用用户要立即 + 提交后双 evict 授权快照。** `AuthIdentityResolver` 快照缓存
60 秒；只 evict 一次时，可能出现「evict 后、事务提交前」的请求把旧快照写回。
现在先立即 evict，注册 `afterCommit` 再 evict 一次。

**③ 审计写在 Controller 层，不写 Service 层。** Service 层没有 HTTP 上下文
（IP / UA / URI / traceId），而且处于业务事务内，业务回滚会把 FAILED 审计一起回滚。
切面在 Controller 外层，业务提交/回滚后再独立落审计。

**④ 审计是旁路，不能影响业务。** `AdminAuditAspect` 的审计写入整体 try/catch，
失败只打运行日志；不为了审计把业务请求打挂。`@Valid` 校验失败、401/403 在进入
Controller 前，属于不可审计边界，文档已注明。

**⑤ 未标注的写接口要有 URI 兜底。** 新管理端接口如果忘了 `@AdminAudit`，
切面仍会记录 `HTTP方法 + URI`，但动作语义会退化为路径；核心动作必须显式注解，
前端动作筛选支持自由输入兜底 action。

**⑥ detail 不存请求体。** 管理端请求可能含密码、文件内容；审计只存
method/URI/query、IP、UA、traceId，错误信息截断，避免把 PII 写进只增表。

### 5.37 ★ 商户商品运营的四个坑（2026-10-24 踩到 / 补齐）

**① 商户统计不能按行 N+1。** 商户列表一页 10 行，逐店查 GMV / 商品数会打 20 次库。
`AdminOperationsMapper` 按本页 merchantId 批量聚合，再在 Java 侧回填。

**② 低库存以 SKU 为真相。** `products.stock` 是汇总冗余，不能拿它判断低库存；
必须 `EXISTS (SELECT 1 FROM product_skus ps WHERE ps.product_id = products.id
AND ps.status = 1 AND ps.stock <= 10)`。V26 加了 `product_skus(status, stock)` 索引。

**③ 批量上下架只改商品状态。** SKU 的 status 是独立字段，批量操作不要顺手改，
否则会把商家停售的规格重新放出来；更新后清商品详情缓存，列表下次请求自然回源。

**④ 看板跳转要带筛选。** 低库存卡片只跳 `/admin/products` 会让用户重新手选；
带 `?lowStock=1` 并在商品页 `onMounted` 读 query，才是一键落到问题商品。

---

### 5.38 ★ Docker 化时的五个坑（2026-10-25 踩到 / 补齐）

**① `.env` 同时服务本地调试与 Compose，`127.0.0.1` 会泄漏进容器。**
`.env.example` 里的 `AGENT_GRPC_TARGET=127.0.0.1:8003` 对本地 `mvnw spring-boot:run`
是对的，但 Compose 容器里指向自己。解法：Compose 用独立的 `RAG_AGENT_GRPC_TARGET` /
`RAG_AGENT_IMPORT_URL`，默认值就是服务别名；本地变量照旧。

**② MinIO 有两套地址。** 后端容器解析 `minio:9000`，浏览器只认宿主机 / 内网 IP。
`StorageServiceImpl` 必须用 `public-endpoint` 拼 URL；只改 `endpoint` 会让图片全裂。

**③ Vite 的 `VITE_*` 是构建期常量。** Docker build 的 context 是 `frontend/`，
拿不到仓库根 `.env`；必须用 `ARG VITE_TMAP_KEY` + Compose build args，
运行期再改环境变量不会生效。

**④ 联合部署的网络必须先存在。** rag_helper 的覆盖文件把 `its-my-go-net` 声明为
`external: true`，所以要先起 ItsMyGo；`rag_helper/deploy.sh joint` 已保证顺序，手工执行时别颠倒。

**⑤ 本机共用中间件会撞端口。** 默认 3306 / 6379 / 9000 已被共用容器占用；
Compose 全栈要先把 `MYSQL_PORT` / `REDIS_PORT` / `MINIO_PORT` 等改成空闲端口，
或先停共用容器（不推荐，会影响别的项目）。

**⑥ seed 导入必须显式 `utf8mb4`。** `mysql` 客户端在容器里默认不是 utf8mb4，
直接 `< seed-data.sql` 会把中文按 latin1 写进去（表现为接口返回 `æ•°å­—`）。
`docker-compose.yml` 的 seed 服务已带 `--default-character-set=utf8mb4`；
手工导入时也要加。校验：`SELECT HEX(name) ...` 应是 `E5...` 而不是 `C3A5...`。

---

### 5.39 ★ 图片 URL 不能把主机名存进数据库（2026-11-05 踩到）

**现象**：VM 的 DHCP 换了 IP（`10.76.196.106` → `10.184.171.106`），订单页商品图、
用户头像、部分 SKU 图全部裂开；商品列表和新上传的图正常。

**原因**：`StorageServiceImpl.upload()` 返回 `{public-endpoint}/{bucket}/{object}`，
`order_items.product_image`、`users.avatar`、`product_skus.image` 等字段把**完整 URL**
存进了库。`MINIO_PUBLIC_ENDPOINT` 配的是宿主 IP，IP 一变，历史数据全指向不存在的主机。
商品主图因重新 seed 过才幸免。

**规矩**：`MINIO_PUBLIC_ENDPOINT` 保持默认 `/`。生产由前端 Nginx、开发由 Vite 把
`/its-my-go-product-images/` 反代到 MinIO —— 数据库只存相对路径，换 IP / 换域名都
不影响历史数据。不要再把它配置成绝对地址。

**另外**：商品详情有 Redis 缓存（`its-my-go:product:*`），迁移数据后必须清缓存，
否则接口会继续返回旧 URL 直到 TTL 到期。

### 5.40 ★ 用编辑工具改 `deploy.ps1` 会丢 UTF-8 BOM，PowerShell 5.1 直接解析失败（2026-11-05 踩到）

**现象**：给 `deploy.ps1` 改了两行后，`powershell -File deploy.ps1 help` 报
`Missing property name after reference operator`，中文全部乱码。

**原因**：`deploy.ps1` 原本是 **UTF-8 with BOM**；某些编辑/写入工具会写成无 BOM 的 UTF-8，
Windows PowerShell 5.1 对无 BOM 文件按系统 ANSI 解码，中文注释/字符串里的字节被误读，
连引号/括号都跟着错位。`pwsh`（7+）默认 UTF-8 所以看不出问题。

**规矩**：改 `.ps1` 后确认前 3 字节是 `EF BB BF`；丢了就用 Node 补回来：
`fs.writeFileSync(p, '\uFEFF' + s.replace(/^\uFEFF/, ''), 'utf8')`。
同理，别用 PowerShell 5.1 的 `Get-Content`/`Set-Content -Encoding UTF8` 直接读写
含中文的 UTF-8 文件（会读成 ANSI 再写回，整片乱码）—— 2026-11-05 改 App.vue 时踩过一次，
用 Node 读写才安全。**同样适用于临时 `.ps1` 脚本**：用 write 工具生成的无 BOM 脚本交给
`powershell -File` 跑，中文会乱码甚至报语法错误；测试脚本要么写成纯 ASCII，要么自己补 BOM。

### 5.41 ★ RabbitMQ 镜像被打了镜像站前缀，compose 以为本地没有（2026-11-06 踩到）

**现象**：`docker compose up -d rabbitmq` 去 Docker Hub 拉 `rabbitmq:4-management`，
遇到 `EOF` 失败，一度误判为“本机没有 RabbitMQ、无法真实联调”。

**实际原因**：本地早就有镜像，但 tag 是 `hub.rat.dev/library/rabbitmq:4-management`
（当初通过镜像站拉的），compose 里写的是 `rabbitmq:4-management`，tag 不匹配 → 触发拉取。

**修复**：`docker tag hub.rat.dev/library/rabbitmq:4-management rabbitmq:4-management`，
再 `docker start mysql redis minio its-my-go-rabbitmq` 即可（容器与命名卷本来就还在）。
以后遇到“本地明明有镜像但 compose 还要拉”，先用 `docker images | grep <name>` 看 tag 前缀。

**同类还会命中 minio / 后端前端镜像（2026-11-07 又踩到）**：
- compose 要 `minio/minio:latest`，本地只有 `docker.m.daocloud.io/minio/minio:latest` →  `docker tag docker.m.daocloud.io/minio/minio:latest minio/minio:latest`；
- compose 的后端 / 前端镜像名是 `its-my-go-backend:latest` / `its-my-go-frontend:latest`，
  本地构建产物是 `:local` → `docker tag its-my-go-backend:local its-my-go-backend:latest`
  （`docker tag` **没有 `-f`**，同名会直接覆盖，别加参数）；
- 若旧容器占名（`its-my-go-rabbitmq ... already in use`），先 `docker rm -f` 旧容器
  （命名卷保留），再 `docker compose up -d --no-build`；
- 最后用 `docker compose config --images` 看 compose 到底期望哪些 tag。

### 5.42 ★ 本地开发别跑全量 `docker compose up`：会多出第二套中间件（2026-11-07 踩到）

**现象**：用户担心“一直用的同一套容器被换成新的一套、开发数据全丢了”。

**实际原因**：本地开发规范是**只用共享中间件**（容器名 `mysql` / `redis` / `minio`，
数据卷 `docker_mysql_data` 等 7 月建的老卷）；`docker compose up` 会把项目自带的
`its-my-go-mysql` / `its-my-go-redis` / `its-my-go-minio` 也拉起来，那是**另一套独立容器 +
独立数据卷**（`its-my-go-mysql-data` 等），端口还和共享那套冲突。
两套并存 → 看起来像“多了一套、数据没了”，实际旧数据一直在共享卷里。

**规矩**：
1. 本地基础设施已统一到仓库内 **`dev-infra/`**（一个 compose 项目，Docker Desktop 只显示
   `dev-infra` 分组）：`cd dev-infra && docker compose --env-file .env up -d`；
   容器名 / 端口 / 数据卷都与以前一致，两个项目的 `.env` 不用改；
   `.env` 与 `backup/` 已在 `.gitignore` 里排除；
2. 全量 `./deploy.sh` 只在不用本机开发库的演示 / 生产场景用，切换前先停 dev-infra；
3. 判断数据在哪：`docker inspect mysql` 看挂载卷；共享 MySQL 里 `its_mygo`
   （2026-11-07 迁移后实测 7 用户 / 44 商品 / 35 订单，数据完整）；
4. dev-infra 的卷全部声明为 `external`，`docker compose down` **不会删数据**
   （也永远不要对 dev-infra 用 `down -v`）；
5. 迁移前的 MySQL 备份在 `D:\PycharmProjects\dev-infra\backup\`，确认无误后可删；
6. 迁移时踩到 RabbitMQ 节点名/用户问题：容器重建后 Erlang 节点名会变，
   已在 compose 里固定 `hostname: its-my-go-rabbitmq`，并补建 `itsmygo` 用户；
   以后重建 RabbitMQ 若后端报 `ACCESS_REFUSED`，先 `rabbitmqctl list_users` 核对。

### 5.43 ★ 客户端断开 SSE 连接时，别让 `AsyncRequestNotUsableException` 冒到全局异常处理器（2026-11-07 踩到）

**现象**：日志里出现 `ERROR ... GlobalExceptionHandler - 未预期异常` +
`AsyncRequestNotUsableException: Servlet container error notification for disconnected client`，
栈里是 `ChatStreamRegistry.broadcast → Connection.send → SseEmitter.send`（聊天 SSE 推送），
看起来像服务端故障，实际只是**浏览器关页 / 切网 / 代理断开**。

**原因**：客户端断开后 Tomcat 会做一次异步 error dispatch，Spring 在
`WebAsyncManager` 的错误回调里抛出 `AsyncRequestNotUsableException`（它虽然是
`IOException` 子类，但异常发生在 **error dispatch 线程**，不在 `send()` 的 try 块里），
于是绕过了发送侧的 catch，被 `@ExceptionHandler(Exception.class)` 记成 ERROR 堆栈。

**修复**：
1. `ChatStreamRegistry.Connection.send/ping` 的 catch 放宽到 `Exception`，发送失败一律按
   断连清理（标记死亡、移出注册表、complete，DEBUG 日志）；
2. `GlobalExceptionHandler` 增加 `@ExceptionHandler(AsyncRequestNotUsableException.class)`，
   只记 DEBUG、不写响应体、不包 500；
3. 回归用例 `ChatStreamRegistryTest`（断连 emitter 不抛、活连接不受影响）+
   `GlobalExceptionHandlerTest`（处理器真的注册了）；mutation 2/2 抓住。

**规矩**：所有 `SseEmitter` 发送路径都要兜底「客户端已断」；异步请求的断连异常
**不算服务端错误**，不要进 ERROR 日志/告警。

### 5.44 ★ 开发服务运行时别再跑 `mvn test`：类被重编译，JVM 会缓存 `NoClassDefFoundError`（2026-11-30 踩到）

**现象**：`spring-boot:run` 的进程还在跑，同时执行 `./mvnw test`（它会重新编译
`target/classes`）；之后访问新写的接口一直 500，日志是
`NoClassDefFoundError: com/tsuk1/itsmygo/dto/CheckinChestView`，但类文件明明在
`target/classes` 里（`ls` 能看到）。

**原因**：运行中的 JVM 与新编译过程共用 `target/classes`。如果某个请求恰好在类文件被
重写时触发加载（首次访问新接口时类还没被加载过），类加载失败；**JVM 会把这次失败缓存**，
之后即使文件已完整，同一个类加载器也只会抛 `NoClassDefFoundError`。

**解决**：停止并重启 `spring-boot:run` 即可；类文件本身没有问题。
**规矩**：本地验证页面前，先跑完测试再启动 / 重启后端，不要一边跑服务一边 `mvn test`
（要并行就接受「新接口首次访问可能 500」并重启一次）。

### 5.45 ★ 换 Maven 镜像时别改 mirror id，否则本地缓存全废（2026-11-30 踩到）

**现象**：拉 EasyExcel 依赖时 `maven.aliyun.com` 连接超时；临时 settings 里换成
Maven Central 或华为镜像（mirror id 也跟着改）后，连**本地已存在**的插件 jar 都报
`Could not transfer ... .tmp -> .jar`，构建直接失败。

**原因**：本地仓库 `_remote.repositories` 记录了每个 artifact 来自哪个 repository id。
mirror id 一改（如 `central-direct` / `huaweicloud`），Maven 认为缓存里的 artifact
不属于当前仓库，于是重新下载；网络又不通，就卡死。

**解决**：临时 settings **保留 `id=aliyunmaven`**，只把 `<url>` 换成可用镜像
（如 `https://repo.huaweicloud.com/repository/maven/`），缓存立即复用：
`./mvnw -s /tmp/aliyun-id-huawei-url.xml test`。
**规矩**：换镜像只换 URL，别换 mirror id；临时 settings 放 `/tmp`，不要提交。

### 5.46 ★ el-select 清空给的是 `undefined`，不是 `null`（2026-11-30 踩到）

结算页「选了优惠券再点 × 清空」后提交，后端报「优惠券不能为空」——用户以为
「不用券也不行」。Element Plus 的 clearable select 默认 `value-on-clear` 是
`undefined`；前端 `filter(couponId !== null)` 放过了 undefined，JSON 序列化又把
undefined 字段丢掉，后端 `@NotNull` 就报错。

修法：判断用 `!= null`（同时挡 null / undefined），并给 el-select 加
`:value-on-clear="null"`；抽了纯函数 `buildCouponSelections` 并有回归用例。
以后凡是用 clearable select 的值做请求参数，都按这个来。

### 5.47 ★ Windows 上 `deploy.ps1 joint` 在导入演示数据时退出 1；切演示前先清掉停止状态的 RabbitMQ 容器（2026-12-01 踩到）

- `deploy.ps1` 的 `Import-SeedIfEmpty` 用 `docker compose exec -T mysql sh -c "mysql ..."`
  取商品数；mysql 会把 `[Warning] Using a password on the command line interface can be
  insecure.` 写到 **stderr**。PowerShell 5.1 在 `$ErrorActionPreference = "Stop"` 下把原生
  命令的 stderr 当成 `NativeCommandError`，脚本直接以 1 退出 —— 此时容器其实已经 healthy，
  数据也可能已经导入成功。
  - 规避：用 Git Bash 跑
    `RAG_HELPER_DIR=/d/PycharmProjects/rag_helper ./deploy.sh joint`（bash 不把 stderr 当错误）。
  - 以后改 `deploy.ps1` 时给这条命令加 `2>$null`，或在函数内临时
    `$ErrorActionPreference='Continue'`；**改部署脚本前按 CLAUDE.md 先问用户**。
- 从开发环境切到演示环境时，如果之前只 `docker stop` 过 dev-infra 的容器，
  `its-my-go-rabbitmq` 容器还会在（停止状态）。演示 compose 用同名容器，会报
  `Conflict. The container name "/its-my-go-rabbitmq" is already in use`。先
  `docker rm its-my-go-rabbitmq`（数据在 `its-my-go-rabbitmq-data` 卷里，不受影响）再起演示栈。
- 2026-12-01 用 bash 的 `deploy.sh joint` 时，联合栈全部 healthy、`/health` 返回 ok，但脚本
  仍以 1 退出（未定位到具体子命令；以容器状态与健康检查为准）。

### 5.48 ★ Git Bash 会把 vmrun 的客户机路径参数改写成 Windows 路径（2026-12-01 踩到）

用 Git Bash 调 `vmrun ... runProgramInGuest <vmx> /bin/bash -c '...'` 时，MSYS2 会自动把
`/bin/bash` 改写成 `C:\Program Files\Git\bin\bash.exe` 再传给 vmrun，客户机里当然找不到；
`fileExistsInGuest /etc/hostname`、`listDirectoryInGuest /tmp`、`CopyFileFromGuestToHost /tmp/...`
也会被同样改写，表现为「未找到文件 / 文件名无效 / 该对象不是一个目录」。
`listProcessesInGuest` 不涉及路径，所以看起来像“部分 guest 操作能用”，很容易误判成
VMware Tools 坏了。

修法：命令前加 `MSYS_NO_PATHCONV=1`（或 `MSYS2_ARG_CONV_EXCL='*'`）。

当天就是用这个办法，在 VM 网络换网段后通过 guest 命令把 netplan 从静态改成 DHCP
（改前备份为 `/etc/netplan/50-cloud-init.yaml.bak-20261201`），具体网络信息见
[docs/deployment.md](docs/deployment.md) 的「生产（演示）部署：内网 VM」。

### 5.49 ★ 测试库残留 4 份政策种子会让 `PlatformPolicyControllerTest` 唯一键冲突（2026-12-08 踩到）

`application-test.yml` 里 `itsmygo.policy.seed-enabled=false`，测试用 `PlatformPolicyControllerTest`
自己插入 `refund` 政策再断言。但如果**有人用非 test profile 连过 `its_mygo_test`**（哪怕只是临时
起一次应用），`PlatformPolicySeedRunner` 会把 merchant / privacy / refund / terms 四份种子写进测试库；
之后全量测试跑到该用例就报 `Duplicate entry 'refund' for key 'uk_platform_policy_key'`，
而且错误只在「本机测试库」出现，CI（全新库）是绿的，很容易误判成代码问题。

处理：删掉测试库里这 4 行残留（`platform_policy` + 对应 `platform_policy_section`）后单跑该用例
即恢复；**不要**把 seeder 改成 upsert 来“兼容”这种脏数据，测试库本就不该有种子。
跑全量前可用 `SELECT COUNT(*) FROM its_mygo_test.platform_policy` 快速自查（应为 0）。

### 5.50 ★ dev-nginx 把 `host.docker.internal` 解析出 IPv6，Docker Desktop 下不可达（2026-12-12 踩到）

**症状**：前端偶发「网络异常，请稍后重试」。nginx 日志里每个 `/api` 请求都先出现
`connect() to [fdc4:...]:8083 failed (101: Network unreachable)` +
`upstream server temporarily disabled`；后端重启窗口里 IPv4 / IPv6 同时被判不可用，
直接 `no live upstreams` 返回 **502**（响应体是 nginx 的 HTML，前端拿不到 message，
只能显示兜底文案）。

**原因**：`dev-infra` 的 dev-nginx 用 `proxy_pass http://host.docker.internal:${JAVA_PORT}`，
启动时解析出 AAAA + A；Docker Desktop 的 IPv6 网关不可达，平时每次请求先失败一次再回退 IPv4，
只留日志噪音；后端一重启（8083 拒连）两条路都断，就放大成用户可见的 502。

**处理**：`dev-infra/docker-compose.yml` 的 dev-nginx 加
`sysctls: net.ipv6.conf.all.disable_ipv6=1` 与 `net.ipv6.conf.default.disable_ipv6=1`，
容器内只走 IPv4；改完需重建：
`cd dev-infra && docker compose --env-file .env --profile proxy up -d dev-nginx`。
前端同时把 502/503/504 的兜底文案改为「服务暂时不可用，请稍后重试」（`frontend/src/api/http.ts`
的 `fallbackErrorMessage`），与真正的断网区分开。

**验证**：重建后 `docker exec its-my-go-dev-nginx cat /proc/sys/net/ipv6/conf/all/disable_ipv6`
为 `1`；`http://localhost:9090/api/health` 等接口 200；nginx 日志不再出现 IPv6 地址与
`upstream server temporarily disabled`。


### 5.51 ★ 多模块后 surefire / spring-boot:run 读不到根 `.env`（2026-12-15 踩到）

**症状**：拆多模块后 `./mvnw test` 报
`PlaceholderResolutionException: Could not resolve placeholder 'JWT_SECRET'`；
根目录 `./mvnw spring-boot:run` 直接 `Process terminated with exit code: 1`。

**原因**：① Maven 在子模块目录执行 surefire 与 `spring-boot:run`，而 `application.yml` 用
`optional:file:.env` 按**当前工作目录**找 `.env`，子模块目录下没有它；② 聚合父 POM 上执行
`spring-boot:run` 会对所有模块逐个跑 goal，没有启动类 / 插件的模块直接失败。

**处理**：`itsmygo-app/pom.xml` 给 `maven-surefire-plugin` 与 `spring-boot-maven-plugin` 都设
`workingDirectory=${maven.multiModuleProjectDirectory}`；根 `pom.xml` 的 boot 插件 `skip=true`，
app 覆盖 `skip=false`。单跑某测试类时加 `-Dsurefire.failIfNoSpecifiedTests=false`
（`-pl itsmygo-app -am` 会顺带构建无匹配测试的上游模块）。


## 6. 历史记录

> 一行一条，只保留标题与关键点；完整背景 / 改动 / 验证见 `git log`（按日期或标题检索）。
> 已并入其他文档的机制（认证、库存、缓存、拆单、AI 客服等）见
> [implementation.md](docs/implementation.md) 与 [architecture.md](docs/architecture.md)。

- **2026-12-19** Redis Lua 脚本统一外置到根目录 `lua/`（D71）—— 8 个类里的 11 段内联 Lua 文本块迁出为 `lua/*.lua`；
  `itsmygo-common` 把 `lua/` 打包到 classpath `lua/`，新增 `common.util.RedisScriptUtils` 统一加载，
  各组件只保留 `RedisScript` 常量引用；同步 decisions（D71）/ architecture / implementation / README / CLAUDE。
  **验证**：`./mvnw -q -DskipTests test-compile` 通过，lua 资源已复制到 `itsmygo-common/target/classes/lua/`；`./mvnw test` 全量 434 条通过。
- **2026-12-19** 明确缓存边界（D70）—— `common.cache` 只保留通用 Cache-Aside（`RedisCacheHelper`），
  `RedisLock` 移到 `common.lock`；Redis key 前缀与 `redisKey()` 收归 `CommonConstants`，`common.constants`
  不再依赖 cache；新增 app.cache 的 `ProductCache` / `CategoryTreeCache` / `AuthIdentityCache`，与
  `CartCountCache` / `CheckinRedisStore` / `LotteryRedisStore` / `ProductBloomFilter` 一起统一封装业务缓存，
  业务服务不再直接调用 `RedisCacheHelper` 或手拼 key；同步 decisions（D70）/
  architecture / implementation / README / CLAUDE。**验证**：`./mvnw -q -DskipTests test-compile` 通过，
  按要求未运行测试。
- **2026-12-19** 类名按分层职责校正（D69）—— `AgentEventMapper`→`AgentEventConverter`、
  `AuthIdentityService`→`AuthIdentityResolver`、`AgentToolTicketService`→`AgentToolTicketStore`、
  `PlatformPolicySeeder`→`PlatformPolicySeedRunner`、`ReportFormats`→`ReportFormatUtils`、
  `OrderCreatedMqPublisher`→`OrderCreatedPublisher`、api 的 `ReportController`→`ConsumptionReportController`、
  internal 的 `UserProfileController`→`AgentUserProfileController`；测试 `AgentEventMapperTest`→
  `AgentEventConverterTest`、`UserProfileTest`→`AgentUserProfileTest`、`UserProfileControllerTest`→
  `UserControllerTest`；同步字段名与文档。**验证**：`./mvnw -q -DskipTests test-compile` 通过，
  旧类名零残留，按要求未运行测试。
- **2026-12-19** 分层收口细化（D68）—— `service.impl` 只留 52 个接口实现，25 个无接口协作类移入
  `service.support`，`ReportFormatUtils` 移到 `util`；`@TransactionalEventListener` 集中 `listener`
  （`AgentOrderWatchListener` 迁入），`@RabbitListener` 与 RabbitMQ 配置集中 `mq`（消费从 `task`、
  Rabbit 拓扑从 `config` 迁入），`@Scheduled` 全部集中 `task`（新增 `ProductBloomFilterRefreshJob`、
  `AgentSessionHeartbeatJob`，`ProductBloomFilter` 去掉 `ApplicationRunner` / `@Scheduled`，新增
  `runner.ProductBloomFilterWarmupRunner`）；`SecurityConfig` / `AuthIdentityResolver` 收拢 `security`；
  common 纯化（业务缓存移 app `cache`、13 个 properties 移 app `properties`、Redis 设施移 `common.cache`、
  `TransactionCallbacks` 移 `common.util`、`CurrentUser` 移 `common.security`、`PlatformPolicyParser`
  移 app `util`）；model 去掉 `pojo` 层并独立 `enums`（`ChatEvent` 移入 `vo`）；controller 按访问面分
  `admin`/`merchant`/`internal`/`api`；agent 分 `agent.client` / `agent.support`；测试分为 `integration`
  集成测试 + 同构单测。同步 decisions（D68）/ architecture / implementation / README / CLAUDE。
  **验证**：`./mvnw -q -DskipTests clean test-compile` 通过，包-路径一致性 664/664、旧 FQN 零残留，
  按要求未运行测试。
- **2026-12-19** 目录按标准 Spring Boot 分层扁平化并合并 common（D67）—— `app/common` 拆分：
  不依赖业务层的公共设施并入 `itsmygo-common`（`common.properties` 13 个配置含 agent 4 个、
  `common.cache`、`common.event`、`common.security`（jjwt 依赖下沉）、`common.util`、
  `common.storage`），原 common 模块遗留的 `service.common.StorageService(Impl)` 迁入 `common.storage`，
  common 不再有 `service` 包；依赖 model / mapper / 业务服务的组件归入 app 的 `service.impl` /
  `mq` / `task` / `runner` / `listener` / `cache` / `event` / `security`，买小购 9 个运行时类保留在
  app 的 `agent` 包；`controller` / `mapper` / `task` / `service` + `service.impl` 与 model 的
  `pojo.dto` / `pojo.entity` / `pojo.vo` 全部平铺，测试包同步迁移。同步 decisions（D67）/
  architecture / implementation / README / CLAUDE。
  **验证**：`./mvnw -q -DskipTests clean test-compile` 通过，按要求未运行测试。
- **2026-12-19** 常量统一收口到 `itsmygo-common` 的 `common.constants`（D66）—— 按领域拆 24 个
  `XxxConstants`（`Common` / `Storage` / `RateLimit` / `Role` / `Security` / `User` / `Auth` / `Admin` /
  `Chat` / `Coupon` / `Checkin` / `Lottery` / `Agent` / `AfterSale` / `Order` / `Product` / `Category` /
  `Cart` / `Footprint` / `Notification` / `Review` / `Merchant` / `Report` / `Policy`），迁移约 260 个
  值常量（实体 `ChatMessage` / `Conversation` / `Coupon` / `UserCoupon` / `Merchant` / `Payment` /
  `CheckinChestReward` / `CheckinChestView` 及 70+ 服务内私有常量）；删除 `Roles` / `UserStatus` /
  `AdminInvitationStatus` / `OrderStatusValue` / `OrderCreatedRabbitTopology` /
  `OrderTimeoutRabbitTopology`，`AfterSaleConstants` 整类迁入（`isRefundable` 归入 `OrderConstants`）；
  `RedisScript` / `SecureRandom` / gRPC `Metadata.Key` / 可变 `META` / 依赖私有 record 的
  `COURIERS` / `ORIGINS` 留原处。同步 decisions（D66）/ architecture / implementation。
  **验证**：`./mvnw -DskipTests clean compile` 与 `test-compile` 通过，按要求未运行测试。
- **2026-12-19** 合并为 3 个 Maven 模块（D65，取代 D63 八模块）—— `itsmygo-foundation` /
  `itsmygo-commerce` / `itsmygo-marketing` / `itsmygo-agent`（含 `agent.proto`）/ `itsmygo-platform`
  源码整体并入 `itsmygo-app`（229 个 Java 文件 + proto），保留 `itsmygo-common` / `itsmygo-model`；
  业务包名不变、业务代码零改动；app pom 合并依赖与 protobuf 插件，根 pom modules /
  dependencyManagement 收为 3 模块，Dockerfile 同步。切面统一放 app 的 `com.tsuk1.itsmygo.aspect` 包：
  `AdminAuditAspect` 恢复 `execution(public * com.tsuk1.itsmygo.controller..Admin*Controller.*(..))`
  切点并直接注入 `AdminAuditService`，删除仅为 common 隔离而加的 `AdminAuditRecorder` /
  `AdminAuditRecord` / `AdminAuditRecorderImpl`；`RateLimitAspect` 一并移入。
  同步 decisions（D65）/ architecture / implementation / README / CLAUDE。
  **验证**：`./mvnw -DskipTests clean compile` 通过（`itsmygo-app` 生成 `agent.v1.*` 50 个类）；
  按要求未运行测试。
- **2026-12-16** 订单号 / 支付流水号改用雪花 ID（D64）—— `OrderNoGenerator` 从 `yyyyMMddHHmmss` + 6 位随机数
  改为 MyBatis-Plus 3.5.17 自带的 `Sequence`（41 位毫秒时间戳 + 5 位 datacenterId + 5 位 workerId + 12 位序列），
  订单号 19 位数字、支付流水号 `PAY` + 雪花 ID；节点号 `itsmygo.snowflake.worker-id` / `datacenter-id`
  收口到 `.env` 的 `SNOWFLAKE_WORKER_ID` / `SNOWFLAKE_DATACENTER_ID`（0–31，默认 0，多实例必须不同），
  application.yml / .env.example / docker-compose.yml 同步；数据库 `uk_order_no` / `uk_payment_no` 保留兜底。
  时钟回拨 ≤5ms 由 `Sequence` 等待重试、>5ms 抛异常拒绝生成。
  **验证**：新增 `OrderNoGeneratorTest` 5 条（格式、16 线程 × 500 并发唯一、小回拨重试、大回拨抛错）全绿；
  `OrderControllerTest`(33) / `OrderAsyncCreationTest`(6) / `OrderSplitTest`(4) / `PaymentConcurrencyTest`(2) 全绿；
  同步 requirements / architecture / implementation / decisions / deployment / CLAUDE / README / diagrams。
- **2026-12-15** 按大领域拆 Maven 多模块（D63）—— 单模块拆为 common / model /
  foundation / commerce / marketing / agent / platform / app 八个模块；chat 留 foundation，
  marketing 独立，platform 留 admin/audit/report/badge；全部 pojo 放共享 model；
  foundation 用端口倒置（`ChatCardProvider` 由 commerce 实现、`MerchantAdminQueryPort` 由
  platform 实现）消除反向依赖；测试与资源集中 app，根 `./mvnw spring-boot:run` 保持可用；
  Dockerfile 改为多模块构建。包名基本不变。**验证**：重置后的干净测试库全量测试 429 条全绿；
  `mvn package` 与 `spring-boot:run` 启动成功；前端 type-check + Vitest 95 条通过；
  未执行 `docker build`。
- **2026-12-13** implementation 章节顺序修复 —— `3.39–3.66` 曾被追加在 §7 之后
  （§7 早在 M5 就存在，后续新增章节直接写在文件末尾），导致编号顺序断裂、渲染成 §7 的子节。
  已将 `3.39–3.66` 整体移回 §4 之前，内容未改写；并在 implementation 文首补「新增小节按编号
  插入，不要追加到文件末尾」的约定。**验证**：移动前后非空行集合一致（仅多一个 `---` 分隔符），
  标题顺序为 `3.38 → 3.39 … 3.66 → §4`；纯文档改动，无代码与测试变更。
- **2026-12-13** 总体架构重组（architecture §3）—— 原 §3 是按功能上线时间追加的专题
  （M30 售后、M31 异步补账、RBAC、日志、商品归档、报表），改为八个架构视图：运行形态、
  模块地图与依赖规则、领域模型与状态机、关键业务链路、横切机制、数据存储、前端架构、
  演进边界。补齐了模块地图（auth / user / product / cart / order / aftersale / coupon /
  activity / chat / agent / notification / rbac / merchant / admin / report / task 等）、
  领域模型（商品库存、交易、售后、营销资产、客服动作）与前端架构；去掉标题里的里程碑与日期，
  历史只留在本文件。原 §3.11 数据存储编号改为 §3.6，相关引用已同步；顺带修正 §4.7
  「已支付订单可取消」的过时表述（与 D28 一致：仅 `PENDING_PAYMENT` 可取消）。
  **验证**：全仓 grep 无残留指向旧编号（§3.11 / 旧 §3.6 / §3.7）的引用；纯文档改动，
  无代码与测试变更。
- **2026-12-13** 文档重构：决策记录抽离 + 存储结构设计 —— ① 原 `architecture.md` §6 的
  D1–D62 决策表原样迁移到 [docs/decisions.md](docs/decisions.md)，明确「编号稳定、只追加、
  不复用」；architecture §6 改为指针，保留三条业务红线与维护规矩。② architecture 新增
  §3.11「数据存储结构设计」：MySQL 按业务域列出表 / 关键列 / 唯一键与索引；Redis 列出
  全部 key 模式、类型、TTL 与降级策略；RabbitMQ 列出超时关单与下单补账两条拓扑、消息体、
  幂等与扫描兜底。③ 修正 §3.6 事件体描述：实际 `OrderCreatedEvent` 只有 `orderIds` /
  `cartItemIds`，不含 lines / coupon（消费端以 DB 为准）。同步更新 CLAUDE.md、README、
  requirements、HANDOFF 与 diagrams 的文档地图。**验证**：全仓 grep 无残留的
  「决策记录在 architecture §6 / D1–D36」引用；纯文档改动，无代码与测试变更。
- **2026-12-12** 500 人抢 10 件并发抢购测试 —— 新增 `jmeter/its-mygo-flash-sale.jmx`、
  `jmeter/data/users-flash.csv`（500 账号）与 reset / check SQL：每个线程先登录、读预置地址、
  领下单令牌，再用 JMeter 同步定时器（`groupSize=0` = 全部线程）集合，同一瞬间对
  SKU 900001 下单；JSR223 断言只接受 `200`（记 WON）与 `400 + 库存不足`（记 STOCK_OUT），
  其他任何 code 判失败。**验证（2026-12-12）**：8082 测试实例（`ITSMYGO_RATELIMIT_ENABLED=false`、
  Hikari 50、同步建单）500 线程实测 2000 个样本 0 失败，订单结果恰好 **WON 10 / STOCK_OUT 490**；
  数据库订单 10、订单项 10、订单号无重复，SKU 库存 0、商品汇总库存/销量 0/10，Redis 库存 0。
  **坑**：① 500 账号同 IP 登录必须关闭限流（登录 10 次/分钟/IP），否则只有前 10 个能登录；
  ② 并发创建「默认地址」会先 UPDATE 空区间再 INSERT，触发 InnoDB 间隙锁死锁 —— 地址改为
  重置 SQL 预置、计划只调 `GET /api/addresses` 读取，与抢购机制无关的竞态不混进测试。
- **2026-12-12** JMeter 核心业务接口测试计划 —— 新增 `jmeter/its-mygo-core.jmx` 与
  `jmeter/README.md`：TG 公开浏览（分类 / 列表 / 详情 / 库存 / 品牌 / 领券）、TG 登录读链路
  （profile / badges / cart / orders / notifications / coupons / favorites / footprints）、
  TG 购物车增改删、TG 下单支付闭环（token → 下单 → 查单 → 支付），全局断言 HTTP 200 +
  `$.code=200`，商品与 token 全部动态提取。配套 `jmeter/data/seed-test.sql`（只写
  `its_mygo_test`，固定 id 幂等）与 3 份账号 CSV。**验证（2026-12-12）**：测试实例
  8082（`its_mygo_test` + Redis db1，`ORDER_CREATE_ASYNC=false`）实测 537 个请求 0 失败，
  3 张订单创建并支付成功、`payments` 3 条、SKU 900002 库存 DB/Redis 一致（99994），
  购物车清空；HTML 报告见运行产物。**踩坑**：`spring-boot:run` 的
  `-Dspring-boot.run.useTestClasspath=true` 在 Boot 4 下不生效，必须用
  `SPRING_DATASOURCE_URL` / `SPRING_DATA_REDIS_DATABASE` 显式指向测试库（见 jmeter/README）；
  JMX 手工编写注意 Simple Controller 的 testclass 是 `GenericController`、
  IfController 表达式模式必须写 `${__jexl3(...)}`、裸 body 的 POST 要显式全局 JSON 头。
- **2026-12-08** 短信验证码登录（D62）—— 仿黑马点评新增「手机号 + 验证码」登录：
  `POST /api/auth/sms-code`（6 位码存 Redis `its-my-go:auth:sms-code:<phone>`，TTL 2 分钟；
  同号 60 秒 SETNX 冷却 + IP 5 次/60s；演示模式响应回显 code）、`POST /api/auth/sms-login`
  （Lua 原子「比对 + 删除」，一次性；错 5 次作废；按 phone 查 users，未注册自动建 CUSTOMER：
  username `u<phone>`、随机 BCrypt 密码、昵称「手机用户XXXX」，`uk_username` 兜并发；
  IP 10 次/60s）。前端登录页加「密码登录 / 验证码登录」Tab，发码成功后
  `ElNotification` 顶部显示验证码（10 秒），60 秒倒计时；登录成功后与密码登录一致。
  无新表 / 迁移。**验证**：后端 `SmsAuthControllerTest` 8 条全绿，全量 426 条全绿；前端
  `Login.sms.spec.ts` 2 条、全量 85 条通过、type-check 通过；9090 联合栈实测：13800000001
  发码 → 顶部通知「验证码：449288」→ 登录识别为 user00001；13900000001 首次登录自动建号；
  同一码复用 400、60 秒内重发 429；截图确认 Tab / 通知 / 倒计时。临时账号 u13900000001
  已删除。Apifox 已补 `Auth · sms-code` / `Auth · sms-login` 两个接口与正向 / 负向 / 边界值 /
  安全性共 8 条用例（登录正向用例依赖 sms-code 正向用例提取的 `smsCode` 环境变量，需按顺序执行）。
  **已知限制**：验证码回显仅演示；`users.phone` 无唯一索引，多条时取最早 id。Apifox 用例
  未在本机执行：MCP 没有运行用例的方法，且 8082 测试环境名下的端口被 hm-dianping 占用。
- **2026-12-08** 测试库批量造用户 —— 用户要求给平台加 5000 个用户。按「造数据只连测试库」
  约定新增 `scripts/seed-users.mjs`（`npm run seed:users [-- 数量]`）：拼
  `INSERT ... ON DUPLICATE KEY UPDATE` 经 `docker exec` 交给共用 `mysql` 容器执行，不引
  Node MySQL 驱动，数据库密码只在容器内展开；账号 `user00001`–`user05000`，昵称
  「测试用户XXXXX」、手机号 `13800000001`–`13800005000`、角色 CUSTOMER、状态正常，
  密码统一 `Test@123456`（BCrypt 哈希写在脚本常量里，注释了明文来源）。**验证**：测试库
  5011 个用户（新增 5000，另有 10 个试跑）、`user%` 恰好 5000 条且手机号全不重复、抽查
  user00001 / 02500 / 05000 的 role / status / 哈希长度均正确；用 Spring
  `BCryptPasswordEncoder.matches` 校验哈希与明文通过；脚本重跑新增 0。**未做真实登录接口
  验证**：8082 被另一个项目 hm-dianping 占用，ItsMyGo 测试实例当前没跑。
  **补充（同日）**：用户明确要求把这 5000 个用户也迁到开发库，已用跨库
  `INSERT IGNORE INTO its_mygo.users (...) SELECT ... FROM its_mygo_test.users WHERE username LIKE 'user%'`
  复制完成（开发库共 5020 个用户，手机号全不重复，抽查 user00001 / user05000 正常）；
  `scripts/seed-users.mjs` 本身仍只写测试库。
- **2026-12-08** dev:joint 日志双写 + 5 个服务窗口 —— 用户反馈联合启动后 rag_helper 三个窗口全黑，
  Spring Boot / Vite 的日志只进窗口不进文件（`.dev-logs` 里只有启动标记）。原因是 Maven 插件 fork
  JVM、npm / Vite 的 stdout 直接写控制台，`cmd.exe` 的 `>` 重定向只覆盖 cmd 自身。新增
  `scripts/service-runner.mjs`：`dev:joint` 用 `start "<标题>" /wait` 给每个服务开独立控制台，
  runner 接住子进程 stdout/stderr，同时写控制台窗口与 `.dev-logs/<服务名>.log`（窗口关掉日志仍继续
  写文件）；`processes.json` 记外层 cmd 的 PID，`dev:joint:stop` 的 `taskkill /T` 收整棵服务树。
  **坑**：npm 的子 shell 启动时会把控制台标题改成 `C:\WINDOWS\system32\cmd.exe`，runner 在 2 / 5 /
  10 秒时用 `process.title` 重新写回 `ItsMyGo - <服务名>`。**验证**：当前联合栈 5 个
  `.dev-logs/*.log` 均有实时输出（backend Spring SQL、frontend `VITE v8.3.4 ready`、rag 三个
  uvicorn / gRPC 启动日志），`dev:joint:status` 五项健康，窗口枚举到 5 个标题正确的服务窗口；标题
  修复用同一条 npm→cmd→vite 链路（临时 5199 端口）复现确认。`dev:joint:stop` 未在本次重启后实际
  执行（不打断正在使用的环境），PID 树（外层 cmd → runner → 服务）已核对。**补充（同日）**：
  `dev:joint:stop` 现在杀掉应用进程后会自动 `docker compose stop` 整个 dev-infra（只停不删，
  容器与数据卷都保留）；没有 `processes.json` 时不动 Docker，避免误停共用中间件。
- **2026-12-06** AI 会话实时更新（D61）—— 回访由 agent 后台写入 Mongo，浏览器只能靠
  10 秒轮询，用户感觉「要点通知 / 刷新才看到」。新增 `GET /api/agent/events`（SSE，
  按用户订阅）与 `AgentSessionEventService`；`AgentOrderWatchServiceImpl.deliver` 在回访
  写入成功（gRPC 流结束）后推 `session-updated`，前端 `subscribeAgentEvents` 收到即刷新
  当前会话，断线 3 秒重连，10 秒轮询保留兜底。**验证**：`AgentSessionEventServiceTest`
  3 条（订阅收到事件 / 按用户隔离 / 未登录 401）；`AgentOrderWatchTest` 7 条，新增
  `watchDeliveryPushesSessionUpdatedEventToSubscriber` 覆盖「订单状态事件 → 关注投递 →
  SSE 帧（含 sessionId）」整条 Java 链；前端 `parseSessionUpdated` 3 条；联合栈实测浏览器
  `GET /api/agent/events` 建连 200、心跳保活、断线重连。**联合栈 E2E 已验证**：testuser 订单
  20261025120313481238（id 785）售后中时建好 REFUNDED 关注（PENDING），商家同意售后单
  AS20261206193758983830（整单仅退款）后系统自动退款；独立订阅在 t0 收到
  `session-updated`，t0+945ms 当前会话自动出现回访消息，全程未刷新、未点击
  （10 秒轮询仅兜底）。
  **补充（同日）**：用户反馈「退款成功后点了系统通知才看到回访」——根因是关注被另一个
  会话的催办刷新（`refreshWatch` 会改 `session_id`），回访写入新会话，而页面停留在旧会话。
  `ChatCenter` 对非当前会话的 `session-updated` 改为弹 `ElNotification` 站内提示，点击
  直达该会话；当前会话仍直接刷新。新增 `ChatCenter.sessionEvents.spec.ts` 3 条；前端全量
  83 条通过、type-check 通过。**联合栈跨会话实测（2026-12-06）**：testuser 对订单 841
  申请仅退款（AS20261206204121393593），新会话 A（`3345ecd4…`）建立 REFUNDED 关注；
  预览停在会话 B（`cd7b74d…`）时商家同意售后，系统自动退款，关注 106 → `SUCCEEDED`，
  通知 103 链接会话 A；页面右上角出现「买小购 · 另一个 AI 会话有新消息」站内提示，
  点击后跳到会话 A，回访消息（¥999.00）已在聊天框，全程未刷新页面。
- **2026-12-06** AI 客服查售后 + 订单商品关键词（D60）—— 顾客给 `AS` 售后单号时客服只有
  订单查询工具，查不到只能反复要订单号。新增 `POST /internal/agent/after-sales/query`
  （票据鉴权、只查本人；售后单号 / 订单号 / 状态 / limit，响应不含 PII）与
  `AfterSaleService.findForAgent`；`orders/query` 加 `keyword` 按订单项商品名找单
  （EXISTS 参数绑定）。rag_helper 加 `query_after_sales` 工具、`query_orders.keyword`，
  `order_guard` 意图词补「售后」。**验证**：ItsMyGo 后端全量 429 条、rag_helper
  unit+regression 303 条全绿；联合栈实测顾客问售后单号与「打印机订单」均能查到。
- **2026-12-06** 修复售后中订单不能催退款 + 详情页按钮 —— D59 把售后订单切到
  `AFTER_SALE` 后，`AgentUrgeActionService` 的催退款校验仍只允许 `REFUNDING`，AI 客服
  出现「售后中反而不能催退款」；prepare 与执行时二次校验改为 `REFUNDING` / `AFTER_SALE`
  都允许，`AFTER_SALE` 通知文案标「售后处理中」；催发货仍只允许 `PAID`。`OrderDetail.vue`
  售后中不再显示「申请售后」按钮（用户要求）。**验证**：催退款测试 3 条（含新增 AFTER_SALE
  可催用例）、前端 type-check + Vitest 77 条全绿；浏览器实测订单 842（售后中）详情页只有
  「联系卖家」，订单 840（已完成）仍有「申请售后」。
- **2026-12-06** 售后申请切换订单状态（D59）—— 用户否定了「售后只挂单、订单状态不变」的
  初版（D58），要求订单状态本身切到「售后中」。`OrderStatus` 新增 `AFTER_SALE`；
  `AfterSaleApplyService.apply` 用 `compareAndSetStatus` CAS 切状态并把原状态写入
  `status_before_refund`（复用旧整单退款同一列，互斥不冲突）；撤销 / 驳回 / 退款结束后
  `restoreOrderStatusAfterSale`：还有进行中售后单就保持，否则整单退完走 `REFUNDED`、
  未退完恢复原状态；统计口径「已支付订单」SQL 全部加入 `AFTER_SALE`。存量单不回填，
  由 D58 的 scope `EXISTS` 条件兼容。**验证**：售后测试 15 条、订单 / 关注 / 客服 61 条、
  前端 type-check + Vitest 77 条全绿；API E2E 订单 841 `SHIPPED → AFTER_SALE → 撤销恢复
  SHIPPED`；浏览器实测「退款/售后」标签订单 841「售后中」、存量 838「待收货 + 售后中 ·
  待审核」。
- **2026-12-06** 顾客端订单列表「退款/售后」覆盖售后单（D58）—— 售后单独立建模后申请
  售后不改订单状态，原标签只按 `REFUNDING,REFUNDED` 筛，有售后单的订单「看不见」。
  `GET /api/orders` 新增 `scope=after-sale`（订单状态或有效售后单），`OrderView` 附带
  `afterSale` 摘要（详情为 null）；**订单状态保持单值**，卡片标「售后中 · 状态」/
  「售后已退款」。`AfterSaleService.effectiveStatusesByOrder` 每页一次批量查询。
  **验证**：售后测试 14 条、订单测试 33 条、前端 77 条全绿；浏览器实测订单 838
  （待收货 + 售后单待审核）出现在「退款/售后」并标注「售后中 · 待审核」。
- **2026-12-06** M32 订单进展主动回访**已实现** —— 用户要求智能体自主追踪订单，
  商家发货 / 退款后及时告知。复用 `agent_actions` 新增 `ORDER_WATCH`（`PENDING`，7 天），
  催办成功自动建关注；`watch_order` 工具供用户显式「发货了告诉我」；`OrderStateService`
  / 售后整单退款发布 `OrderStatusChangedEvent`，`AFTER_COMMIT` 监听后丢进
  `agentWatchExecutor`，经内部事件 `order-watch-fired` 让 agent 按订单快照模板写
  assistant 历史（`chat_message.watch_action_no` 幂等）；发货复用 `ORDER_SHIPPED`，
  退款完成新增 `AGENT_FOLLOWUP` 通知；投递失败重试 3 次，`AgentOrderWatchScanJob`
  兜底过期 / 不可达 / 中断；删除会话取消未触发关注；前端会话 10s 静默刷新 +
  通知链接 `?sessionId=` 直达。**验证**：后端全量 408 条、前端 Vitest 77 条、
  rag_helper unit + regression 300 条全绿；联合栈 E2E 实测通过 —— 订单 830
  （tsuk1 的小店）催发货 → 商家发货 `SFE2E20261206` → 5s 后发货回访；申请退款 →
  催退款 → 商家同意 → 6s 后退款回访 + `AGENT_FOLLOWUP` 通知；订单 765（商家A数码店）
  重走退款 → 新通知 id 75 → 浏览器点通知直达 `/user/messages/agent?sessionId=…`
  并显示 ¥66.00 回访。E2E 中发现并修正退款通知 link 前缀（`/messages/agent` →
  `/user/messages/agent`，顾客端实际路由），补充单测断言。
  设计背景见 requirements §2.19 / architecture D57，实现见 implementation §3.27.1。
- **2026-12-06** 催发货 / 催退款改为**免确认 + 平台通知 + 商家全局提示条** ——
  用户要求智能体识别催办意图后不再二次确认，直接以平台通知发给商家，并在商家任意页面
  顶部弹出引人注目的提示（只展示最新一条、最多存在 1 分钟、点击跳对应订单）。
  Java `prepareUrgeShipment/Refund` 改为校验后立即发送：动作落 `SUCCEEDED / FAILED`
  （不再出现 `PENDING_CONFIRM`），同用户 + 类型 + 订单加 Redis 锁防并发，
  保留订单状态二次校验与 10 分钟冷却；催退款从「以 AGENT 身份写顾客—商家会话」
  改为和催发货一样走 `notifications`（`URGE_REFUND`）。V49 把旧待确认催办草稿统一
  `CANCELLED`（用户选择「旧草稿统一作废」）。前端新增 `UrgeNoticeBanner.vue` 挂在
  `App.vue`，复用 `/api/notifications` 10s 轮询 + 回前台刷新，按**通知创建时间** 60 秒窗口
  展示最新一条未读催办，点击已读并跳订单页；不新增库、表、后端接口。
  rag_helper 同步改工具描述、提示词与执行流标签；催办成功后 agent 按「回访」组织回复
  （说明已做的事 → 站在用户角度共情安抚 → 交代后续），工具返回附带回访提示，
  话术模板与话术库改为免确认 + 回访口径，不承诺时效 / 补偿 / 做不到的跟进。
  **验证**：后端全量 402 条、前端 75 条、
  rag_helper 全量单测 165 条通过；联合栈浏览器实测 —— testuser 对话「帮我催一下发货」不再出现
  确认卡，action `a94afffd…` 直接 `SUCCEEDED`，生成 `URGE_SHIPMENT` 通知（id 63 → tsuk1 / 3597）；
  tsuk1 停留在首页也能在顶部看到红色提示条，点击后提示消失、通知 `read_at` 写入，并跳转到
  `/merchant/orders?orderId=830`。再次对话（通知 id 64）验证回访：最终回复
  「已经通过平台通知帮您联系商家催办了……换谁遇到这种情况都会着急，您的感受我理解。
  商家处理后会通过平台通知您，订单页也能看到进展」——说明已做的事、共情安抚、交代后续
  齐全，无确认卡，无具体时效或补偿承诺。退款路径因本地无 `REFUNDING` 订单且整单退款接口报 500
  （既有问题），仅由后端集成测试覆盖，未做浏览器实测。
- **2026-12-06** 优化订单 / 催发货意图识别 —— 用户问「那我买的笔记本怎么还没有发货」时，
  模型跳过本轮查单、拿历史订单状态作答，终稿接地删成「暂时没法确认」，没有触发催发货。
  rag_helper 主提示明确订单 / 发货问题每轮必须 `query_orders`（按商品 / 品类匹配），
  新增 `OrderIntentGuardMiddleware` 兜底（未查单即作答会作废重问一次），并补单测。
  **验证**：联合栈同一会话复现，trace 出现「查询订单」→「通知商家催发货」，订单 842
  （MateBook B3-420）被催，final 按回访话术回复；rag_helper 全量单测 **175 条**通过。
- **2026-12-06** 修复催办失败回复泄露「本轮资料未覆盖」+ 结算结果页 404 未处理 ——
  催办冷却中被再次催办时，终稿接地校验把「商家后续会怎么处理」的臆测判为无依据，
  修复提示词按旧口径插入「本轮资料未覆盖这部分，无法确认」。rag_helper 改为优先整句删除、
  必要时用自然话术「这部分我暂时没法确认，建议以平台页面显示为准」，校验器放行
  「商家处理后会通过平台通知 / 订单页能看到进展」这类平台流程表述（具体时效与补偿仍拦截），
  并要求催办失败时只说明工具原因并安抚、不猜商家处理动作。另修复 `CheckoutResult.vue`：原来用
  `Promise.all` 取多个订单，任一订单 404 会让 mounted 钩子抛未处理异常；改用
  `Promise.allSettled`，保留其余订单，全部取不到时显示「没有找到订单」空状态。
  **验证**：前端 `CheckoutResult.spec.ts` 2 条、全量 77 条通过，`type-check` 与生产构建通过；
  浏览器实测 `/checkout/result?ids=999999` 显示空状态、无 mounted 钩子报错；催办冷却回复
  改为只解释原因并安抚，换订单 785 正常催办仍保留「商家处理后会通过平台通知您」的后续
  （详见 rag_helper HANDOFF §3.157）。
- **2026-12-06** 修复 SSE 断连刷错误页鉴权异常 —— 日志反复出现
  `Unable to handle the Spring Security Exception because the response is already committed`。
  根因：SSE 客户端断开后 Tomcat 走异步错误处理，渲染 `/error` 用的是 **INCLUDE 分派**；
  `dispatcherTypeMatchers(ASYNC, ERROR)` 不覆盖 include，`/error` 落到
  `anyRequest().authenticated()` 被拒，而响应已提交、无法回写 403，才堆出 ServletException。
  `SecurityConfig` 显式放行 `/error`（框架错误页，不承载业务数据）；新增
  `SecurityErrorDispatchTest` 断言 INCLUDE 分派不会被 401/403 拦下。
  **验证**：后端全量 **404 条全绿**。运行中的 dev 后端需重启后生效。
- **2026-12-06** 修复 AI 对话切页面即作废 —— 根因：`AgentChatPanel` 的 `onBeforeUnmount`
  主动 `abort()` 并调 `/api/agent/stop`；Java 侧一旦发现 SSE 断开，也会取消 gRPC 上下文并
  用 `runId` 调 agent 的 Stop。对话与流式请求整体迁到应用级 `stores/agentChat.ts`
  （消息 / 会话 / 执行流 / 打字机 / 表单状态 / 偏好），面板只做视图，卸载不再断流；
  登出由 `App.vue` 调 `reset()` 中止并清空，避免换账号看到上一个用户的消息。
  新增 `agentChat.spec.ts` 两条用例（重挂载保留进行中的一轮、只有 reset 才 abort 并清空）。
  **验证**：type-check + 71 条前端测试通过；联合栈实测发消息后立即切到主页，8s 后回答已完整
  生成、`/api/agent/converse` 正常结束、无 `/api/agent/stop`，返回页面消息与回答仍在；
  再发一条并在流式途中切走再回来，显示「正在回复…」与执行流并正常收尾；测试会话已删除。
- **2026-12-06** 修复顶栏「我的消息」角标不同步 —— 用户反馈收到消息后主页角标不显示。
  根因：非聊天页没有 SSE，角标只靠 30s 轮询，且切后台 / 回到前台时没有立即刷新；
  消息页（新标签打开）一挂载就 `refreshUnread()`，于是「个人页有未读、主页角标不动」。
  `badge` store 增加：消息未读每 10s 走轻量 `/api/chat/unread-count` 单独轮询，
  购物车 / 可领券仍 30s 聚合轮询；`visibilitychange` 变可见与窗口 `focus` 时立即刷新一轮。
  新增 `badge.spec.ts` 两条用例（10s 轮询、回前台立即刷新）。**验证**：前端 type-check 通过，
  69 条测试全绿；预览实测一次 `visibilitychange` 同时发出 `/api/badges` 与
  `/api/chat/unread-count`，10s 定时器各轮询；store 置非 0 后顶栏角标正常显示。
  **约定：所有角标只用于计数，不设计任何过期 / 自动清零。**
- **2026-12-06** 客服会话隔离确认 + 删除会话（D54，双仓库）—— 核查确认后端**没有**跨会话记忆：
  检查点 `thread_id = session_id`（会话内多轮共享），消息 / 归属按 `user_id` 过滤，Java 再过滤一次。
  真正问题在前端：`onMounted` 自动恢复旧会话 + 「新会话」状态不跨路由保持 → 新增
  localStorage `its-my-go:agent-session-new:<userId>` 标记，点「新会话」后离开再回来保持空白。
  rag_helper 新增 gRPC `DeleteSession`（additive）：清 `chat_message` / `chat_session` / 检查点，
  `query_runs` 保留；回忆类问题（「我刚才让你推荐什么了」）不再被导购守卫强制检索。
  Java 新增 `DELETE /api/agent/sessions/{sessionId}`（越权 404、流式中 429、agent 失败 500），
  取消该会话 `PENDING_CONFIRM` 动作、删 `agent_sessions`。前端「历史」改为 popover 列表，
  每行删除按钮 + 二次确认，删当前会话后回到新会话。
  **验证**：rag_helper 全量 **286 passed**；`AgentControllerTest` 22 条通过；前端 type-check +
  67 条测试通过；联合栈浏览器实测新会话跨页面重挂载保持空白、删除链路与 404 语义、
  取消删除保留会话；Mongo 删除后消息 / 归属 / 检查点无残留、`query_runs` 保留。
  后端全量 403 条**全绿**（其中 6 条既有失败随下一条的测试库清理与用例修复解决）。
- **2026-12-06** 修复测试库自污染 —— `BadgeControllerTest` / `CartControllerTest` / 下单清车用例的
  `NOT_SUPPORTED` 用例会真实提交数据，污染后续期望空库的断言。`ApiTestBase` 新增
  `cleanCommittedFixtures`：按 订单项 / 支付 → 订单 → 地址 → 购物车 → SKU → 商品 → 分类 →
  用户 的顺序清理，并删分类树缓存与购物车角标 key；三条用例改为 `try/finally`。
  `placeOrderDeductsStockAndClearsCart` 同时改为绕过测试事务（否则等不到 afterCommit，
  测不到「下单清车后角标归零」）。**验证**：清理测试库历史残留后，后端全量 **403 条全绿**；
  重跑全量后测试库商品 / 分类 / 购物车 / 订单 / 地址均无残留。
- **2026-12-05** 领奖收货信息接入地址簿 —— `/user/prizes` 填写/修改收货地址的弹窗
  打开时拉取收货地址簿：首次填写自动带出默认地址（无默认取第一条），可下拉切换，
  仍可手工编辑；提交仍按快照存文本（后端不变）。**验证**：type-check 通过；
  预览实测 testuser 打开弹窗自动预填默认地址「E2E · PCDD」，切换到另一条地址后
  三项全部覆盖。
- **2026-12-05** 本地所有 HTTP 统一走 nginx —— **约定：本地浏览器、脚本、rag_helper 一律访问
  `http://localhost:9090`**，不再直连 5173/8083。`dev-infra` 的 `dev-nginx` 由 `dev:joint`
  自动启动（`--profile proxy`），路由：`/` → Vite（含 HMR WebSocket）、`/api` 与 `/internal` →
  Java（SSE 不缓冲）、`/its-my-go-product-images` 与 `/rag-images` → MinIO；`dev:joint` 注入
  `ITS_MYGO_BASE_URL=http://127.0.0.1:9090`，Vite 的 `/api` 代理也默认指 9090。upstream 端口由
  `dev-infra/.env` 的 `JAVA_PORT` / `VITE_PORT` / `MINIO_PORT` 控制（缺省 8083 / 5173 / 9000），
  后端换端口只改这一处；gRPC 8003 仍内部直连。**验证**：9090 页面 / `/api/health` /
  `/internal/agent/profile`（业务 401）/ 商品图 / Vite HMR 全部正常，5173 经 nginx 的代理也通。
- **2026-12-05** 移除智能推广 —— 删除 `PromotionService` / `PromotionLoginTrigger` /
  `PromotionAgentNotifier` / `promotionExecutor`、登录后推广排期与客服设置里的「智能推广」开关
  （`promotionEnabled`），价格历史（V34）的写入 / 读取一并删除；V33 的推广两列与
  `product_price_history` 表**保留在库中**（不跑迁移、不丢数据，代码不再读写）；
  用户画像 `UserProfileService` 不受影响，继续服务导购。
  **验证**：后端 397 条、前端 67 条全绿；客服设置弹窗实测只剩「联网搜索 / 流式输出」。
- **2026-12-01** 登录页改版 —— `/login` 改为独立无壳路由（`isBareRoute` 收入登录页），
  左侧品牌画报（printer.webp 贴底出血 + 横向渐变粉底 + 标题），右侧表单；
  去掉居中白卡片与下划线页签，改状态标题 + 链接切换；输入框 / 按钮 / 错误态 / 焦点环统一重做；
  移动端收成品牌带 + 单列表单。
- **2026-12-01** 三环境同步 —— 演示 `deploy.sh joint`（8088 + 44 商品 + 客服全 healthy）；
  生产 VM 旧网段失效，netplan 改 DHCP（`10.176.144.106`），离线镜像更新到最新构建、
  Flyway 迁到 v47、`/api/health` 与首页 200。
- **2026-11-30** 数据报表导出（V47 / D52）—— 四类报表（销售 / 商品 / 商户 / 售后）、
  CSV（UTF-8 BOM）+ Excel（EasyExcel）同步导出（≤5000 行）；`ReportProvider` 策略；
  `admin:report:view/export`；后端 410 测试。
- **2026-11-30** README 界面预览更新 —— 重拍首页 / 商品社区 / 订单物流 / 管理端概览，
  新增签到、活动中心、数据报表三张；2000×1061 WebP，合计约 490KB。
- **2026-11-28** 抽奖奖项编辑 / 删除（D46）—— `PUT/DELETE /admin/activities/{id}/prizes/{prizeId}`，
  库存差量同步 Redis 奖池；有中奖记录后奖品类型冻结（400）、奖项不可删（409）。
- **2026-11-28** 抽奖奖品下发（V44 / D42–D45）—— 每人每天 1 次；券自动到账（`source=LOTTERY`）、
  实物领取单 + 后台填运单；`draw_no` + 唯一键防重。
- **2026-11-28** 活动管理接入 RBAC（V43）—— `admin:activity:view/manage`；OPERATOR 默认获得，
  客服 / 财务不给。
- **2026-11-12** 用户画像接入导购与智能推广 —— `GET /internal/agent/profile`（Redis 30 分钟，
  故障回退实时）；推广权重加画像 0.20，冷启动回退旧权重。
- **2026-11-10** 平台政策持久化 + 管理端知识库分库（V39）—— `platform_policy(_section)` 两表 +
  Markdown 解析 / Seeder；`knowledgeBase=policy` 上传转发 Milvus。
- **2026-11-10** 流式执行过程只显示中文动作 —— `Trace` 不再下发工具名 / 参数；前端按子智能体渲染。
- **2026-11-09** 修复历史回放商品卡被跨轮去重 —— 去掉跨消息的 `seenProductIds`。
- **2026-11-09** 商品介绍丰富化 + 卡片跟在完整介绍后 —— rag_helper `_format` 输出 subtitle / description；
  前端标题行不再提前出卡。
- **2026-11-09** 商品卡按推荐文字穿插展示 —— `messageBlocks()` 按引用位置穿插；rag_helper 不再先截 8 张。
- **2026-11-09** 代码质量整改 R5/R1/R2/T5/R3 —— 破 `security ↔ service` / `common ↔ service` 包循环；
  拆 `OrderServiceImpl.doCreate`、`AgentActionServiceImpl`；`statusLabel` 统一；前端接入 Vitest。
- **2026-11-09** 智能下单草稿改规格与旧卡自动替换 —— 订单卡支持规格下拉；新草稿生成后旧卡作废。
- **2026-11-09** 顾客端站内通知铃铛 —— 复用 `notifications`，先接订单已发货 + 售后结果。
- **2026-11-08** 通知点击订单直达（含历史链接）—— `watch(route.query.orderId)`；兼容旧 `?keyword=`。
- **2026-11-08** 催发货改投商家站内通知 —— 不再写 AGENT 聊天消息，改 `URGE_SHIPMENT` 通知。
- **2026-11-08** 消息中心加载骨架与淡入过渡 —— shimmer 骨架 + `TransitionGroup`，reduced-motion 关闭。
- **2026-11-08** 确认不做 RBAC P2.1 与商户运营二期 —— `RBAC_ENABLED` 保持默认 false。
- **2026-11-08** 商品列表删除「规格」「库存」按钮 —— 只留「编辑」，库存调整并入合并弹窗。
- **2026-11-08** 消息改为角色工作台隔离 —— 顾客 / 商家消息分属两个工作台，角标各取各的。
- **2026-11-08** 修复商家双身份消息入口不一致 —— 顶栏按身份分流，两个收件箱都可进。
- **2026-11-08** 商品编辑与规格编辑合并为一个弹窗 —— `SkuEditorPanel` + 双页签单保存。
- **2026-11-08** 数据概览 / 站内通知直达详情 —— query 带主键；聚合卡片改为带 `status` 筛选的列表。
- **2026-11-08** 下单确认后补「待支付」入口 —— 输入框上方待支付提示条，不重新引入操作卡。
- **2026-11-08** 修复 PROMOTION 消息空气泡 —— 前端补类型与渲染；未知类型兜底 `content`。
- **2026-11-08** 交付前 P0 整改 —— 已支付订单不可取消；登录页演示账号移除；商品硬删除加引用保护（409）。
- **2026-11-08** 商品卡「查看详情」改为新标签页 —— 避免聊天面板卸载中断本轮生成。
- **2026-11-08** 底部操作卡队列 —— 只渲染 `PENDING_CONFIRM` / `EXECUTING`，一次一张。
- **2026-11-08** 已取消的下单卡可「重新下单」—— `reprepare` 从原 payload 重建新草稿（actionNo 不同）。
- **2026-11-08** 取消待确认卡片有明确反馈 —— 二次确认 + 明确 toast。
- **2026-11-08** 下单确认卡支持修改地址 / 数量 —— `PUT .../order-draft` 复用 `buildOrderDraft` 重新计价。
- **2026-11-08** 流式最终回答「打字机」展示 —— `final` 后 16ms 逐字，中断即停。
- **2026-11-08** 商品卡下单防重 —— `prepareOrder` 幂等，相同 payload 复用未过期待确认草稿。
- **2026-11-08** 商品归档与自动清理（V37）—— 下架 180 天归档、归档 30 天且无引用才物理清理；
  默认 `PRODUCT_CLEANUP_ENABLED=false` + dry-run。
- **2026-11-08** 权限管理 P1/P2 基础（V36）—— 四表 + 28 权限码 + 4 子角色；开关默认 false。
- **2026-11-08** 管理端发货权限收敛到平台自营店（D25）—— 非 `merchant_id=1` 订单管理端不能发货。
- **2026-11-08** 商家端 / 管理端站内通知栏（V35）—— `notifications`，`(user_id, biz_key)` 幂等。
- **2026-11-07** 客服设置 + 真流式输出（V33）—— 推广 / 联网 / 流式偏好写进 `ConverseRequest`；delta 流式。
- **2026-11-07** 智能推广（V34）—— 价格历史 + 打分（降价 0.45 / 相似 0.25 / 销量 0.20 / 评分 0.10）；
  每天 1 条、登录后随机延迟。
- **2026-11-07** 个人消费报告 —— `ReportMapper` 聚合；顾客接口 + 内部接口 + 聊天摘要。
- **2026-11-07** 消息 SSE 连接策略 —— 6 个标签占满连接池；离开聊天页 `release()`，单连接复用。
- **2026-11-07** 支付后自动发订单确认卡 + 发货前可改收货地址 —— `ORDER_CONFIRM` 卡片；
  `POST /orders/{id}/address` 仅 `PAID`。
- **2026-11-07** 支付成功通知商家发货 —— `afterCommit` 写 SYSTEM 消息；失败只 WARN，不影响支付。
- **2026-11-07** 开发 / 演示联合启动入口收归 ItsMyGo —— `deploy.sh joint*` / `npm run dev:joint`。
- **2026-11-06** 知识缺口管理端接入 —— `/api/admin/knowledge-gaps` 代理 rag_helper；限流 + 审计。
- **2026-11-06** 新标签页策略回补 —— 旁支新开、主流程同页（8 处 `_blank`）。
- **2026-11-06** 生产上线 M31 —— 重建镜像 → scp → `docker load` → 离线包 compose up。
- **2026-11-06** 下单异步补账（M31 / D1，V32）—— `CREATING` 占位 + MQ 补账 + 扫描兜底；
  `async=false` 退回同步链路。
- **2026-11-05 晚** 补齐根目录 npm 脚本 —— `dev` / `build` / `test` / `type-check` 转发。
- **2026-11-05 晚** 增加 npm 部署入口 —— 根 `package.json` + `scripts/npm-deploy.mjs`。
- **2026-11-05 晚** 前端站内导航不再新开标签页 —— 删 17 处站内 `_blank`。
- **2026-11-05 晚** 生产 VM 重建镜像并上线（售后 M30）—— 关开发容器 → 构建 → 上线。
- **2026-11-05** 售后 M30（V31）—— 售后单 / 退货退款 / 部分退款 / 超时自动处理 / 平台介入。
- **2026-11-05** 文档结构归并 —— 需求 / 架构 / 实现 / 状态四层，删 `decisions-ecommerce.md`。
- **2026-11-05** 客服召回图片同源化 —— `sameOriginImage()` 把 9000 绝对 URL 重写为同源。
- **2026-11-05** 前端静态资源缓存策略 —— `index.html` no-cache，`/assets/` 一年 immutable。
- **2026-11-05** 补齐 44 个商品详情文案 —— 新增 `sql/seed-product-details.sql`。
- **2026-11-05** 补齐历史订单缩略图 —— `fillMissingProductImages` 只对空图兜底。
- **2026-11-05** 图片地址同源化 + VM 固定 IP —— `public-endpoint` 默认 `/`；Nginx / Vite 反代 MinIO。
- **2026-11-05** 修复顾客端整页缩窄 —— `.page { width: 100% }`。
- **2026-11-03** 平台政策页 —— `docs/policies/` 四份 md，前端 `?raw` 导入。
- **2026-11-02** 首次压力测试 —— 读接口 2600–3500 QPS、并发不超卖、支付幂等（基线见 §4.8）。
- **2026-11-02** 合并 RabbitMQ compose 文件 —— 删重复的 `docker-compose.rabbitmq.yml`。
- **2026-10-27** 商品评价 + 问大家（V30）—— 两个 Tab；星级分布；问答不计评分。
- **2026-10-27** 订单详情补商品详情入口 —— 商品行链接 `/product/:id`。
- **2026-10-27** 修复品牌专区图片从 VM 访问不显示 —— `BrandView.logoUrl` 由后端拼。
- **2026-10-26** 智能体评测管理端 —— Java 代理 8002，不新增 gRPC RPC。
- **2026-10-25** Docker 一键部署与联合启动 —— 两个 Dockerfile + nginx + compose + `deploy.sh/ps1`。
- **2026-10-25** 商户经营看板（M25）—— `/api/merchant/stats` 所有 SQL 强制 `merchant_id`。
- **2026-10-25** 管理员治理（M24，V29）—— bootstrap 仅空库创建；邀请 token 只存 SHA-256。
- **2026-10-25** 密码强度策略 —— 新密码 8–64 位且含字母和数字。
- **2026-10-25** 管理端知识库导入（M22）—— HTTP 代理 8001，不新增 RPC。
- **2026-10-25** AI 下单成功回复 —— 下单成功后发 `order-confirmed` 内部事件。
- **2026-10-25** 智能体执行条固定宽度 —— `flex: none; width: calc(100% - 34px)`。
- **2026-10-24** 商户经营与商品运营（M19，V26）—— 批量聚合防 N+1；低库存以 SKU 为准；批量上下架。
- **2026-10-24** 用户管理与操作审计（M18，V25）—— 最后管理员 `FOR UPDATE`；审计切面在 Controller 层。
- **2026-10-24** 日志与 traceId 体系 —— logback + `RequestIdFilter`；prod 输出 JSON。
- **2026-10-23** 催退款（M8 二期）—— 与催发货同骨架，事件名 / 锁前缀 / 文案各自独立。
- **2026-10-23** 超时关单由 RocketMQ 迁移到 RabbitMQ —— 队列 TTL + 死信；扫描兜底保留。
- **2026-10-23** 商品种子数据改为 rag_helper 手册型号 —— 44 商品 / 48 SKU。
- **2026-10-22** RocketMQ 超时关单（M17，已被 RabbitMQ 取代）—— 相关依赖与 compose 已删除。
- **2026-10-22** 订单与售后增强（M16，V24）—— 管理端订单筛选 / CSV；退款原因与时间字段。
- **2026-10-22** 管理后台数据概览（M15）—— `/api/admin/dashboard`。
- **2026-10-22** 订单状态文案改为待发货 / 待收货 —— 枚举与存储值不变，无需迁移。
- **2026-10-22** M8 催发货 —— prepare → confirm → agent 执行图 → Java 校验后发送。
- **2026-10-22** 子智能体改名 order-query → order-service。
- **2026-10-21** M7.6 商家 / 平台发货地址（V23）—— `ship_*` 字段；未定位回退虚拟转运中心。
- **2026-10-21** M7.5 虚拟物流（V22）—— `shipments`；ETA = 送达；订单详情加时间线与地图。
- **2026-10-21** M11–M13 AI 导购与商品卡 —— 搜索增强 + 语义检索 + 商品卡持久化。
- **2026-10-21** 动作卡片状态不随订单更新 —— `list` 时回查订单覆盖 `result`。
- **2026-10-21** 修复长执行流撑出聊天面板 —— `minmax(0, 1fr)` + 链路 `min-width: 0`。
- **2026-10-21** M9/M10 智能下单与退款申请（V21）—— `agent_actions` 状态机；用户确认才执行。
- **2026-10-21** M7 真实订单查询接通 —— 选 A：agent 回调 Java 内部接口。
- **2026-10-20** 客服执行流与图片展示修复 —— `max-height` + `overflow-wrap: anywhere`；图片自适应网格。
- **2026-10-20** 执行流折叠展示 + 历史执行流 —— `HistoryMessage` 增加 `trace`。
- **2026-10-20** 多用户客服会话治理（双仓库）—— 按 `user_id` / session owner 双侧隔离。
- **2026-10-20** M6 接入客服智能体「买小购」—— gRPC + SSE。
- **2026-10-20** 客服智能体更名「买小购」（原名掌柜智库）。
- **2026-10-20** 后端 API 接口文档 —— 新增 `docs/api.md`。
- **2026-10-20** 客服智能体前端占位卡片。
- **2026-10-20** 顶栏动态角标 —— badge store，30s 轮询，后台标签跳过。
- **2026-10-20** 平台管理员接管平台自营店消息 —— `/api/admin/chat/**` 只暴露 `merchant_id=1`。
- **2026-10-19** 在线聊天与私信留言（V19）—— 会话 / 消息 / SSE / 未读 / 已读。
- **2026-10-19** 领券中心移到顶栏主导航（匿名可进）。
- **2026-10-19** 商家 Logo 改为上传 —— `POST /api/merchant-apply/logo`。
- **2026-10-19** 多商户平台改造（V16–V18）—— 商家入驻、商品归属店铺、按店拆单、商家后台、平台监管。
- **2026-10-19** 顾客端订单操作入口 —— 取消 / 确认收货 / 申请退款。
- **2026-10-18** 用户中心后续（V13–V15）—— 收藏 / 足迹 / 评价 / 满减券。
- **2026-10-18** 管理端前端完成 —— `/admin` 独立外壳。
- **2026-10-18** 手机号校验按主流口径 —— `^1[3-9]\d{9}$`。
- **2026-10-18** 地址表单省市区级联 —— 本地 `china-area.json`，不引 npm 包。
- **2026-10-18** 用户中心骨架（V12）—— 订单 / 地址 / 资料 / 改密 / 头像。
- **2026-10-18** 购物车页，结算接上购物车来源。
- **2026-10-16** 首页几处打磨 —— 三栏首屏、搜索接 URL、滚动加载。
- **2026-10-16** 商品 SKU 多规格（V9–V11）—— 每组合独立价格与库存。
- **2026-10-16** 测试改用独立的库和 Redis db。
- **2026-10-16** 立即购买 + 结算页 + 订单详情。
- **2026-10-16** M5 前端续 —— 商品详情页 + 登录注册。
- **2026-10-16** M5 前端起步 —— 工程骨架 + 商品列表页。
- **2026-10-16** M4 支付与售后（V8）—— `payments` + 退款状态。
- **2026-10-15** 配上 GitHub Actions CI。
- **2026-10-15** 接口限流 —— `@RateLimit` + AOP + Redis 固定窗口。
- **2026-10-15** 防重复提交（下单幂等）—— 一次性提交令牌，`DEL` 原子消费。
- **2026-10-15** 库存拆独立接口 + 布隆过滤器可重建。
- **2026-10-15** 加 Cache-Aside 缓存（商品详情 + 分类树）。
- **2026-10-15** 补缓存穿透与雪崩防护。
- **2026-10-15** 补缓存击穿防护（M3 收尾）。
- **2026-10-15** M3 购物车与下单（V6–V7）。
- **2026-10-13** Service 层改为接口 + 实现类。
- **2026-10-13** M2 商品与分类（V3–V5）。
- **2026-10-12** M1 账号体系完成。
- **2026-10-12** M0 骨架完成。
- **2026-10-12** 立项与准备 —— 阿里云 Maven 镜像、JDK 17、GitHub 仓库、需求与选型。
