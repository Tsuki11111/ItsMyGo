# HANDOFF · 一次买够（ItsMyGo）

> **读者**：下一个接手本项目的 Claude 会话
> **性质**：本项目**状态层的权威源** —— 做到哪、下一步做什么、踩过哪些坑。
> **文档已按四层归并**（2026-11-05）：需求与范围在 [docs/requirements.md](docs/requirements.md)，
> 选型与架构、契约概览在 [docs/architecture.md](docs/architecture.md)（决策记录在其 §6），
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
   接口契约概览、关键取舍、决策记录 D1–D26、跨仓库协作流程。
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

**交易闭环、多商户、AI 客服、运营后台、平台政策、压测、售后、下单异步补账、三端站内通知、购物车角标缓存、活动中心与抽奖、抽奖奖品下发、签到系统、数据报表导出、Docker 部署均已完成（2026-11-30）。**
后端自动化测试 **410 条**（本地；CI 跳过 4 条依赖 MinIO 的用例），前端 Vitest **64 条**。数据库 schema 到 **v47**。

**待办/注意**：RBAC P2.1（邀请管理员选子角色）与商户与商品运营二期已确认**不做**；
因此 `RBAC_ENABLED` 保持默认 **false**（开启后新管理员无角色行会等同超管）。
商品归档清理默认关闭 + dry-run，需先在本地/演示确认报告后再打开 `PRODUCT_CLEANUP_ENABLED`。

- **活动中心与抽奖（2026-11-27，V40–V42 / D38–D41；奖品下发 2026-11-28，V44 / D42–D45；
  奖项编辑 / 删除 2026-11-28，D46）**：
  活动主表 `activities` 支持 `type / description / primary_color / cover_image`，
  抽奖是 `type=LOTTERY` 的一种活动；顾客端活动中心 `/activities` 卡片展示全部活动
  （封面 + 主色调 + 状态 + 起止日期），抽奖详情 `/lottery/:activityId` 使用转盘；
  抽奖资格为**每人每天 1 次**（活动期内可多天参与）。奖品分两类：券类中奖自动发到
  「我的优惠券」（可与领券中心的同款券并存），实物中奖生成领取单，用户在「我的奖品」
  填收货地址、管理端在中奖记录里填运单号发货；中奖后发站内通知。
  管理端 `/admin/activities` 支持活动 CRUD、结束恢复、奖项配置（实物图 + 权重 +
  奖品类型 / 券模板，奖项可编辑 / 删除）、中奖记录与实物发货。多个抽奖活动各自独立；旧 `/api/lottery/active`、
  `/api/admin/lottery/activities/**` 已删除。活动管理页已接 RBAC 权限码（V43：
  `admin:activity:view` / `admin:activity:manage`），运营子角色默认可管理活动。
  首页轮播在静态运营图之后展示**进行中**的活动（2026-11-30），点击进入抽奖页；
  未开始 / 已结束不上首页，活动接口失败只保留静态图。
  活动支持**无限期**（2026-11-30，V45 / D47）：`end_at` 可空，管理端表单勾选「无限期」即可，
  活动中心显示「长期有效」，抽奖页不显示结束倒计时；奖池 Redis TTL 用固定上限 365 天。
- **签到系统与招财树宝箱（2026-11-30，V46 / D48–D51）**：顶栏「签到有礼」入口（`/checkin`），
  每天签到攒能量（工作日 +10 / 周末 +20，按自然月重置，本月已签日期存 Redis Bitmap
  `its-my-go:checkin:{yyyyMM}:{userId}`，MySQL `checkin_records` 是事实源、位图可重建）；
  招财树挂 5 档宝箱（默认 50 / 100 / 150 / 200 / 300 能量，全局配置见管理端「签到宝箱」），
  摇下宝箱开奖，奖励为优惠券（含新增的**折扣券** `RATE`，如 7 折）或**额外抽奖次数**
  （`user_lottery_chances`，所有抽奖活动通用、长期有效，抽奖记录 `draw_no` 递增）。
  V46 预置 4 张内部券（`visible=0`，领券中心不展示且不能直接领取）与默认宝箱奖励；
  新增权限码 `admin:checkin:view` / `admin:checkin:manage`。
- **数据报表导出（2026-11-30，V47 / D52）**：平台管理端与商家后台新增独立「数据报表」页，
  四类只读汇总——销售汇总（按日）、商品销售（按 SKU）、商户经营汇总（仅平台）、
  售后汇总（按日 / 按店铺）；支持日期区间（≤366 天）与店铺筛选，预览前 200 行，
  同步导出 CSV（UTF-8 BOM）或 Excel（EasyExcel，.xlsx），单次上限 5000 行。
  后端走 `ReportService` + `ReportProvider` 策略 + `ReportExporter`，统一端点
  `/api/admin/reports/**` 与 `/api/merchant/reports/**`；商家身份与数据范围只取登录态，
  传了 `merchantId` 也忽略。V47 新增 `admin:report:view` / `admin:report:export`
  （SUPER_ADMIN / OPERATOR / FINANCE，客服不给）与 4 个查询索引。
- **购物车角标缓存（2026-11-27，D37）**：新增 `GET /api/cart/count`，Redis Hash
  计数缓存（`its-my-go:cart:count:{userId}`，TTL 5 分钟 ±20%），顶栏 30 秒轮询不再
  每用户每分钟查 4 条 SQL；加购 / 改数量 / 删除 / 下单补账后失效；购物车页与下单
  仍实时查 MySQL。Redis 故障自动降级直查数据库。
- **交易**：商品 / SKU、购物车、按店拆单、支付、发货、收货、取消、超时关单、退款；
  库存与优惠券回滚。
- **下单异步补账（M31 / D1）**：同步段只落占位订单（`CREATING`）+ 明细 + Redis 预扣，
  事务提交后发 MQ；异步补 DB 扣库存 / 占券 / 清购物车 / 转待支付，失败转 `CREATE_FAILED`
  并回补 Redis/券；扫描兜底重投；`async=false` 可退回旧同步链路。
- **售后（M30）**：独立售后单 —— 仅退款 / 退货退款、按订单项部分退款（优惠等比分摊）、
  原因字典、凭证图、商家 48h 超时自动同意 / 退货 7 天自动确认、平台介入、三端页面与时间线；
  旧整单退款接口保留并存。
- **商品社区**：买家确认收货后可评分评价（5→1 星分布、星级筛选）；「问大家」
  所有登录用户可提问，买过的人可回答，问答不计入评分。
- **AI 客服「买小购」**：Java → gRPC → agent，SSE 回传答案 / 执行流 / 商品卡；
  查订单物流、导购、下单退款草稿（下单草稿可在卡片内改规格）、催发货 / 退款、
  知识库导入、**管理端智能体评测**。
- **后台**：管理端数据概览、订单筛选 / CSV、用户审计、商户商品运营、品牌 / 缩略图、
  管理员邀请审批；商家端经营看板。
- **站内通知（2026-11-08，2026-11-09 扩顾客端）**：商家端 / 平台管理端 / 顾客端顶栏铃铛
  （未读角标 + 下拉最近 20 条 + 已读）；事件：新订单待发货、订单已发货（顾客）、新售后申请、
  售后处理结果（商家 + 顾客）、商家入驻待审核、智能体评测完成；30s 可见轮询，不新增常驻 SSE（D24）。
- **代码质量整改（2026-11-09）**：R5 破 `security ↔ service` / `common ↔ service` 包循环；
  R1 拆 `OrderServiceImpl.doCreate`；R2 拆 `AgentActionServiceImpl` 为 Support / 下单草稿 /
  退款 / 催办四个协作者；R3 订单状态中文名统一由后端 `statusLabel` 提供；T5 接入 Vitest，
  首批 11 条前端测试。行为不变，后端 357 条 / 前端 11 条全绿。
- **权限管理（2026-11-08，P1/P2 基础）**：V36 角色/权限/角色权限/管理员角色四表 + 28 个权限码 +
  4 个管理员子角色；`@EnableMethodSecurity` + 管理端 `@PreAuthorize` + 403；
  前端权限 store / 菜单过滤 / 订单操作按钮；`itsmygo.rbac.enabled` 默认 **false**（兼容旧行为）；
  **邀请管理员时选角色（P2.1）已确认不做**，因此开关保持关闭，不作为交付启用项。
- **商品归档/清理（2026-11-08，V37）**：下架满 180 天自动归档（`products.archived_at`，可恢复）；
  归档满 30 天且无订单/售后/评价/问答/收藏/足迹引用才物理清理；默认
  `PRODUCT_CLEANUP_ENABLED=false` + dry-run，先出报告；手动预演
  `POST /api/admin/products/cleanup?dryRun=true`。
- **环境分层（2026-11-07 定）**：**开发** = `dev-infra/`（只起中间件）+ 本机应用
  （Vite 5173 / 后端 8080 / rag_helper venv）；**演示** = `./deploy.sh` 本地 Docker 全栈
  （根 `docker-compose.yml`，8088）；**生产** = 内网 VM 离线包（同款根 compose +
  `docker-compose.offline.yml` + 预构建镜像 + `prod` profile）。三者数据/端口互相隔离，
  **不能同时起**。缺口见 [docs/deployment.md](docs/deployment.md)。
  2026-11-05 晚重建镜像上线 M30；2026-11-06 M31 已上线生产（Flyway v32 + 真实 MQ 验收通过）。
- **体验与合规**：品牌专区 / 缩略图、四份平台政策（协议 / 隐私 / 售后 / 商家规范）、
  2026-11-02 首次压测（读接口 2600–3500 QPS、并发不超卖、支付幂等）、
  2026-11-05 图片地址同源化（换 IP 不再裂图）。

**下一步**：无强制开发项；可选售后 P3（AI 客服查售后 / 代申请）或 M14 导购增强。
**已确认不做（2026-11-08，用户决定）**：商户与商品运营二期（商品审核 / 券运营 / 对账）、RBAC P2.1。
**详细历史见 §6；已知坑见 §5；环境与约定见 §4；部署细节见
[docs/deployment.md](docs/deployment.md)。**

---

## 2. 下一步与已确认不做

**已确认不做（2026-11-08，用户决定）**：

1. **RBAC P2.1**：邀请管理员时选择子角色 —— 不做；`RBAC_ENABLED` 保持默认 **false**，
   避免新管理员无角色行被当成 SUPER_ADMIN。
2. **商户与商品运营二期**：商品审核、券运营分析、商户维度对账 / 导出 —— 不做。

**剩余可选（按需，不承诺）**：

- **售后 P3**：AI 客服查售后进度 / 代申请售后（跨仓库契约）；
  以及把旧整单退款接口统一下线（两者并存的技术债，见 architecture §7）。
- **M14 导购增强**（商品对比 / 加购）。
- **技术债**：CI 里 MinIO 镜像拉不到（`SKIP_MINIO_TESTS` 跳过 4 条）、订单号冲突重试、
  连接池默认值；V44 之前的历史中奖记录奖品类型迁移时统一默认 `PHYSICAL`、
  也没有对应的 `lottery_prize_claims` 领取单（演示库里名为「xx 券」的旧奖品会显示为实物、
  无地址入口）——历史数据无法判定形态，可在活动管理里编辑奖品改回券类型，或忽略。
  签到：宝箱档位固定 5 档（管理端只能改门槛 / 启停 / 奖励，不能增删档位）；
  券类奖励数量固定 1 张（想要多张券请配置不同券模板）；签到 / 能量按服务器本地时区计算；
  签到页动画与开箱交互没有自动化测试，靠实际浏览器验证。
  前端巨型组件待拆分（2026-11-30 审计）：AgentChatPanel 1564 行、admin/AgentEval 1252、
  ProductCommunity 844、ProductDetail 814、ProductList 794、OrderDetail 752、admin/Knowledge 742、
  Lottery 710 —— 改动这些文件时优先抽子组件，不要再往里加逻辑；商家后台 8 个页面没有测试账号，
  审计未覆盖。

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

### 3.1 包结构（单模块 Maven）

```
src/main/java/com/tsuk1/itsmygo/
├── ItsMyGoApplication.java      # @SpringBootApplication + @MapperScan("com.tsuk1.itsmygo.mapper")
├── common/                      # Result / ResultCode / Roles + 子包：
│   ├── exception/               # BizException / GlobalExceptionHandler
│   ├── ratelimit/               # @RateLimit + AOP + Redis 固定窗口
│   ├── audit/                   # @AdminAudit + 切面（管理端审计）
│   ├── agent/                   # gRPC 客户端、票据、评测 / 知识库导入代理
│   ├── chat/ · order/ · admin/  # 各模块复用的辅助类型
│   └── logging/                 # RequestIdFilter（traceId）
├── config/                      # SecurityConfig / MyBatisPlusConfig / MinioConfig /
│                                # AgentExecutorConfig / OrderTimeoutRabbitConfig
├── security/                    # CurrentUser(id+username+role+merchantId) / JwtService /
│                                # JwtAuthenticationFilter / AuthIdentityService
├── controller/  46 个           # 按端分组，见下表
├── service/     27 个接口
│   └── impl/                    # 实现：…ServiceImpl（@Service 标在这层，Controller 注入接口）
├── mapper/      32 个           # MyBatis-Plus BaseMapper + 少数自定义聚合 Mapper
├── entity/      35 个           # 实体 + 枚举（OrderStatus / ShipmentStatus / AgentActionType…）
└── dto/                         # 请求响应体；子包 agent/ eval/ knowledge/
```

**controller 分组**（46 个）：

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
role / merchantId 由 `AuthIdentityService` 按数据库实时推导（60 秒缓存 + 变更 evict），
所以商家被禁用后旧 token 立即失效 —— 见 §5.24 ①。

**代码约定**：

- Controller 只做参数接收与响应包装，业务判断一律在 Service
- 取当前用户统一用 `@AuthenticationPrincipal CurrentUser user`，
  **不要**自己去读 `SecurityContextHolder`
- **越权校验只在 Service 里做**（例：`AddressService.requireOwned`）；
  别人的数据一律当「不存在」返回 **404，不用 403** —— 403 等于告诉调用方
  「这条数据存在，只是不属于你」

### 3.2 配置与凭据

- 配置文件是 `src/main/resources/application.yml` —— **原来的 `application.properties` 已删除**
- 凭据放项目根目录的 **`.env`**，由 `application.yml` 的
  `spring.config.import: optional:file:.env[.properties]` 引入
- 前端 Vite 也读同一个 `.env`：`vite.config.ts` 的 `envDir` 指向仓库根目录，
  `envPrefix` 限定 `VITE_`，后端密钥不会被注入浏览器
- `.env` 已被 `.gitignore` 排除；仓库里只留 `.env.example`
- 变量名：`DB_USERNAME`、`DB_PASSWORD`

### 3.3 数据库

- 开发库 `its_mygo`、测试库 `its_mygo_test`（都在共用的 `mysql` 容器里，为什么要分开见 §5.20）
- 迁移脚本在 `src/main/resources/db/migration/`，**当前 schema 版本 v44**
  （V1–V44 连续、无缺号；V39 平台政策、V40–V42 活动中心与抽奖、V43 活动权限码、
  V44 抽奖奖品下发）
- 已建表：`merchants`（V16，默认商户 id=1 平台自营；**V23 加发货地址
  `ship_province/city/district/address/lng/lat`**）、`users`（V1，V3 加 `role`，
  V12 加 `avatar`，**V16 加 `merchant_id`**，V25 加 `idx_user_role_status`）、
  `addresses`（V2）、`categories`（V4）、
  `products`（V5，V9 加 `has_specs`，**V17 加 `merchant_id`**，**V27 加 `brand`**，
  **V28 加 `thumb_image`**）、
  `cart_items`（V6，V10 改成按 SKU 唯一）、`orders` / `order_items`（V7，V8 加
  `status_before_refund`，V11 加 `sku_id` / `spec_text`，V15 加优惠快照字段，
  **V17 给 orders 加 `merchant_id`**，**V24 加 `refund_reason` / `refund_applied_at` /
  `refund_handled_at`**）、`payments`（V8）、
  `product_specs` / `product_spec_values` / `product_skus`（V9，**V28 给 skus 加
  `thumb_image`**）、
  `user_favorites` / `user_footprints`（V13）、`reviews`（V14，**V17 加 `merchant_id`**）、
  `coupons` / `user_coupons`（V15，**V18 加可空 `merchant_id`**）、
  `conversations` / `messages`（**V19，在线聊天**）、
  `agent_sessions`（**V20，买小购会话归属**）、`agent_actions`（**V21，待确认动作**）、
  `shipments`（**V22，虚拟物流运单**：一单一运单 `uk_order_id`，`eta` 到点即
  `DELIVERED`）、`admin_audit_logs`（**V25，管理端操作审计，只追加**）、
  `admin_invitations`（**V29，管理员邀请；只存 token 的 SHA-256**）、
  `product_questions` / `product_answers`（**V30，问大家；与 `reviews` 分开，不计评分**）
  （另有 Flyway 自建的 `flyway_schema_history`，是迁移记录表，**不要动**）
- **V26 加的是索引、不在业务字段上**：`orders(merchant_id, paid_at)`、
  `orders(merchant_id, created_at)`、`product_skus(status, stock)`，服务商户经营统计
  与低库存筛选；V27 另加 `products(brand, status)`
- **V9 给存量商品回填了默认 SKU**（无规格的那条），老数据不用手工处理；
  但**新直插 `products` 的地方（手工 SQL、导入脚本）必须自己补 SKU** —— 见 §5.21
- **迁移脚本只增不改**：已执行过的脚本再改内容会让 Flyway 校验失败
- **容器时区已设为 +08:00**（见 §5.14），与开发机一致

---

### 3.4 前端结构

```
frontend/
├── vite.config.ts          # /api 代理到 8080；端口读 `PORT` 环境变量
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

**页面结构**（`views/ProductList.vue`）：首屏是「左品类栏 + 右轮播」两栏
（`grid` 190px + 1fr，高 428px），下面才是商品网格。

- 品类栏 9 项（全部 + 8 个分类），图标按**分类名映射**（`ICONS` 表，匹配不上用 `Box` 兜底）。
  那个 428px 是量出来的：内容 `scrollHeight` 375 + 头部，少了就出滚动条
- 轮播用 `el-carousel`，**它的 `height` 参数只认具体像素**，传 `100%` 会塌成空白 ——
  得用 `:deep(.el-carousel__container) { height: 100% }` 撑满
- 窄屏（≤820px）时品类栏收成横向滚动条

**商品详情页**（`views/ProductDetail.vue`）：左图右信息两栏（`grid` 420px + 1fr），
下面接「商品详情」「商品评价 / 问大家」「同类商品」区块；评价与问答由
`ProductCommunity.vue` 统一渲染。

- **规格选择栏**：把 `product.specs` 渲染成按钮组，选中的组合按**规范化后的 `specValueIds`**
  匹配到对应 SKU（规则必须和后端生成这个键时一致，都是按数值升序拼）——
  匹配上就把价格、库存、图片换成那一款的。无规格商品只有一条默认 SKU，直接用它
- 库存已经在详情的 `skus[]` 里（后端读时换成了实时值），不用另外拉；
  `GET /api/products/{id}/stock` 留给「加购失败后刷新」用，它同时返回每个 SKU 的余量
- 同类商品：后端只有分页接口，所以取同分类 8 条后**在内存里**排掉自己、留前 4 条

**登录页**（`views/Login.vue`）：登录 / 注册同页签切换，共用一套校验规则
（约束照抄后端 `RegisterRequest`）。登录成功按 `?redirect=` 回跳，
从「加购」跳过来的能直接回到那件商品。页脚写着演示账号，**真上线要拿掉**。

**购物车页**（`views/Cart.vue`）：勾选 / 改数量 / 移除 / 去结算。
失效行（下架、库存不够、规格被删）照常显示但选不了，并写明原因。
后端每个写操作都返回整份购物车，前端直接换状态。

**结算页**（`views/Checkout.vue`）：选收货地址（页内就能新增）+ 商品清单 + 提交订单。
**两种来源共用这一个页面**：带 `?productId=X&skuId=Y&quantity=N` 就是「立即购买」，
不带就是从购物车结算（提交时不传 `items`，后端按勾选行下单）。
**提交令牌在进页面时就领好**，提交时复用同一个 —— 提交时才领的话连点两次会各领一个，
防重复提交就形同虚设。

**订单详情页**（`views/OrderDetail.vue`）：下单后的落点，待支付时能直接付款。

**用户中心**（`views/user/`）：`/user` 是嵌套路由，外壳 `UserCenter.vue` 是「左侧资料卡 + 菜单 +
`<router-view>`」，子页有 订单 / 地址 / 资料 / 改密。路由守卫在 `router/index.ts` 里按
`meta.requiresAuth` 拦，未登录跳登录并带 `redirect`。
订单页六个 Tab 其实是一个列表按状态筛（状态映射见 implementation §4.10）；
地址表单已抽成 `components/AddressFormDialog.vue`，结算页共用同一份。

### 3.5 会话内表单协议（refund_reason，2026-11-07）

**改了什么**：
- `src/main/proto/agent.proto` 从 `rag_helper` **原样复制**（SHA256 一致），生成
  `FormRequest / FormField / FormOption / FormResult`；不改字段、不改 rag_helper。
- 后端：`AgentEventMapper` 的 `final` 增加 `forms[]`（camelCase）；`GetHistory` 映射
  `forms`；`AgentConverseRequest.formResult` 经 `AgentChatServiceImpl` 组装成 gRPC
  `ConverseRequest.form_result` 透传（老客户端不传为 null）。
- 退款原因：`AgentRefundDraftRequest` 加 `reason`（≤200 字），
  `/internal/agent/actions/refund` 透传；草稿 `summary.refundReason`；
  确认退款时用草稿 reason 构造 `RefundRequest`，落订单 `refund_reason`。
  同一订单待确认草稿复用；本次带新 reason 时以最新一次为准。
- 前端：`AgentFormCard.vue`（select / text / number / date + 必填校验），
  流式 `final.forms` 可提交（带 `formResult` 发起下一轮，本轮置灰）；
  `GetHistory` 的 forms 只读并提示「仅展示」；退款动作卡片显示退款原因。
- **无数据库迁移**：历史 forms 只是 gRPC 透传，不落 Java 表。

**评审增量（2026-11-07，评审稿 §9 三项）**：
- **一次性消费**：转发 `formResult` 前 Redis `SETNX its-my-go:agent:form:{userId}:{formId}`，
  TTL 固定 660 秒；失败直接 SSE `error`（`FORM_ALREADY_SUBMITTED`）、不调 agent。
  `history` 的旧表单不消费。**Redis 故障降级放行**（记 WARN 后照常转发），
  不带 TTL 之外的任何状态，符合「Redis key 必须带 TTL」的硬约束。
- **退款原因选项由 Java 补全**：final 转发时对 `refund_reason` 且 `options` 为空的
  `reason` 字段用 `AfterSaleService.reasons()` 填充（value/label 都用中文展示名）；
  提交时按同一份字典校验，非法回 `FORM_INVALID`、不转发。
- **address_edit**：新增内部工具 `POST /internal/agent/actions/address`
  （票据鉴权），复用 `PUT /api/addresses/{id}` 的 service（越权 404），
  返回 `summary.address = {id, receiver, address}`；`isDefault` 不传，保留原默认标记。
  前端 `AgentFormCard.vue` 的 text 分支已通用，6 个字段直接可渲染/提交。
- **未做**：`address_edit` 的「默认地址预填」——前端没有地址 store（只有
  `api/address.ts` 的薄封装），按约定跳过，不额外引入取数副作用。

**验证**：
- `.\mvnw.cmd test` 全量 **288 条：287 通过、1 条失败** ——
  `AdminUserControllerTest.cannotDisableLastActiveAdmin`，原因是测试库 `its_mygo_test`
  启动时已有 1 个活跃 ADMIN（日志「库中已有 1 个活跃管理员，跳过 bootstrap」），
  该用例假设库里没有其他活跃管理员，**与本次改动无关**；单独重跑同样失败，
  清理测试库多余管理员后可恢复。
- 本次新增/更新的定向用例（21 条，全绿）：`AgentFormGuardTest`（SETNX 首次 /
  已提交 / Redis 故障降级）、`AgentControllerTest`（final 选项补全、
  重复提交 `FORM_ALREADY_SUBMITTED`、非法原因 `FORM_INVALID` 且不调 agent）、
  `AgentToolControllerTest`（`/actions/address` 正常更新保留默认标记 / 越权 404 /
  参数非法 400 / 无票据 401）。
- `AgentEventMapperTest`（final.forms 映射）、`AgentControllerTest`（formResult 透传、
  老客户端 null、history.forms 映射）、`AgentActionControllerTest`（reason 落草稿 /
  最新值覆盖 / 确认后写订单）继续通过；
- 前端 `npm run build`（vue-tsc + vite）EXITCODE=0。

**遗留**：
- 与真实 rag_helper 8003 的表单联调未在本仓库内做（单测 mock gRPC）；依赖那边
  `final.forms` / `form_result` 已上线（rag_helper `forms.py` 已按
  `/internal/agent/actions/address` 与 `summary.address` 对接）。
- 历史表单只读是前端约定（GetHistory 不带「是否已提交」状态），因此统一提示「仅展示」。
- 表单 `meta` 前端不渲染；回传只带 `formId + values`，由 agent 侧按 `form_type + meta`
  拼工具参数。
- `address_edit` 的默认地址预填未做（前端暂无地址 store），需要时再单独加。

---

## 4. 环境与约定（已就绪，勿重复劳动）

### 4.0.0 ⛔ 铁律：开发 / 演示 / 生产环境只能同时启动一个（2026-11-07 用户定）

三个环境**不允许并行运行**，切换前必须先停掉当前环境：

| 环境 | 启动方式 | 停止方式 |
|---|---|---|
| **开发** | `npm run dev:joint`（dev-infra 中间件 + 本机 ItsMyGo 前后端 + rag_helper venv） | `npm run dev:joint:stop`；需要连中间件一起停：`cd dev-infra && docker compose --env-file .env down` |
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
| 后端 | 8080 | `./mvnw spring-boot:run` | `curl http://localhost:8080/api/health` |
| 前端 | 5173 | `cd frontend && npm run dev` | 浏览器开 http://localhost:5173 |
| MySQL / Redis / MinIO | — | `docker start mysql redis minio` | `docker ps` |

**端口被占但进程是僵尸时**（我踩过两次：停后台任务没杀干净 Java 进程）：

```bash
netstat -ano | grep ":8080" | grep LISTENING     # 查 PID
taskkill //PID <pid> //F                          # 杀
```

**启动后端时不要加 `| tail`** —— tail 要等进程结束才输出，会把日志全憋住，
出问题的时候什么都看不到。让日志直接落到后台任务文件里。

### 4.1 JDK 与 Maven

- **`JAVA_HOME` 已从 JDK 8 改为 `C:\Users\28470\.jdks\jbr-17.0.14`**（用户级变量）。
  改之前 `mvnw` 跑在 Java 1.8 上，而 Spring Boot 4.1.1 需要 17+
- 环境变量对**已打开的终端和 IDEA 进程不生效**，需重启才读到新值
- 本机 JDK 清单：`~/.jdks/jbr-17.0.14`（17）、`~/.jdks/ms-11.0.27`（11）、
  `D:\Java`（23）、`C:\Program Files\Java\jdk1.8.0_201`（8）
- 命令行跑 Maven 时若 `java -version` 显示 1.8，说明继承了旧环境，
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
`src/test/resources/application-test.yml` 顶部的注释里，直接复制执行即可。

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
| 开发 | 日常改代码 | `npm run dev:joint`（dev-infra 中间件 + ItsMyGo 前后端 + rag_helper venv，一键联合）；或手动 `cd dev-infra && docker compose --env-file .env up -d` + 本机跑应用（§4.0 / start.txt） |
| 演示（本地全栈） | 新克隆、演示 | `./deploy.sh`（8088）；联合客服用 `./deploy.sh joint` / `npm run deploy:joint` |
| 生产（内网 VM） | 离线包部署 | `~/itsmygo-offline/start.sh`（=`install.sh`，幂等拉起两套栈）；`status.sh` / `stop.sh`；发版换镜像仍按 [docs/deployment.md](docs/deployment.md) 流程 |

**`deploy.sh` 做了什么**（`deploy.ps1` 等价）：复制 `.env.example` 为 `.env` →
补齐 JWT / DB / RabbitMQ / MinIO 随机密码 → 生成 `admin` 初始密码并打印一次 →
`docker compose up -d --build` → 等 `/api/health` → 商品表为空时导入 44 个演示商品。
`up --no-seed` 跳过演示数据；密码都写在 `.env`，重复执行不会重新生成。

**生产（演示）环境是一台内网 VM**（静态 IP、离线镜像包、图片同源）—— 机器与网络、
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
| 订单号冲突 | ⚠️ 靠唯一索引兜底 | `yyyyMMddHHmmss` + 6 位随机，高并发下会撞，目前是直接报错而非重试 |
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

配置都在 `src/test/resources/` 下，两个文件：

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
`OrderServiceImpl` 只注入 `ReviewMapper`（不要再注入 `ReviewService`，会形成 Service 环）；
`pageForCustomer` 先把本页所有已完成订单的 itemIds 收集起来、一次 `IN` 查询，
再回填 `reviewed`。`previewLimit` 截断必须在回填之后。

### 5.24 ★ 多商户改造的五个坑（2026-10-19 踩到 / 补齐）

**① JWT 里的 role 不能当权限。** 商家审核通过/禁用后，旧 token 里的 claim 不会变。
`JwtAuthenticationFilter` 只取 userId，角色与店铺状态交给 `AuthIdentityService`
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

**② 防重复要同时做 pending 复用 + 成功冷却。** 同一订单未过期草稿直接复用，避免 agent
反复生成多张卡；成功发送后 10 分钟内拒绝再次催同一单，避免刷商家消息。双击确认由
`startExecution` CAS 兜底，测试断言只产生一条 messages 记录。

**③ 催发货走商家站内通知，不要复用顾客—商家聊天链路（2026-11-08 修正）。**
旧实现调 `ChatService.sendAgentText` 写 `messages(senderType=AGENT)`，买家能在顾客—商家
会话里看到内部催办；现在改为 `NotificationService.notifyMerchant(type=URGE_SHIPMENT,
title=买家催发货, link=/merchant/orders?orderId=...)`，商家端铃铛接收、点击直达订单；
平台自营店（merchantId=1）通知全部管理员。催退款仍走聊天链路，不要一起改。

**④ AGENT 消息的未读方向不能按「CUSTOMER / 其他」分。**（催退款仍适用）
AGENT 是买小购替顾客发给商家的通知，应该加 `merchant_unread`、不加 `customer_unread`；
`ChatWindow.mine` 也要排除 AGENT，否则顾客侧会把客服通知显示成「我发的」。
测试断言 `merchant_unread = 1`。

**⑤ 完成回复不要伪装成用户消息。** Java 用 gRPC metadata
`x-agent-internal-event: urge-shipment-confirmed` 触发 agent；agent 不存用户消息、不跑主模型，
只跑 rag_helper 的 `shipment_graph.py`（`send_merchant_message → compose_reply → save_reply`）。
浏览器消息无法伪造该 metadata。

**⑥ 内部事件必须带 tool ticket。** `confirm` 用 `AgentToolTicketService.issue` 签发票据，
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

**② 禁用用户要立即 + 提交后双 evict 授权快照。** `AuthIdentityService` 快照缓存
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

## 6. 历史记录

### 2026-11-30 · 数据报表导出（M-report，V47 / D52）

**需求（用户敲定）**：平台管理端 + 商家后台都做；四类报表——销售汇总（按日）、
商品销售（按商品 / SKU）、商户经营汇总（仅平台）、售后汇总（按日 / 店铺）；
CSV + Excel 两种格式；按筛选条件全量导出；新增报表权限码；Excel 用 EasyExcel；
同步导出 + 单次 5000 行上限；独立报表页。

**实现**：
- 后端 `ReportService` / `ReportServiceImpl` 统一校验日期、`groupBy`、商家数据范围与
  5000 行上限；`ReportProvider` 四个实现分别产出 `ReportData`；`ReportExporter`
  策略提供 CSV（UTF-8 BOM、RFC4180 转义、公式注入防护）与 Excel（EasyExcel 4.0.3）。
- `DataReportMapper` 承载四类聚合 SQL（与个人消费报告的 `ReportMapper` 分开）；
  退款口径 = 售后单已退款 + 旧整单退款，商品退款只到售后明细。
- V47：新增 `admin:report:view` / `admin:report:export`，映射 SUPER_ADMIN / OPERATOR /
  FINANCE（CUSTOMER_SERVICE 不给）；补 `orders(paid_at)`、`orders(created_at)`、
  `after_sales(refunded_at)`、`after_sales(created_at)` 四个索引。
- 前端：管理端 `/admin/reports`、商家端 `/merchant/reports` 共用 `Reports.vue`，
  动态表头、日期 / 店铺 / 售后分组筛选、预览 200 行、导出按钮按权限码显隐。
- 测试：`DataReportControllerTest` 7 条覆盖四类报表聚合、商家隔离与越权、日期校验、
  200 行预览上限、CSV BOM / 内容、Excel 用 POI 读回。

**验证**：后端全量 **410 通过 / 0 失败**（首次全量时既有 `AgentActionControllerTest`
一条用例偶发 MySQL 死锁，单跑与第二次全量均通过）；前端 `type-check` 与 Vitest 64 条通过；
用测试库在 8081 起后端、5175 起前端实机走查：管理端四个页签、商家端三个页签正常渲染，
管理端 CSV（BOM + 表头）/ Excel（PK 头、4.5KB）与商家端 CSV 均能下载，商家访问
`merchant-summary` 返回 403；临时账号与缓存已清理。Apifox 已建 4 个接口与 16 条
正向 / 负向 / 边界值 / 安全性用例（MCP 不提供运行用例能力，未在 Apifox 端执行）。

### 2026-11-28 · 抽奖奖项编辑 / 删除

**背景**：管理端「奖项配置」原先只能新增，管理页验证时发现无法改权重 / 补库存 / 删错加的奖项。

**实现**：
- `PUT /api/admin/activities/{id}/prizes/{prizeId}`：名称 / 图片 / 等级 / 权重 / 库存 / 券可改；
  `DELETE .../prizes/{prizeId}`：删除奖项并清掉 Redis 奖池与初始化标记；均需 `admin:activity:manage`，
  写审计 `LOTTERY_PRIZE_UPDATE` / `LOTTERY_PRIZE_DELETE`（D46）。
- 库存差量同步 Redis 奖池（`LotteryPrizePoolService.adjustStock`）：加库存补新序号奖券码、
  减库存 `SPOP` 未发出的码，不重建池；新库存小于已中出数量返回 400。
- 有中奖记录后奖品类型冻结（400，历史记录无奖品快照）、奖项不能删（409）。
- 前端奖项表格加「编辑 / 删除」列；底部表单新增 / 编辑两用（保存修改、取消编辑）。

**验证**：新增 `LotteryPrizeEditDeleteTest` 6 条（库存同步、库存下限、类型冻结、删除成功 / 409、404）
全部通过；前端 `type-check`、Vitest 43 条通过。

### 2026-11-28 · 抽奖奖品下发：每天一次、券自动到账、实物领取发货（V44）

**需求（用户敲定）**：完善抽奖系统并真实接入项目，中奖后奖品要真正发给用户。
选定：券自动到账 + 实物发货、后台填运单号、**每人每天一次**、奖品券允许额外得一张。

**实现**：
- V44：`lottery_draw_records.draw_date` + `uk_activity_user_day`；`lottery_prizes.prize_type/coupon_id`；
  `user_coupons.source/source_id` + 唯一键调整；新建 `lottery_prize_claims`。
- 抽奖资格改为每人每天一次；Redis 资格 Set 按天 key（TTL 2 天）；`/me` 只返回今天。
- `LotteryFulfillmentService`：抽奖记录 + 发券 / 实物领取单 + 站内通知同一事务，
  发奖失败整笔回滚并把奖券放回 Redis。
- 券类：`CouponService.issueForLottery` 写 `source=LOTTERY` 的用户券快照，
  不占模板领取库存；配置奖项时校验平台券、启用、有效期覆盖活动结束。
- 实物：中奖生成 `PENDING_ADDRESS` 领取单；用户填地址 → `PENDING_SHIPMENT`；
  管理端中奖记录填运单号 → `SHIPPED` 并通知；已发货不能改地址。
- 前端：抽奖页中奖弹窗按类型引导；用户中心新增「我的奖品」`/user/prizes`；
  管理端奖项表单支持类型 / 券模板，新增中奖记录抽屉与实物发货。

**验证**：Java 全量 **379 通过 / 0 失败**（其中抽奖定向 24 条：新增 `LotteryPrizeFulfillmentTest` 4 条 +
既有抽奖测试 20 条）；前端 `type-check` / `build` / Vitest 43 条通过。

### 2026-11-28 · 活动管理接入 RBAC 权限码（V43）

**背景**：活动中心与抽奖上线时管理端页面只靠 `/api/admin/**` 的 ADMIN 兜底，未接 RBAC 权限码，
与其它管理端功能不一致。

**实现**：
- `V43__activity_permissions.sql` 新增 `admin:activity:view`（活动查看）/
  `admin:activity:manage`（活动与奖项管理）；SUPER_ADMIN 全量、OPERATOR 默认获得，客服/财务不给。
- `AdminActivityController` 类级 `admin:activity:view`，新建/编辑/状态/奖项写操作
  `admin:activity:manage`；`RBAC_ENABLED=false`（默认）时行为不变。
- 前端菜单「活动管理」按 `admin:activity:view` 过滤；页面无 manage 时隐藏新建/编辑、
  禁用状态开关、隐藏新增奖项表单（只读可看奖项列表）。

**验证**：`RbacPermissionTest` 扩到 5 条（客服访问活动管理/写操作 403、运营具备两个权限码且列表 200）；
定向 5/5 通过；前端 `type-check`、`build`、Vitest 43 条通过。
浏览器实测受本地管理员凭据与开发库写权限限制未做（RBAC 默认关闭时页面行为与改前一致）。

### 2026-11-12 · 用户画像接入导购与智能推广

**需求（用户）**：智能体缺少用户画像能力（足迹、购买、偏好、平均预算），用于辅助导购推荐；
画像开发出来后，已有定时智能推广也要采用。

**实现**：
- 新增 `GET /internal/agent/profile`（`X-Agent-Ticket`）：`UserProfileMapper` 实时聚合已支付
  订单净额、Top 品类/品牌、价格带、近期足迹/收藏、平均评分；`UserProfileServiceImpl`
  Redis 缓存 30 分钟（`its-my-go:agent:profile:{userId}`），缓存异常回退实时计算；
  无订单/足迹/收藏为冷启动；不返回订单号、地址、聊天原文。
- `PromotionServiceImpl` 注入同一个 `UserProfileService`：非冷启动权重降价 0.35 / 相似 0.20 /
  画像 0.20 / 销量 0.15 / 评分 0.10；画像分 = 0.5×品类 + 0.3×品牌 + 0.2×价格带；
  同品类最多 2 件；冷启动/画像异常回落旧权重。
- rag_helper 新增 `get_user_profile` 工具挂 `product-guide` 子智能体，导购先读画像再搜索；
  trace 显示「读取用户偏好」；提示词禁止向用户复述累计消费金额/订单明细。

**验证**：`UserProfileTest` 3/3；`PromotionServiceTest` 5/5；Java 全量 365 通过 / 0 失败。

### 2026-11-10 · 平台政策持久化 + 管理端知识库分库

**需求（用户）**：新增平台政策智能体；先把政策持久化，政策要适合 agent 读取，最终确认接入 Milvus；
管理端知识库改成「一个页面 + 分知识库页内切换」。

**实现**：
- `V39__platform_policy.sql` 新建 `platform_policy` / `platform_policy_section`；
  `PlatformPolicyParser` 统一 Markdown 解析（Seeder 与上传共用）；
  `PlatformPolicySeeder` 首次启动从 `docs/policies/*.md` 解析标题与 `##`/`###` 章节入表，
  已有数据跳过（避免覆盖管理端修改）；版本 1.0、`ACTIVE`。
- `GET /api/policies`、`GET /api/policies/{policyKey}` 公开只读；`SecurityConfig` 放行 GET。
- `pom.xml` 将 `docs/policies` 打进 classpath，Dockerfile 同步复制。
- `Knowledge.vue` 改为 `el-tabs`：产品文档知识库 / 平台政策库；政策库左侧政策列表，
  右侧按章节展示，正文用 `marked` + `DOMPurify` 渲染；本期只读。
- 政策 upload：`POST /api/admin/knowledge/upload` 增加 `knowledgeBase=policy`、`policyKey`，
  政策只收单个 `.md`，Java 先解析覆盖 MySQL，再带参数转发 8001 重建向量；政策不写产品文档记录。
- rag_helper 侧：导入图按 `knowledge_base` 分流，政策走
  `node_policy_chunks → node_dashscope_embedding → node_import_policy_milvus`；
  `policy_kb.search_platform_policy` 单路检索，独立 `policy-agent` 子智能体回答并注明政策章节。
- 真实问题「退款一般多久能到账？」命中《退换货与售后政策》第 3 条（退款时效）；
  管理端上传测试章节后 MySQL/Milvus 同步命中，恢复原文后不再命中。

**验证**：Java 全量 **361 通过**；目标测试 `PlatformPolicyControllerTest`、`PlatformPolicyParserTest`、
`AdminKnowledgeControllerTest` 通过；rag_helper 回归 **93 通过**；4 份政策章节数 12/15/13/10；
管理端 tab 切换与政策上传正常；前端 `npm run build`、Vitest 通过。

### 2026-11-10 · 流式执行过程只显示中文动作

**反馈（用户）**：“现在流式的执行过程中暴露了工具和参数，能不能改一下”。

**实现**：
- agent 侧 `_consume_stream` 不再下发工具名/参数/返回原文，`Trace` 只带中文动作；
- 前端 `AgentChatPanel.vue` 的 `traceLine` 按 `Trace.agent` 渲染成「{子智能体名字}正在…」口吻，
  删除工具名拼接；新增 `safeTraceDetail` 兜底隐藏旧历史中的 JSON 形状或整段任务说明（>24 字）
  `detail`，`safeTraceActor` 只放行四个已知名字。

**验证**：真实 gRPC 流式查询 trace 序列为「商品导购智能体正在推荐商品 →
商品导购智能体正在查询在售商品 → 商品导购智能体正在语义检索商品 →
商品导购智能体正在查询商品分类 → 商品导购智能体正在查询在售商品 →
商品导购智能体已完成一步 → 买小购正在生成回复」，禁词命中为空；`npm run build`、
Vitest 13/13 通过。

### 2026-11-09 · 修复历史回放商品卡被跨轮去重

**反馈（用户）**：“文字与商品不对应，而且还会漏掉商品卡片”。

**根因**：`AgentChatPanel.vue` 的 `loadHistory` 用一个跨消息的 `seenProductIds` 给所有历史消息
去重。后面轮次推荐里与前面重复的商品卡被整张丢掉，但正文仍保留介绍，于是出现「有文字没卡、
后一张卡顶到前一条商品」；会话 `e8c35cca80ed4e0c98a55220030c4f35` 最后一条回答正文 6 款，
修复前只渲染 4 张卡（缺 1722、1738）。

**实现**：
- 新增 `frontend/src/components/chat/productCards.ts::dedupeProductCards`：每次调用新建 Set，
  只在单条消息内按 `productId` 去重，跨消息互不影响；配套 `productCards.spec.ts` 覆盖
  “单条内重复只留一张”和“两轮各自去重、第二轮不被吞卡”。
- `loadHistory` 改用该函数；实时 `final` 事件也复用，再叠加购买意图的 `existingProductIds` 过滤。

**验证**：历史会话最后一条回答 DOM 序列恢复为「文字 1 → 卡 1 → … → 文字 6 → 卡 6」共 6 张；
Vitest **13/13**、`npm run build` 通过。

### 2026-11-09 · 商品介绍丰富化 + 卡片跟在完整介绍后

**反馈（用户）**：“关于推荐的产品的介绍太少了”。

**根因**：
- rag_helper `product_guide._format` 没把 Java 已返回的 `subtitle`、`description` 输出给模型，
  提示词也没有“每款介绍多详细”的要求，回答退化成一行名称/价格/链接；
- 前端 `messageBlocks()` 在商品标题行就出卡，导致「标题 → 卡片 → 介绍」的阅读顺序。

**实现**：
- rag_helper：`_format` 增加 `卖点：` / `简介：`，主 agent 与 `product-guide` 提示词要求每款
  2~3 句话（卖点/适合谁 + 价格/库存/销量/评分），保留 `/product/{id}` 链接；
- Java 前端：`messageBlocks()` 增加 `pending` 卡片，攒完这一款的全部介绍文字、遇到下一款时再
  flush「文字 → 卡片」，卡片因此跟在完整介绍之后。

**验证**：真实查询「推荐 5 款打印机」→ 每款 2 句以上介绍，5 张卡分别跟在对应介绍后，
`inlineCards=5`、`gridCards=0`；rag_helper 回归 86/0（mutation 抓取）；`npm run build`、
Vitest 11/11 通过。

### 2026-11-09 · 商品卡按推荐文字穿插展示

**反馈（用户）**：智能体推荐 5 款商品只显示 1 款；希望商品卡穿插进文字间，文字和商品对应。

**根因**：
- rag_helper `_merge_products` 在按回复引用对账前先截到 8 张，正文引用靠后的商品被丢掉
  （修复见 rag_helper HANDOFF §3.82）；
- Java 前端把整段 Markdown 渲染完后再统一渲染 `.product-grid`，卡片全堆在文末。

**实现**：
- `AgentChatPanel.vue` 新增 `messageBlocks()`：按行扫描 `/product/{id}` 或商品名，输出
  「文字块 → 对应商品卡」交替序列；未被引用的卡片收尾成一组。
- 文字块单独挂 `.markdown-body`，避免 Markdown 的 `a` 样式把卡片「查看详情」染成粉底粉字；
  卡片容器 `.product-inline` 固定 240px。
- 拆块会打断有序列表编号，渲染前转义行首 `^(\s*)(\d+)\.(\s)`。

**验证**：浏览器实测回答为「文字 1 → 卡 1 → … → 文字 5 → 卡 5 → 收尾文字」，
`inlineCards=5`、`gridCards=0`；卡片按钮与图片正常；`npm run build` 通过。

### 2026-11-09 · 代码质量整改 R5/R1/R2/T5/R3

**背景**：全项目质量审查（brooks-health balanced）得分 88/100，Architecture 85 的 Critical
是 `security ↔ service`、`common ↔ service` 包循环；Debt 三条 Warning 是大类拆分、前端零测试、
订单状态标签双份；按 R5 → R1/R2 → T5 → R3 顺序整改。

**实现**：
- R5：`CurrentUser` / `AuthIdentityService` → `common.identity`；新增
  `common.rbac.PermissionReader`、`common.security.TokenIssuer` 切断反向依赖；`common` 的任务 /
  MQ 消费者 → `task.*`，审计切面 → `audit`，促销触发器 → `service.promotion`。
- R1：`OrderServiceImpl.doCreate` 保留编排，拆 `requireAddress` / `buildCheckoutPlan` /
  `reserveStock` / `selectedCartItemIds` / `persistOrders` / `finishCheckout`，行为与文案不变。
- R2：`AgentActionServiceImpl` 1,208 → 约 376 行，抽出 `AgentActionSupport`、
  `AgentOrderDraftBuilder`、`AgentRefundActionService`、`AgentUrgeActionService`。
- R3：`Order.statusLabel` 非数据库列，管理端 / 商家端分页由后端填充；前端删除重复中文 label。
- T5：Vitest + jsdom + `@vue/test-utils`；`frontend/vitest.config.ts`，3 个 spec / 11 条；
  根 `npm run test:web`。`frontend/src/api/http.ts` 改用 `window.localStorage` 便于 jsdom。

**验证**：`.\mvnw.cmd test` → **357 tests, 0 failures, 0 errors, 0 skipped**；
`npm run test:run` → 3 files / 11 tests；`type-check` / `build` 通过。文档 D36、implementation
§3.52、README / requirements 计数已同步。

### 2026-11-09 · 智能下单草稿改规格与旧卡自动替换

**反馈（用户）**：测试多规格商品客服下单，发现智能体首次选规格正确，但确认卡只能改
地址/数量；在对话里要求换规格后 agent 会新建草稿，旧草稿仍是待确认且聊天区先显示旧卡，
存在确认错规格的风险。

**实现**：
- 订单确认卡「修改」并行拉取商品详情，多 SKU 商品显示规格下拉（规格文案 + 价格 + 库存，
  缺货禁用）；保存时 `PUT /api/agent/actions/{actionNo}/order-draft` 携带选中的 `skuId`，
  服务端 `buildOrderDraft` 重新校验库存/上下架并计价，actionNo 不变；
- `AgentActionServiceImpl.prepareOrder` 加 `@Transactional`：同用户同 session 的新下单草稿
  落库前，把仍 `PENDING_CONFIRM` 的旧 `CREATE_ORDER` 用 CAS 置 `CANCELLED`；payload 完全
  相同的幂等路径保持返回旧卡；`reprepareOrder` 同样加事务。

**验证**：`AgentActionControllerTest#canChangeDraftSkuBeforeConfirm`（PUT 换 sku 后
summary 总价/规格更新、确认按新 SKU 扣库存）与
`#newOrderDraftCancelsPreviousPendingDraft`（新草稿落库后旧动作 CANCELLED，列表返回新卡）
通过；全量后端 **341 条**通过；`type-check` / `build:web` 通过。dev 实测 agent 生成
16G+512G 卡片（¥5499）后改口 32G+1TB，旧卡自动取消、只剩新卡（¥6999）；浏览器卡片
「修改」下拉切到 16G+512G 保存后卡片变 ¥5499。

### 2026-11-09 · 顾客端站内通知铃铛（订单发货 / 售后结果）

**需求（用户）**：顾客在商城主页也需要看到与自己相关的通知，选方案 A：个人通知铃铛，
先接订单已发货 + 售后处理结果两类事件。

**实现**：
- 复用 `notifications` 表与 `/api/notifications`，不建公告表、不做独立通知中心；
- `OrderServiceImpl.notifyBuyerAfterShipped`：发货事务提交后给下单顾客发 `ORDER_SHIPPED`
  （订单号 + 物流单号，link `/order/{id}`，bizKey `order-shipped:{orderNo}`）；
- `AfterSaleServiceImpl`：商家同意/驳回/确认收货、平台同意/驳回/确认收货及超时自动处理，
  除商家外再通知售后申请顾客 `AFTER_SALE_RESULT`（link `/after-sale/{id}`，bizKey 带状态 +
  `:buyer`）；自动确认收货前重查售后单，避免旧状态生成幂等键；
- 顾客端 `App.vue` 顶栏购物车后加 `<NotificationBell v-if="isLoggedIn" />`；≤720px 隐藏
  消息/领券/购物车文字标签只留图标；`NotificationBell` 下拉宽度按视口自适应（最小 260）。

**验证**：`OrderPaidNotificationTest#shipNotifiesBuyerWithOrderLink` 7 条、
`AfterSaleControllerTest#afterSaleResultNotifiesBuyer` 12 条通过；`type-check` 通过；
顾客端实测铃铛/未读/点击 `/order/{id}`、`/after-sale/{id}`（dev）。

### 2026-11-08 · 通知点击订单直达（含历史链接）

**反馈（用户）**：点「新订单待发货」通知没有直接打开订单详情。

**原因**：
- 管理端/商家端订单页只在 `onMounted()` 读一次 `route.query.orderId`；已经在订单列表页时
  再点通知，路由只变 query、组件复用不重新挂载，所以抽屉不开；
- 早期通知的 link 是 `?keyword=<订单号>`，订单页不识别，点击只能落到列表。

**修复**：
- `admin/Orders.vue`、`merchant/Orders.vue`：抽出 `openOrderFromQuery()`，增加
  `watch(() => route.query.orderId)`；关闭抽屉时用 `router.replace` 去掉 `orderId`，
  保证下次点同一条通知还能触发 query 变化重新打开；
- `V38__notification_order_links.sql`：按订单号把历史
  `/admin/orders?keyword=<orderNo>`、`/merchant/orders?keyword=<orderNo>` 回填成
  `?orderId=<id>`（关联 `orders.order_no`）；售后 `afterSaleId` 链接不动。dev 库回填 14 条。

**验证**：CDP 实测已在 `/admin/orders` 点铃铛 → `?orderId=831` 抽屉打开；关闭后 URL 去掉
query；再点同一条仍能打开。历史通知（订单 20261108171025833202）点击后打开订单 821 详情。
`type-check` / `build:web` 通过；`NotificationControllerTest` 3 条通过（Flyway V38 正常执行）。

### 2026-11-08 · 催发货改投商家站内通知

**需求（用户）**：催发货应该是智能体主动向商家发消息，而不是出现在商家与买家的对话里。

**实现**：
- `AgentActionServiceImpl.sendUrgeMessage` 的 SHIPMENT 分支不再调
  `ChatService.sendAgentText`，改为 `NotificationService.notifyMerchant`：
  `type=URGE_SHIPMENT`、标题「买家催发货」、content 含订单号与催办话术、
  link 为 `/merchant/orders?orderId=` / `/admin/orders?orderId=`、
  bizKey 为 `urge-shipment:{actionNo}`；平台自营店通知全部管理员。
- 结果 `result` 去掉 `messageId`，`note` 改为「已通过站内通知提醒商家尽快发货」；
  prepare 草稿 `summary.note` 同步改为站内通知口径。催退款分支保持不变。
- 前端 `AgentUrgeShipmentResult` 去掉 `messageId`；卡片文案不变（「已通知商家发货」）。
- `AgentUrgeShipmentControllerTest` 改为断言 `notifications` 有 `URGE_SHIPMENT`
  且 content 含订单号、无 `messages`、无商家会话未读；双击确认通知数不增加。

**验证**：`AgentUrgeShipmentControllerTest` 3/3 通过；Java 全量 337 条通过（0 失败）；
前端 `npm run build`（含 `vue-tsc --noEmit`）通过。

### 2026-11-08 · 消息中心加载骨架与淡入过渡

**需求**：消息界面打开/切换会话时只有空白或转圈，观感差，需要加载过渡画面。

**实现**：
- `ConversationList.vue`：首次加载渲染 5 行 shimmer 骨架；加载更多才用列表 loading 遮罩；
  会话项淡入；
- `ChatWindow.vue`：会话未返回时显示窗口头/气泡/输入区骨架；消息气泡用
  `TransitionGroup` 淡入；`prefers-reduced-motion` 下关闭动画；
- `ChatCenter.vue`：切换会话先清空旧内容，`loadingSeq` 丢弃过期响应，窄屏加载态计入
  `has-active`，深链打开直接显示窗口骨架。

**验证**：`npm run type-check`、`npm run build` 通过；用 CDP 暂停 `/api/*chat*` 请求截取
首次加载骨架（`.skeleton-row=5`、`.skeleton-bubble=5`），放行后会话 8 条、消息正常渲染、
无骨架残留、无控制台错误。

### 2026-11-08 · 确认不做 RBAC P2.1 与商户运营二期

**决定（用户明确）**：
1. **RBAC P2.1**（邀请管理员时选择子角色）不做；因新管理员无角色行会被当成 SUPER_ADMIN，
   `RBAC_ENABLED` 保持默认 **false**，RBAC 只保留已落地的 P1/P2 代码能力，不启用。
2. **商户与商品运营二期**（商品审核 / 券运营 / 对账）不做，移出路线图与“下一步”。

**同步**：requirements §2.7/§2.9/§6/§7/§8、architecture §3.7/D26/D33、implementation §3.45、
HANDOFF §1/§2、README 功能介绍与进度表均已改为“已确认不做 / 移出范围”。


### 2026-11-08 · 商品列表删除「规格」「库存」按钮

**需求**：商品编辑和规格已经合并到一个弹窗，列表里多余的「规格」「库存」按钮去掉，只留「编辑」。

**实现**：
- 管理端/商家端商品表操作列只保留「编辑」；
- 删除 `openStock`、独立 `StockAdjustDialog` 引用及 `initial-tab` 逻辑；
- 库存调整改到合并弹窗的「规格与库存」页里按 SKU「调整」；
- `ProductFormDialog` 不再需要 `initialTab` prop。

**验证**：`type-check` / `build:web` 通过；操作列仅「编辑」。


### 2026-11-08 · 消息改为角色工作台隔离（方案①）

**需求**：参考 Amazon/Shopee/千牛，商家消息与买家消息分属两个工作台，不再共用商城顶栏入口。

**实现**：
- 商城前台（含商家账号）顶栏「我的消息」只进 `/user/messages`，角标只用 `customerUnread`；
- 商家消息只在 `/merchant/messages`，商家后台侧栏角标用 `merchantUnread`；
- 商城用户菜单「商家后台」入口显示商家未读角标，作为进入商家工作台的唯一提示；
- 移除上一版「商家消息/买家消息」双入口和 `unreadTotal` 相加展示；后端两套 API 不变。

**验证**：构造一条顾客咨询后 `merchantUnread=1`、`customerUnread=0`；商城顶栏无角标、
链接 `/user/messages`，菜单「商家后台」角标 1；商家后台侧栏消息角标 1；
`type-check` / `build:web` 通过。


### 2026-11-08 · 修复商家双身份消息入口不一致

**现象**：商家登录后顶栏「消息」角标与商家后台消息列表对不上。

**原因**：顶栏角标用买家未读 + 商家未读之和，但链接固定到买家消息 `/user/messages`；
商家后台侧栏显示的是商家未读 `/merchant/messages`，两个收件箱本来就分开。

**修复**：顶栏消息入口按身份分流（管理员/商家/买家），角标只取对应收件箱未读；
商家用户菜单新增「买家消息（N）」，两个收件箱都能进；商家后台侧栏与顶栏一致。

**验证**：商家账号实测顶栏 href=`/merchant/messages`、菜单含「商家消息/买家消息」；
`type-check` / `build:web` 通过。


### 2026-11-08 · 商品编辑与规格编辑合并为一个弹窗

**需求**：管理端/商家端商品编辑和规格编辑原本是两个弹窗，来回切换、保存两次，容易漏存。

**实现**：
- 抽出 `SkuEditorPanel`（原 `SkuEditorDialog` 内容），暴露 `save()` / `hasSpecs()`；
- `ProductFormDialog` 改为「基础信息 / 规格与库存」双页签 + 单保存：
  编辑时先存基础信息、再存规格；单规格商品跳过规格保存（价格/库存走商品级字段）；
  新建商品保存后留在弹窗并切规格页签，再保存关闭；列表「规格」按钮直达规格页签；
- 管理端、商家端商品列表移除独立规格弹窗。

**验证**：`type-check` / `build:web` 通过；实测给单规格商品新增「颜色/黑色」规格保存成功
（PUT 商品 + PUT SKU 均 200，SKU 表生成）；删除旧 SKU 仍有确认提示。


### 2026-11-08 · 数据概览 / 站内通知直达详情

**需求**：点数据概览的待办、或点站内通知后，直接进入对应详情，不再只到列表页。

**实现**：
- 数据概览待办行：订单 `?orderId=`、商户 `?merchantId=`、低库存 `?lowStock=1&productId=`；
  聚合卡片改为带 `status` 筛选的列表；
- 通知 link 直接带主键：订单 `?orderId=`、售后 `?afterSaleId=`、商家 `?merchantId=`、
  评测 `?jobId=`；管理端/商家端列表页读取 query 后自动打开详情抽屉/弹窗；
- 不新增独立详情路由，复用现有抽屉（D31）。

**验证**：管理员实测 `/admin/orders?orderId=829` 打开订单抽屉、`/admin/after-sales?afterSaleId=1`
打开售后抽屉、低库存 `productId` 打开商品编辑；数据概览点第一条待办跳转并自动开抽屉；
`type-check` / `build:web` 通过。


### 2026-11-08 · 下单确认后补「待支付」入口

**反馈**：卡片在确认后按规则立即消失，但新生成的待支付订单没有支付入口。

**实现**（不重新引入操作卡）：
- `AgentChatPanel` 加载 / 动作更新 / 页面可见时拉 `PENDING_PAYMENT` 订单（`GET /api/orders`），
  在输入框上方渲染一条**待支付轻提示条**：订单号 + 金额（两位小数）+「去支付 →」，
  点击进 `/order/{id}`（订单详情页可支付）；多笔时显示「等 N 笔」；
- 刷新页面会按订单状态恢复提示条；支付后回到页面（visibilitychange）自动刷新消失。

**验证**（Playwright）：智能下单确认后卡片消失、待支付条出现（订单号/¥159.00/去支付）；
刷新后仍在；点击跳到 `/order/827`。



### 2026-11-08 · 修复 PROMOTION 消息空气泡（聊天页 11:28）

**现象**：顾客/管理端聊天页左上角出现只有「11:28」的空气泡。定位到 `messages` 表存在
`content_type=PROMOTION` 的智能推广消息，前端类型枚举和 `MessageBubble` 都没处理该类型，
所有分支不命中，只渲染了时间。

**修复**：前端补 `PROMOTION` 类型和「智能推荐 + 文案」渲染；未知类型统一兜底展示
`message.content`；后端补 `TYPE_PROMOTION` 与会话预览 `[推荐] …`；api.md 同步。

**验证**：`/admin/messages/19` 实测两条推广消息正常显示；`ChatControllerTest` 13 条通过；
前端 `type-check` / `build:web` 通过。

### 2026-11-08 · 交付前 P0 整改（取消/演示账号/商品硬删除）

**背景**：交付验收发现 3 个 P0——已支付订单可取消且不退款、登录页演示账号 + dev 库 testuser 为
ADMIN、管理员可硬删除有订单引用的商品。

**修复**：
- **P0-1**：`PAID` 不再可取消（`OrderStatus.cancellable` 只留 `PENDING_PAYMENT`），
  `cancel()` 对 `paid_at` 非空返回 400「已支付订单请申请退款/售后」；前端已支付订单显示
  「申请退款」走售后退款；
- **P0-2**：登录页演示提示改为 `VITE_SHOW_DEMO_HINT` 构建期开关（DEV 默认显示），交付构建
  `dist` 已无演示字样；dev 库 `testuser` 已降为 CUSTOMER；生产只保留 bootstrap 管理员；
- **P0-3**：新增 `ProductReferenceChecker`，`DELETE /api/admin/products/{id}` 有引用返回 409；
  无引用才删商品 + SKU + 规格 + 价格历史；自动清理任务复用同一判断。

**验证**：全量 **337 条**通过；新增 `paidOrderCannotBeCancelled`、`AdminProductDeleteTest` 2 条；
前端 `type-check` / `build:web` 通过；dev 库已修正演示账号角色（历史 15 条“已支付又取消”坏数据
建议在交付库重置时清理，不自动改资金数据）。

### 2026-11-08 · 商品卡「查看详情」改为新标签页打开

**现象**：点「让买小购下单」后、模型还在生成时点商品卡「查看详情」，本次生成会被终止。

**原因**：商品详情是站内路由跳转，聊天面板随之卸载；`AgentChatPanel` 的 `onBeforeUnmount`
会调用 `stopAgent` 清理本轮流，于是生成被中断。

**修复**：`AgentProductCard` 的图片 / 商品名 / 「查看详情」链接全部改为
`target="_blank" rel="noopener"`，在新标签页打开商品详情；聊天页保持挂载，生成继续。

**验证**（Playwright）：点「让买小购下单」进入“正在回复…”后点「查看详情」→ 新标签打开
`/product/1741`，原页面 URL 不变、仍为聊天页，状态最终回到“智能客服”且回答/卡片正常出现。



### 2026-11-08 · 底部操作卡队列：一次只显示一张待确认卡

**反馈**：卡片会在聊天底部越堆越多；希望取消/确认后不再显示，同一时刻只有一张卡，
买多件时按顺序一张一张弹。

**实现**（`AgentChatPanel`）：
- `visibleActions` 只保留 `PENDING_CONFIRM` / `EXECUTING`；`CANCELLED / EXPIRED / SUCCEEDED /
  FAILED` 一律不渲染（确认、取消后卡片立即消失）；
- 同一时刻只渲染 `visibleActions[0]`（按创建顺序先进先出）；用户确认/取消后该卡消失，
  下一张待确认卡出现 —— 多件商品逐张弹出；
- 移除「查看历史操作」折叠（不再保留历史卡）。

**验证**（Playwright）：同一会话连下两单（不同商品）→ 只显示第一张；
确认第一张后第二张出现；取消第二张后底部不再有任何卡，也没有折叠按钮。



### 2026-11-08 · 已取消的下单卡可「重新下单」

**反馈**：取消下单卡后用户想再下单，卡片上没有入口。

**实现**：`POST /api/agent/actions/{actionNo}/reprepare`：仅本人、仅 `CREATE_ORDER` 且
状态为 `CANCELLED` / `EXPIRED` 的草稿可调用；从原 `payloadJson` 还原地址+商品行，
重新走 `prepareOrder` 的校验/计价，生成**新的**待确认草稿（actionNo 不同），原卡保持已取消。
前端已取消/已过期的下单卡增加「重新下单」按钮，点击后新卡入列、可直接确认。
测试：`AgentActionControllerTest` 10 条（新增取消→reprepare→新草稿可确认）；
Playwright 实测：取消后点「重新下单」，页面出现新的「订单待确认」卡。



### 2026-11-08 · 取消待确认卡片有明确反馈

**现象**：用户在确认卡点「取消」后，卡片直接消失，只有一闪而过的 toast，用户不知道
操作是否生效、是否还会下单。

**修复**：
- 取消前用 `ElMessageBox.confirm` 二次确认（提示「取消后草稿作废，需要重新准备」）；
- 取消成功后卡片**立即消失**（2026-11-08 后续调整：只展示待确认卡，不再保留已取消卡，
  见「底部操作卡队列」记录）；toast 明确「已取消，这张下单草稿已作废」；
- 重新下单通过再跟买小购说（或后端 `reprepare` 接口）完成。

**验证**（Playwright）：下单卡点取消 → 确认弹窗 → 卡片立即消失，toast 提示已作废。



### 2026-11-08 · 下单确认卡支持修改地址 / 数量

**需求**：下单卡片原来完全只读，用户没法改地址或数量，只能取消重来。

**实现**：
- 后端新增 `PUT /api/agent/actions/{actionNo}/order-draft`：只允许
  `PENDING_CONFIRM` 的 `CREATE_ORDER` 草稿；复用 `buildOrderDraft` 重新校验
  （地址归属、上下架、库存、数量 1–99）并重新计价，更新 payload/summary，
  actionNo 不变；确认时按最新快照执行；他人草稿 404，已确认/取消/过期不能改。
- `AgentActionServiceImpl` 把原 prepareOrder 的校验/计价抽成 `buildOrderDraft`，
  prepare 与 update 共用；`lineView` 补 `skuId` 供前端编辑。
- 前端 `AgentActionCard`：订单卡增加「修改」→ 编辑态（地址下拉、数量步进器、
  保存修改/取消修改），保存后直接刷新卡片；商品/规格变更仍提示取消后重新准备。
- 测试：`AgentActionControllerTest` 新增「可改草稿（数量 1→3，总价/库存/确认执行都对）」
  和「不能改别人的草稿」，共 9 条通过；全量测试见提交前结果。
- 实测（Playwright）：下单卡点修改把数量改成 2，卡片立即变为 ×2 / ¥318.00；
  保存后恢复确认态，无报错。



### 2026-11-08 · 流式最终回答「打字机」展示

**背景**：rag_helper 改为只回放最终回答（中间工具轮次文本不再推），前端不能再靠 delta
展示逐字效果；用户要求「最终回答逐字出现」。

**实现**（AgentChatPanel）：
- 挂载时加载客服偏好（之前只有打开设置才拉，流式开关未知）；
- `final` 到达后，若流式开启且答案非空，用 `setInterval(16ms)` 按约 120 帧把最终回答
  逐字写入 `assistant.text`；中途发送/停止/切会话/卸载都会清计时器；
- `delta` 事件在流式开启时忽略（上游只回放最终回答的增量，若直接追加会「整段先出现、
  再重打一遍」）；关闭流式时仍按旧逻辑追加；
- 图片/商品卡/表单一到就渲染，文字逐字出现。

**验证**：Edge + Playwright 实测新会话说「用表格列企业级路由器/SKU/库存」：生成中答案区
长度为 0（无中间内容闪现）；final 到达后长度 0→11→46→…→约 500 字，约 2 秒逐字显示完；
前端构建 exit 0。

**说明**：这是最终回答到达后的 UI 打字机，不是上游 token 级流式（上游无法无损预判哪条
消息是最终回答）；观感与逐字流式一致，且不会出现中间内容被替换。



### 2026-11-08 · 商品卡下单防重（重复订单卡/重复商品卡）

**现象**：商品卡点「让买小购下单」后，聊天里又出现一张同样的商品卡；反复点会生成多张
一模一样的「订单待确认」卡片。

**修复**：
- 后端 `AgentActionServiceImpl.prepareOrder` 幂等：同一会话内相同 payload（地址+商品行）
  已有未过期待确认草稿时，直接返回已有卡片，不再新增；新增回归
  `repeatedIdenticalOrderDraftReturnsSameCard`。
- 前端 `AgentProductCard`：流式处理中「让买小购下单」禁用并显示「处理中…」，防连点。
- 前端购买意图（由商品卡发起）的回复里，**过滤已在会话中出现过的商品卡**；历史回放也按
  productId 去重，避免「点下单又出现一张同样的卡」。

**验证**：`AgentActionControllerTest` 7 条通过；前端构建 exit 0；联合栈同一句话连发两次，
`/api/agent/actions` 仍只有 1 张待确认卡。



### 2026-11-08 · 商品归档与自动清理（V37）

**背景**：下架商品长期留在库里；需要自动处理“长期未上架”的商品，但不能破坏订单/售后/评价历史。

**规则**：
- 下架满 `PRODUCT_CLEANUP_OFF_SHELF_DAYS`（默认 180 天）→ 自动归档（`products.archived_at`），
  清购物车失效行与缓存，可恢复（重新上架/编辑为在售清空归档标记）；
- 归档满 `ARCHIVE_GRACE_DAYS`（默认 30 天）且**无引用**（订单/售后/购物车/评价/问大家/收藏/足迹）
  才物理删除商品 + SKU + 规格 + 价格历史；有引用只归档不删；
- 图片对象暂不删除（订单快照可能引用）；dry-run 只出报告。

**实现**：V37 加 `archived_at` + 索引；`ProductCleanupService/Job`（Redis 锁、定时扫描）；
`POST /api/admin/products/cleanup?dryRun=true` 手动预演（进审计）；有候选时给管理员发站内通知
`PRODUCT_CLEANUP`；默认开关关闭 + dry-run。

**验证**：`ProductCleanupTest` 2 条（dry-run 不落库→归档→无引用清理；有收藏引用只归档）；
全量 **337 条**通过；前端无改动（复用现有页面）。

### 2026-11-08 · 权限管理 P1/P2 基础（RBAC，V36）

**背景**：平台只有 3 个硬编码角色 + 归属校验，所有 ADMIN 权限一样，无法区分客服/运营/财务/超管。

**实现**：
- 设计见 requirements §2.9 / architecture §3.7 / D26；
- V36：`roles` / `permissions`（28 个权限码）/ `role_permissions` / `admin_user_roles`，
  存量 ADMIN 初始化进 SUPER_ADMIN；
- `RbacService`（DB + Redis 60s 缓存；`rbac.enabled=false` 时管理员拥有全部权限码；
  无角色行的历史管理员按 SUPER_ADMIN 兼容）；
- `JwtAuthenticationFilter` 把权限码写入 authorities；`SecurityConfig` 开 `@EnableMethodSecurity`；
  17 个管理端 controller 按类级/方法级 `@PreAuthorize` 校验（403 统一走 body.code）；
- `GET /api/auth/permissions`；前端 `stores/permission.ts` + `v-permission` 指令 +
  管理端菜单过滤 + 订单发货/退款按钮显隐；
- `RBAC_ENABLED` 默认 false（灰度开关）。

**未完成**：P2.1 邀请管理员时选择子角色（当前新管理员无角色行 → 等同超管，打开开关前必须补齐）；
自定义角色/权限管理 UI 按设计不做。

**验证**：新增 `RbacPermissionTest` 3 条（客服可看不可发货/退款、财务可退款不可发货、
历史管理员回退全权）；全量 **337 条**通过；前端 `type-check` / `build:web` 通过。

### 2026-11-08 · 管理端发货权限收敛到平台自营店（D25）

**问题**：平台管理员能在管理端替**任意商家**发货——`AdminOrderController.ship` 直接
`orderService.ship(id)`，没有店铺归属校验；管理端订单列表/详情对全部 PAID 订单显示「发货」。
角色权限本身没串（商家端 404、管理端 ADMIN 正常），是**业务职责越权**。

**修复**：
- `OrderServiceImpl.ship`（管理端）：非 `merchant_id=1`（平台自营店）订单直接
  `403 第三方店铺订单由商家自行发货`；
- 前端 `admin/Orders.vue` 与 `OrderDetailDrawer.vue`：只有平台自营店订单显示「发货」；
- 商家端 `shipForMerchant` 的归属校验保持不变；退款/售后仍保留平台介入。

**测试**：新增 `adminCannotShipThirdPartyMerchantOrder`（管理端发第三方店铺订单 → 403）；
`MerchantReviewTest` 改为由商家自己发货（符合新职责）；全量 **324 条**全绿；
`type-check` / `build:web` 通过。

### 2026-11-08 · 商家端 / 管理端站内通知栏（V35）

**需求**：商家和平台管理员不必盯聊天页/手动刷新列表，也能看到与自己相关的业务事件。

**实现**：
- 迁移 `V35__notification.sql`：`notifications` 表，唯一键 `(user_id, biz_key)` 做事件幂等；
- `NotificationService` + `NotificationController`：列表 / 未读数 / 单条已读 / 全部已读；
  平台自营店的商家侧通知发给全部管理员（与聊天未读同口径）；
- 事件挂钩：支付成功 → 商家「新订单待发货」；顾客提交售后 → 商家；平台处理/超时自动处理售后
  → 商家结果；入驻申请 → 管理员；评测终态 → 管理员；通知失败只记日志、不影响主流程；
- 前端 `NotificationBell.vue` 放进商家端/管理端 header：30s 可见轮询未读、下拉最近 20 条、
  点击标记已读并跳转、全部已读；**不新增常驻 SSE**（遵循 D24 与 2026-11-07 的连接池治理）。

**验证**：新增 `NotificationControllerTest` 3 条（列表/已读/幂等、入驻申请触发管理员通知、
平台自营店通知落管理员）；全量 **322 条**测试通过；前端 `type-check` + `build:web` 通过。

### 2026-11-07 · 客服设置（推广/联网/流式）+ 真流式输出

**需求**：客服面板三个开关，偏好持久化并生效；流式要真增量。

**实现**：`V33__user_agent_preferences.sql`（默认推广关/联网开/流式关）；
`GET/PUT /api/agent/preferences`；每轮 Converse 把联网/流式偏好写进 gRPC
`ConverseRequest` 的 optional 字段；rag_helper `stream=true` 时推最终回答的 `delta`，
前端把增量追加到本轮回复、final 到达后整段替换。设置入口在客服面板标题栏齿轮弹窗。
2026-11-08 补充：工具轮次的中间文本不再回放，只流式最终回答（见 rag_helper HANDOFF §3.81）。

**验证**：全量 313 条全绿；联合栈实测流式开 111 个 delta 且拼接=final、关 0 delta。

### 2026-11-07 · 智能推广（价格历史 + 推荐打分 + 登录后随机延迟）

**需求**：用户开启后每天主动推 1 条可能感兴趣的商品到站内聊天。

**实现**：`V34__product_price_history.sql`（含存量基线）；商品/规格改价写历史；
`PromotionService` 按降价 0.45 / 相似购买 0.25 / 销量 0.20 / 评分 0.10 打分，
排除近 30 天买过的商品；**投放改到「客服智能体会话」**（`PromotionAgentNotifier`
走内部事件 `promotion-push`，agent 写 assistant 历史 + 商品卡；不再进顾客—店铺聊天）；
**触发为登录后 0~5 分钟随机抖动**
（`PromotionLoginTrigger`，Redis 按用户+日期去重，`last_promotion_date` 每天最多 1 条），
不再用固定 cron 扫全量，避免用户量大时同一时刻的并发尖峰。

**验证**：单测覆盖价格历史/打分/每日一次/偏好关闭；全量 313 条全绿。

### 2026-11-07 · 个人消费报告（页面 + 聊天摘要）

**需求**：用户查看自己的消费情况，并能在客服对话里让 bot 摘要。

**实现**：`ReportMapper` 聚合已支付订单（金额/退款/优惠/均价/品类/店铺/商品 Top3/月度）；
顾客接口 `GET /api/reports/consumption?period=month|year&date=`，内部接口
`GET /internal/agent/reports/consumption`（票据身份）；前端 `/user/report` 页面
（用户中心入口）；rag_helper 工具 `get_consumption_report` 概括成中文摘要，金额不推算。

**验证**：全量 313 条全绿；联合栈实测接口金额/排行/月度正确、聊天里真实调用工具并复述金额。



### 2026-11-07 · 消息 SSE 连接策略：根治多标签“网络异常”

**背景**：用户开 6 个浏览器标签后页面报「网络异常，请稍后重试」。排查发现每个已登录标签
都在 `App.vue` 里全局 `chatStore.connect()`，常驻一条 `GET /api/chat/stream` SSE；
浏览器对同源 HTTP/1.1 只有 **6 个并发连接**，6 个标签正好占满连接池，普通接口排队超时。

**改动（前端）**：
- `stores/chat.ts`：新增 `release()`（离开聊天页断开、保留未读计数）；SSE 只在聊天页
  `ChatCenter` 挂载且页面可见时连接，`visibilitychange` 隐藏即断开、回到前台重连并补拉未读；
  断线仍走指数退避（1s→30s）。
- `App.vue`：登录后不再建全局 SSE，只刷新一次角标；登出仍 `disconnect()` 清连接与未读。
- `stores/badge.ts`：`refreshAll()` 增加 `chatStore.refreshUnread()`，消息未读并入 30s
  可见轮询；三个角标统一由轮询维护。
- `ChatCenter.vue`：`onMounted → connect()`、`onBeforeUnmount → release()`。

**效果**：多开标签不再各占一条 SSE —— 只有“聊天页可见”的那一个标签占用（最多 1 条），
其余标签只做轻量轮询；未读角标延迟 ≤30s，聊天页内仍实时。

**验证**：`npm run type-check` 通过、`npm run build:web` 通过。

### 2026-11-07 · 支付后自动发订单确认卡 + 发货前可改收货地址

**需求**：支付成功后商家自动发订单信息让顾客再次确认；发货前可改收货地址；确认不阻塞发货。

**实现**：支付事务提交后，`ChatService.sendOrderConfirmRequest` 以商家身份发
`ORDER_CONFIRM` 卡片（平台自营店管理员代发）；顾客侧可「信息无误」或「修改地址」，
改地址走 `POST /api/orders/{id}/address`（仅 `PAID`，发货后 400），更新订单快照并给商家
发 SYSTEM 消息同步；确认/修改都只是聊天提醒，不影响商家发货接口。

**验证**：`OrderPaidNotificationTest` 扩到 6 条（确认卡/未读、改地址成功、发货后拒绝、
他人地址拒绝），mutation 3/3；见 docs/api.md §10/§2.10、docs/implementation.md §3.40。

### 2026-11-07 · 支付成功通知商家发货

**需求**：用户支付成功后商家应收到「请及时发货」提醒。

**实现**：复用聊天通道，不新增表/MQ。`OrderServiceImpl.pay` 在支付事务 `afterCommit`
调 `ChatService.notifyOrderPaid`：在顾客—店铺会话插一条 `SYSTEM` 消息（订单号/首件商品/
件数/金额），商家未读 +1 并 SSE 实时推送；平台自营店推给管理员。通知失败只记 WARN，
不影响支付。前端 `SYSTEM` 消息按居中系统提示渲染、不计入「我的消息」。

**验证**：新增 `OrderPaidNotificationTest` 2 条（正常通知 + 重复支付不重复通知），
mutation 2/2 抓住；见 docs/api.md §10/§2.10、docs/implementation.md §3.39。

### 2026-11-07 · 开发/演示联合启动入口收归 ItsMyGo

**背景**：联合客服的启停逻辑原本只在 rag_helper 仓（`deploy.sh joint`），开发环境还要手动
起中间件 + 两边应用。用户要求把「开发环境与演示环境的联合启动/部署」全部收归本项目管理。

**做法**：

- **演示联合（Docker）**：`./deploy.sh joint` / `joint-down` / `joint-logs` / `joint-status`
  （`deploy.ps1` 等价）；npm 入口 `deploy:joint` 等 4 个。逻辑从 rag_helper 迁入，新增
  rag_helper 目录解析（`RAG_HELPER_DIR` → `.rag-helper-dir` → `../rag_helper`）、
  模型密钥校验、`agent-key-init` 等待。rag_helper 的 `deploy.sh/ps1` 改为**轻量转发**。
- **开发联合（本机进程）**：新增 `scripts/dev-joint.mjs` + `npm run dev:joint`
  （`dev:joint:stop` / `dev:joint:status`）：拉起 dev-infra 中间件（`up -d --wait`）→
  初始化 Mongo 访问密钥（等价容器版 `agent-key-init`）→ 启动 ItsMyGo 后端/前端 +
  rag_helper 三个 venv 进程；detached 启动、日志与 PID 在 `.dev-logs/`（gitignore）。
- 两个仓库的联合入口只在本仓库维护；`rag_helper/docs` 与 README/HANDOFF 同步改为转发说明。

**验证**：`npm run dev:joint` 全链路起来后，Java→agent SSE 返回 `start` / `usage` 事件；
`dev:joint:stop` 全部端口释放；`deploy.ps1 help` / `npm run deploy:joint:status` 正常。
新增 `.rag-helper-dir`（本机路径，gitignore）指向 `D:\PycharmProjects\rag_helper`。

### 2026-11-06 · 知识缺口管理端接入（代理 rag_helper）

**背景**：rag_helper 当天落地「知识缺口闭环」——从线上 `no_match` / 仅靠联网的提问里挖缺口，
生成 FAQ 草稿；它这侧没有页面，需要平台管理端提供入口。

**后端**：
- `AdminKnowledgeGapController`（`/api/admin/knowledge-gaps`，ADMIN）：列表、周报、生成草稿、
  状态回写、发布；草稿限流 5 次/60s、发布 3 次/60s，写操作全部 `@AdminAudit`。
- `KnowledgeGapClient` 复用 `itsmygo.knowledge.*`（rag_helper 8001 + `AGENT_IMPORT_KEY`），
  读超时 3 分钟；DTO 在 `dto/knowledgegap/`。
- **发布不新建导入通道**：草稿交给 rag_helper 的导入链路，返回 `taskId`，
  进度沿用「知识库」页的 `GET /api/admin/knowledge/tasks/{taskId}`。

**前端**：
- 新增 `/admin/knowledge-gaps` 页（列表 / 周报 / 草稿弹窗 / 批量状态），菜单「知识缺口」。
- 侧栏高亮改成**最长前缀匹配**：`/admin/knowledge-gaps` 也以 `/admin/knowledge` 开头，
  原实现会把「知识缺口」高亮成「知识库」。

**验证**：后端 `-DskipTests compile` / `test-compile` 通过；前端 `npm run type-check`、`npm run build` 通过。
`AdminKnowledgeGapControllerTest` 新增 4 条（管理员列表/周报/草稿/状态、发布返回 taskId 且空
Markdown 被拒、非法参数不触达 agent、顾客 403）。
**全量测试 278 条通过**（2026-11-06 本机 Docker 起 MySQL / Redis / MinIO / RabbitMQ 后跑
`./mvnw test`，首次跑时新用例里 `verifyNoInteractions` 用错顺序已修）。
rag_helper 8001 侧已单独验证「列表 → 周报 → 草稿 → 状态 → 发布 → 导入完成」。
**平台页面真实点击联调（2026-11-06）**：本地起 MySQL/Redis/MinIO/RabbitMQ + rag_helper 8001
+ 本仓库后端 8080 + 前端 5173，用 Edge headless + CDP 真实点击：
登录 → `/admin/knowledge-gaps` 列出缺口 → 行内「草稿」（真实模型，返回带「待人工核实」）→
「发布入库」→ 到「知识库」页刷新确认文档已入库。5 项断言 4 通过；唯一未匹配的是
页面上 taskId 提示文案被截断的断言（接口与落库均已验证，非功能问题）。测试数据已撤回/清理。

**契约**：不涉及 gRPC；`proto/agent.proto` 未改。文档同步见
`docs/api.md` §17.12.1 / §20、`docs/architecture.md` §9、`docs/implementation.md` §3.37、
`docs/requirements.md` §2.3。

### 2026-11-06 · 新标签页策略回补（旁支新开、主流程同页）

**背景**：11-05 因“点每个按钮都新开”把 17 处站内 `_blank` 一刀切全删；用户反馈
“怎么又变成全都在一个标签页里了”。

**最终口径**（详见 implementation §4.14）：

- **新标签页（8 处）**：顶栏/用户面板「消息」、用户面板「管理后台 / 商家后台 / 商家入驻」、
  注册页《用户协议》《隐私政策》、管理端订单抽屉里的商品名；
- **同标签页**：领券中心、购物车、登录注册、用户 chip、我的订单 / 收藏 / 优惠券 / 地址 /
  资料 / 密码、页脚四份政策、商品 / 订单 / 售后页内跳转、商家端与管理端菜单；
- 判断标准：主流程线性步骤同页；旁支/辅助任务、跨应用外壳、阅读类新开。

**改动**：`App.vue` 5 处 + `Login.vue` 2 处 + `Admin/OrderDetailDrawer.vue` 1 处加回
`target="_blank" rel="noopener"`；`npm run build` 通过。

**上线**：只重建前端镜像（tar md5 一致）→ VM `docker load` → 只 recreate `frontend`；
线上 bundle `index-CytJ_NGW.js`，`8088` 200。后端/agent 未动。

### 2026-11-06 · 生产上线 M31（下单异步补账）

**操作**：本地重建 `its-my-go-backend:local` / `frontend:local`（M31 代码）→ `docker save`
205.9MB → scp 到 VM → 删旧镜像后 `docker load` → 在 `~/itsmygo-offline/ItsMyGo` 用
`docker compose -f docker-compose.yml -f docker-compose.offline.yml up -d --no-build --pull never`
启动 ItsMyGo 全栈，再启动 rag_helper 全栈；`.env` 补 `ORDER_CREATE_ASYNC=true` /
`ORDER_CREATE_SCAN_ENABLED=true`（不补也会走默认值）。

**生产验收（VM 上实测）**：

- Flyway 最新 `32 order async creation`（success=1），`31 after sale` 等历史正常；
- RabbitMQ 三组队列就位：`order-created` / `order-timeout-delay` / `order-timeout-work`；
- 健康检查：`8088` 200、`8080/api/health` 200、`8002/health` 200；
- **真实下单链路（async=true）**：`POST /api/orders` 返回 `CREATING`（创建中）→ 轮询约 1s
  变 `PENDING_PAYMENT`；库存 38→37；取消订单后状态 `CANCELLED`、库存回补 37→38；
- 取消后 `order-timeout-delay-queue` 仍保留 1 条延迟消息（下单时补账后发出，属预期）；
  `order-created-queue` 0 ready / 0 unacked（已消费）。
- 全部容器 healthy，VM 磁盘 2.8G 可用。

**说明**：验收用 `testuser` 创建了 1 个地址和 1 张已取消订单（订单 791），库存已回补；
生产数据卷未清空。发版过程用 RAG helper 原有镜像，未重建 agent。

### 2026-11-06 · 下单异步补账（M31 / D1：半同步占位 + MQ 补账）

**背景**：用户要求引入 RabbitMQ 保证双写一致性。讨论后确认走 **D1 半同步占位 + 异步补账**
（不是纯异步落库），并先落 requirements §2.6 + architecture §3.2/§3.6/§4.7 + D21–D23。

**实现**：

- `OrderStatus` 新增 `CREATING` / `CREATE_FAILED`；V32 迁移加 `orders.create_error` /
  `create_attempts` + `(status, created_at)` 索引；
- `OrderServiceImpl.create` 同步段改为：校验 → Redis 预扣 → INSERT 占位订单 + 明细 →
  提交后发 MQ（`async=false` 则同事务内直接结算，保持旧行为）；
- `OrderSettlementServiceImpl`：**先 CAS 抢单再扣 DB 库存**（防重复消费双扣）→ 券占用 →
  按快照 ID 清购物车 → 提交后发超时关单消息；`failCreation` 回补 Redis/券并写失败原因；
- MQ：`OrderCreatedRabbitTopology` / `OrderCreatedSender` / `OrderCreatedMqPublisher` /
  `OrderCreatedConsumer`（失败先补偿再 reject 不重投）；
- 兜底：`OrderCreationScanJob`（Redis 锁）扫 CREATING 超时（默认 120s）→ 重投事件（最多 3 次）
  → 仍失败则置 CREATE_FAILED；
- 守卫：`pay()` 对 CREATING/CREATE_FAILED 明确报错；`cancel()` CREATING 拒绝；
  超时关单仍只处理 PENDING_PAYMENT；
- 前端：结算结果页 / 订单详情在 CREATING 时每秒轮询，支付按钮只在 PENDING_PAYMENT 出现，
  CREATE_FAILED 显示原因；
- 配置：`itsmygo.order-create.*` / `.env` 的 `ORDER_CREATE_*`；测试 profile 用 `async=false`。

**踩坑与修正**：

1. 旧 `reserveStock()` 里还留着 DB 扣减，结算服务又扣一次 → 全部并发用例报「库存不足」；
   已把同步段改成**只扣 Redis**，DB 条件扣减只留在结算服务。
2. 同步降级时结算服务改的是它自己查出来的实体，响应里的占位实体仍是 CREATING →
   AgentAction 下单测试拿到错误状态；已在同步分支同步占位实体状态。

**验证**：全量 **274 条**测试通过（`OrderAsyncCreationTest` 6 条 + `OrderCreatedConsumerTest`
3 条）；前端 `npm run build` 通过。

**真实 RabbitMQ 端到端（2026-11-06 补测）**：本机 `its-my-go-rabbitmq` 启动后以 `async=true`
跑真实链路，结果：
- 下单响应 `status=CREATING / statusLabel=创建中`；
- 轮询 ~1s 内变 `PENDING_PAYMENT`，库存 38→37；
- 队列 `its-my-go-order-created-queue` 消费干净（0 ready / 0 unacked），
  `its-my-go-order-created-exchange → order-created` 绑定正确；
- 补账提交后 `its-my-go-order-timeout-delay-queue` 出现 1 条延迟消息（证明“先补账、再发关单”）；
- 随后支付成功，状态 `PAID`。

> 排障插曲：最初以为本机没有 RabbitMQ 镜像，实际是镜像 tag 带了镜像站前缀
> （见 §5.41）；补 tag 后即可联调。上线前仍需在 VM 上重建镜像并跑一次同样的链路。

### 2026-11-05 晚 · 补齐根目录 npm 常用脚本（dev / build / test / type-check）

**背景**：上一轮只加了 `npm run deploy`，用户追问其他 npm 脚本。

**改动**（仍然零 npm 依赖，只做转发）：

- `package.json` 新增：`dev`（= `npm --prefix frontend run dev`）、`dev:api`
  （= `./mvnw spring-boot:run`）、`build`（= `build:web` + `build:api` 串行）、
  `build:web`、`build:api`（= `mvnw -Dmaven.test.skip=true package`）、`type-check`、
  `preview`、`test`（= `./mvnw test`）；
- 新增 `scripts/mvn.mjs`：跨平台 Maven 转发——Windows 用 `cmd /c mvnw.cmd`，
  Linux/macOS 用 `./mvnw`，参数与退出码原样透传（`-Dmaven.test.skip=true` 这类参数不会被
  shell 吃掉）；
- README「本地开发」补根目录命令块、测试口径加 `npm test`；deployment.md 命令表补一句
  指路；HANDOFF 前端「启动」注明根目录有同名转发脚本。

**验证**：`node scripts/mvn.mjs -v` exit 0 且输出版本；错误参数 exit 1；
`npm run build:web` exit 0；`npm run type-check` exit 0；`npm run deploy:help` exit 0。
`npm test` 未实跑（Docker 已全部关闭，后端测试需要 MySQL/Redis/MinIO），
但转发链路与 Maven 包装器已单独验证；`npm run dev` 是长驻进程，未做端到端启动验证。

### 2026-11-05 晚 · 增加 npm 部署入口（仓库根 `package.json`）

**背景**：部署入口原本只有 `deploy.sh` / `deploy.ps1`，用户希望也能从仓库根用 npm 脚本部署。

**改动**：

- 新增根 `package.json`（**零 npm 依赖**，不需要 `npm install`）+ `scripts/npm-deploy.mjs`：
  - `npm run deploy` → 启动；`npm run deploy -- down|logs|status|seed|reset`；
    `npm run deploy -- up --no-seed`；另有 `deploy:up/down/logs/status/seed/reset/help` 快捷脚本；
  - 按平台转发：Windows 走 `powershell -File deploy.ps1`（`--no-seed` 映射为 `-NoSeed`），
    其他平台走 `bash deploy.sh`；退出码原样透传，**不重复实现任何部署逻辑**；
- `.gitignore` 补 `node_modules/`；
- `deploy.ps1` 的 `logs` / `status` 分支补 `Test-Docker`（此前 Docker 没启动时仍 exit 0，
  和 bash 版不一致；npm 入口依赖退出码，必须对齐）；
- README / deployment.md 命令表补充 npm 入口（注明只转发、需 Node ≥18）。

**验证**：`npm run deploy:help` exit 0；Docker 已停止时 `npm run deploy -- status` exit 1
且明确提示 Docker 未启动；非法命令 exit 1；`deploy.ps1` 中文帮助正常（修 BOM 后）。

**没做**：生产离线打包（`docker save` 那套）没有 npm 化——它依赖「开发机构建 → scp → VM 侧
`docker load`」的完整流程，目前写在 deployment.md 的「发版流程」里；要做成 `npm run deploy:offline`
需要单独设计参数与产物路径。

### 2026-11-05 晚 · 前端站内导航不再新开标签页

**现象**：用户反馈「点每个按钮都新开一个标签页」。

**根因**：多处**站内路由**被写死 `target="_blank" rel="noopener"` ——
`App.vue` 顶栏（消息 / 领券中心 / 购物车 / 用户 chip）、用户下拉面板（我的订单 / 消息 /
收藏 / 优惠券 / 地址 / 资料 / 密码 / 管理后台 / 商家后台 / 商家入驻）、登录/注册入口共 14 处，
`Login.vue` 两个政策链接 2 处，管理端订单抽屉里的商品名 1 处，合计 **17 处站内链接**。
SPA 里新开标签页会重新加载整个应用（重连 SSE、重起轮询、登录态重新初始化），
既丢上下文又放大服务端压力。

**修复（规则见 implementation §4.14）**：

- 站内路由一律**当前标签页**（去掉 17 处 `_blank`）；
- 只有真正离开本站的链接才新开：`AgentChatPanel` 里 AI 回答的 Markdown 链接改为
  「**仅非本源 http(s) 外链**」加 `target=_blank rel="noopener noreferrer"`，
  站内锚点/相对链接保持当前页；
- 将来链到 rag_helper 独立页面（`import.html` / `chat.html` / `eval.html`）才属于该类。

**验证**：`grep -r "_blank" frontend/src` 只剩 `AgentChatPanel` 的外链判断；
`npm run build` 通过；生产**只重建并更新前端镜像**（后端不动），
`its-my-go-frontend` 已滚动更新，`8088` 200，线上 bundle 为 `index-tuTsIEkU.js`。

### 2026-11-05 晚 · 生产 VM 重建镜像并上线（售后 M30）

**背景**：生产（内网 VM `10.184.171.106`）容器全停；用户要求关闭开发环境容器、
重建生产镜像并启动生产服务。

**做了什么**：

1. **停开发容器**：本机共用中间件 `mysql` / `redis` / `minio` 与 `its-my-go-rabbitmq` 停止
   （Docker 守护进程保留，构建镜像还要用）。
2. **构建镜像**：Docker Hub 拉基础镜像层、构建容器内 Maven Central 拉包都反复 `EOF`
   （本机网络对国外源不稳）→ 改用**本地离线 `mvn package` 出的 jar + 运行时镜像**、
   前端用本地 `npm run build` 的 `dist` 打 nginx 镜像；产物与多阶段构建等价
   （backend 604MB / frontend 77MB）。
3. **传镜像**：`docker save` 206MB → scp 到 VM → 删旧 `its-my-go-*`（含 `:next`）→ `docker load`。
4. **同步配置**：`docker-compose.yml` 新增 `SPRING_PROFILES_ACTIVE` 透传（默认空，本地行为不变）；
   VM 的 `ItsMyGo/.env` 设 `SPRING_PROFILES_ACTIVE=prod`。
5. **启动**：ItsMyGo 全栈 + rag_helper 全栈，走 `docker compose ... --no-build --pull never`；
   **没有跑 `install.sh`** —— 它会无条件恢复 `data/product-images.sql`，那脚本写的是
   `http://__VM_IP__:9000/...` **绝对地址**，会把 11-05 的同源化改回去。已在 VM 侧把该 sed
   改成去掉主机名（只留 `/its-my-go-product-images/...`），并写进 deployment.md。

**验证（VM 上实测）**：`SPRING_PROFILES_ACTIVE=prod`；Flyway 最新 `v31 after sale`；
`after_sales` / `after_sale_items` / `after_sale_reasons` 存在且原因字典 6 条、
`orders.refunded_amount` 存在；商品图仍为相对路径；`8088` / `8080 /api/health` / `8002 /health`
均 200；管理员登录 `code=200 role=ADMIN`；未登录访问 `/api/after-sales` 返回 401；
全部容器 healthy，数据卷沿用（业务数据未丢）。

**遗留**：VM 磁盘 80%（约 3.6G 可用，离线包里的 1.9G `runtime-images.tar` 是旧包可清）；
HTTPS / 备份 / 监控仍缺（见 deployment.md 缺口表）。

### 2026-11-05 · 售后 M30：售后单 / 退货退款 / 部分退款

**背景**：此前「售后」只有一条腿 —— 订单状态上的**整单退款**（`REFUNDING → REFUNDED`，
`orders.refund_*` 字段），没有售后单、不支持退货 / 部分退款 / 凭证 / 原因字典 / 商家时限 /
平台介入，也没有独立页面。用户确认范围：**P1 底座 + P2 退货退款与部分退款**。

**改动**：

- **数据库（V31）**：`after_sales`（售后单：类型 / 状态 / 原因 / 凭证 / 金额 / 退货物流 /
  各时间戳 / 审核截止）、`after_sale_items`（按订单项与数量退款）、
  `after_sale_reasons`（原因字典，内置 6 条）；`orders` 加 `refunded_amount` 累计已退。
- **后端**：`AfterSaleService`（金额等比分摊 + 尾差、整单退完才退券、库存按项回补、
  CAS 状态流转、订单行锁防超量）、`AfterSaleScanJob`（48h 自动同意 / 7 天自动确认收货，
  Redis 锁 + 参数可配）、顾客 / 商家 / 管理端 / 原因字典 4 个控制器、凭证上传
  `StorageService.uploadAfterSaleImage`（`aftersales/`）。
- **前端**：订单详情「申请售后」弹窗 + 售后记录、我的售后列表 / 详情时间线（撤销 / 填退货单号）、
  商家售后管理（审核 / 驳回 / 确认收货 / 计数）、管理端售后管理（介入 + 原因字典 tab）。
- **文档**：requirements §2.5 / §5 / §7、architecture §3.5 / §4.6 / D16–D20、
  implementation §3.35、api §23、部署 env（`AFTER_SALE_*`）。

**关键取舍（详见 architecture §6 D16–D20）**：售后单独立建表而不复用订单字段；
部分退款优惠等比分摊、券只在整单退完时退回；超时用 `@Scheduled` 扫描而不是 RabbitMQ；
退货物流走演示单号；**旧整单退款接口保留并存**（历史数据、既有测试与 AI「催退款」依赖它）。

**验证**：全量后端 **265 条**测试通过（新增 `AfterSaleControllerTest` 11 条：部分退款金额与
库存回补、整单退完、优惠分摊、退货退款全链路、驳回理由、撤销、超量拦截、越权 404、
原因字典 CRUD）；前端 `npm run build` 通过。**本机未做浏览器端到端走查**（Docker 中间件已起、
测试库跑通，但未启动 8080/5173 看页面），页面交互按构建与组件逻辑验收，下一轮可补一次真实点击。

**顺带修的坑**：2026-11-05 图片同源化后 URL 变相对路径，`StorageServiceTest` 仍断言绝对 URL
导致全量测试必红；已改成「断言相对路径 + 直连 MinIO 时补主机」。**这类「改了行为但测试没跟上」
的坑，以后改公共 URL / 响应字段时先搜一遍测试断言。**

### 2026-11-05 · 文档结构归并（需求 / 架构选型 / 实现 / 状态四层）

**背景**：`docs/decisions-ecommerce.md` 同时承担「需求分析 + 技术选型 + 对接契约 + 分阶段路线」，
和 implementation、HANDOFF 的边界不清；同时 rag_helper 在 2026-11-05 把它的
`evolution-plan.md`（路线 + 契约 + 排期）拆成了 `docs/requirements.md` + `docs/architecture.md`，
并把 `docs/decisions-evolution.md` 并入 architecture §6。两边文档模型需要对齐。

**改动**：

| 层次 | 文件 | 回答什么问题 |
|---|---|---|
| 需求 | **[docs/requirements.md](docs/requirements.md)**（新） | 要做什么、给谁、做到什么程度、什么不做、怎么验收；含**平台对接前提**（对齐 rag_helper requirements §4） |
| 架构选型 | **[docs/architecture.md](docs/architecture.md)**（新） | 选了什么技术、为什么、总体架构、**接口契约概览**、关键取舍、决策记录 D1–D36、跨仓库协作 |
| 实现 | [docs/implementation.md](docs/implementation.md)（保留） | 每个机制的落地方式、坑与取舍 |
| 状态 / 坑 / 操作 | 本文件（保留） | 做到哪、下一步、踩过的坑、环境与命令 |

- **旧文件已删除**：`docs/decisions-ecommerce.md` 先改成「原章节 → 新位置」跳转页，
  当天确认现存引用已全部改指新文档后 `git rm`；原文可用 `git log -- docs/decisions-ecommerce.md` 查。
- **跨仓库引用改指 rag_helper 新位置**：原 `evolution-plan.md` §5/§6 → 现
  `rag_helper/docs/architecture.md` §4（契约说明）+ `rag_helper/docs/requirements.md` §4
  （对接前提）；**契约字段仍以 `rag_helper/proto/agent.proto` 为准**（那边未改字段）。
  rag_helper 当天随后（`7c9db85`）把 `evolution-plan.md` / `docs/decisions-evolution.md`
  两个跳转页也**删除**了，其历史章节号的映射见那边 `implementation.md` 头部；本仓库引用已同步改为「已删除」。
- **同步改动**：README 文档表与契约句、CLAUDE.md 阅读顺序与关联仓库表、
  implementation 头部定位与两处 evolution-plan 引用、HANDOFF 顶部与 §0。

**维护规矩（防止再漂移）**：需求 / 范围类改动只写 requirements；选型 / 架构 / 契约概览类改动只写
architecture；实现细节只写 implementation；**状态、坑、操作只写本文件**；最后同步 README。
跳转页里不要再补内容。四份文档冲突时：状态以 HANDOFF 为准、实现以 implementation 为准，
并回头修 requirements / architecture。

### 2026-11-05 · 客服召回图片同源化

**背景**：RAG 在知识库导入时把 MinIO 绝对 URL 固化进向量库（见 rag_helper HANDOFF §4.24），
VM 换 IP 后召回图片全部裂开。RAG 侧已改为输出时按当前配置重写主机名；
本轮按用户要求把 ItsMyGo 展示层彻底改成同源。

**改动**：
- `AgentChatPanel.sameOriginImage()` 把 `http://<host>:9000/rag-helper-knowledge-files/...`
  转成 `/rag-images/rag-helper-knowledge-files/...`；
- Nginx 增加 `/rag-images/` → `http://host.docker.internal:9000/`；
  frontend 容器增加 `extra_hosts: host.docker.internal:host-gateway`；
- Vite 开发代理同步（`RAG_MINIO_TARGET`，默认 `http://localhost:9000`）；
- **对接契约不变**：`Image.url` 仍是绝对 URL，转换只发生在展示层。

**验证**：客服聊天 6 张召回图全部走 `/rag-images/...`，加载成功；URL 中不再带 9000 主机名。

**注意**：rag_helper 重启后，Java 的 gRPC 长连接要等自动重连（约 30 秒），期间会话列表
和历史会报「加载失败」，之后自动恢复 —— 不是故障。

### 2026-11-05 · 前端静态资源缓存策略

**现象**：修好页面宽度后，浏览器仍显示旧布局 —— 普通刷新没用，因为 `index.html`
被浏览器启发式缓存，入口一直指向旧 bundle。

**改动**：Nginx 对 `index.html` 返回 `Cache-Control: no-cache`，`/assets/`（文件名带
内容 hash）返回一年 `immutable`。以后发版用户普通刷新即可拿到新前端。

### 2026-11-05 · 补齐 44 个商品的详情文案

**背景**：商品详情页只有「这件商品还没有填写详细介绍」，44 个商品的 `products.detail`
全部为空。

**改动**：
- 新增 `sql/seed-product-details.sql`：按商品名给 44 个商品补详情（定位 / 核心特点 /
  适用场景），避免 reset 后 id 变化导致错配；
- `docker-compose.yml` 的 seed 服务改为依次导入 seed-data.sql 和详情脚本，
  重新 seed 后详情不会丢；
- 已在部署 VM 执行并清空商品详情缓存。

**验证**：接口 `detail` 字段全部非空；商品详情页正常渲染换行（`white-space: pre-wrap`）。

### 2026-11-05 · 补齐历史订单的商品缩略图

**现象**：待收货 / 退款 / 待评价 Tab 的订单没有商品缩略图（只有首字占位）。

**原因**：`order_items.product_image` 有 32/38 条为空 —— 下单时商品无图，或演示数据
重置后商品被删。不是图片加载失败。

**改动**：
- 读取订单（列表 + 详情）时 `fillMissingProductImages()` 只对空图用当前 SKU / 商品图
  兜底；商品已删除则保持空，前端按无图占位显示。价格、名称等快照字段不动。
- 按「同名 + 同商家」一次性回填了 9 条历史订单图（其余商品已从商品表删除，无法补）。

**验证**：待收货 / 退款 Tab 能补的订单已显示缩略图；三个 Tab 均无破图；
剩余空图订单显示渐变首字占位（设计行为）。

### 2026-11-05 · 图片地址同源化 + VM 固定 IP

**背景**：VM 是 DHCP，IP 从 `10.76.196.106` 漂到 `10.184.171.106`，数据库里固化的
绝对图片地址全部失效（订单快照 6 条、SKU 图 96 条、头像 1 条）。

**改动**：
- 后端 `public-endpoint` 默认 `/`，图片 URL 变成 `/its-my-go-product-images/...`；
- 前端 Nginx 增加 MinIO 反代，Vite 增加开发代理；
- `deploy.sh` / `deploy.ps1` 不再生成绝对地址；
- 前端 Docker 构建上下文改为仓库根（PolicyView 需要读取 `docs/policies/*.md`，
  此前 Docker 内构建会因文件不在上下文而失败）；
- 一次性迁移脚本 `sql/migrate-relative-image-urls.sql`，已在部署 VM 执行（2026-11-27 删除该脚本，存量数据均已迁移）；
- VM 网络从 DHCP 改为静态 `10.184.171.106/24`（网关 `10.184.171.119`，
  DNS 同网关 + `223.5.5.5`），并禁用 cloud-init 网络配置防止被覆盖。

**验证**：订单页 5 张商品图、商品详情主图与 SKU 图全部 200；接口均返回相对路径；
Nginx 同源取图 200。头像对象本身是损坏的 16 字节 PNG（历史数据），已置空改用首字占位。
构建上下文变更后 `npm run build` 与 Docker 构建均通过。

### 2026-11-05 · 修复顾客端整页缩窄

**现象**：所有顾客端页面（首页、用户中心等）内容缩成窗口中间一条，两侧大片留白。

**原因**：`4c64588` 为页脚贴底把 `#app` 改成纵向 flex，`.page` 上的
`margin: 0 auto` 在交叉轴上让子项按内容宽度收缩，`max-width: 1680px` 不再起作用。

**修复**：`.page` 显式 `width: 100%`。浏览器实测 1920 视口下内容回到 1680 居中；
去掉该行可复现缩到 490px。实现细节见 implementation §4.1「页面骨架」。

### 2026-11-03 · 平台政策页（用户协议 / 隐私 / 售后 / 商家规范）

**背景**：平台此前只有商品详情一句「七天无理由退换」，没有正式条款；隐私、售后与商家规则
都散落在代码和文案里。

**改动**：
- 新增 `docs/policies/`：`terms.md`、`privacy.md`、`refund.md`、`merchant.md` 四份正式文本；
- 前端 `PolicyView.vue` 用 Vite `?raw` 导入同一批 md，`/terms`、`/privacy`、
  `/refund-policy`、`/merchant-rules` 四条路由共用；顾客端页脚加入口；
- 注册页提示「注册即表示同意《用户协议》《隐私政策》」。

**内容与实现对齐**（写之前逐项核对了代码）：支付为 `MOCK`、物流为虚拟数据；
待支付 30 分钟自动取消；待发货可取消/退款，待收货与已完成可退款；**不支持换货**；
退款需商家审核、驳回回到申请前状态；无账号自助注销；日志保留 14 天；
隐私政策按真实表字段列出收集范围；商家不抽佣/不分账。

**验证**：四个页面渲染正常（标题、表格、页脚链接），注册页同意文案与链接正常；
`npm run build` 通过。

### 2026-11-02 · 首次压力测试

**目的**：验证高并发清单里的防护是否真的生效，并留一组可对比的基线。

**方法**：本机起共用 MySQL/Redis/MinIO + 本项目 RabbitMQ，`java -jar` 起后端
（连接池临时 50）；`ab` 压读接口，Python 脚本压下单和支付；全程同机。

**结果**：读接口 2600–3500 QPS（商品列表/详情）、7000+ QPS（分类/令牌/布隆）；
下单 10 并发抢 5 件库存 → 恰好 5 成功、5 库存不足；支付 5 并发同单 → 1 成功、
4 被状态机拒绝；全程 0 ERROR、Full GC 0 次。完整数据与复现注意事项见 §4.8。

**清理**：压测订单/订单项/支付按订单号前缀删除，库存恢复 38，Redis 库存键与
3005 个令牌 key 清空；订单/订单项/支付数量回到 34/36/20。

**踩到**：`ab` 把响应长度变化计成失败（加购 496/1000 是误报）；
下单 per-user 限流 10/60s，单用户最多压 10 并发。

### 2026-11-02 · 合并 RabbitMQ compose 文件

**背景**：`docker-compose.rabbitmq.yml` 是 M17 引入 RabbitMQ 时的独立编排文件；
后续主 `docker-compose.yml` 已经把 rabbitmq 服务完整并进去（容器、数据卷、网络、
健康检查都在），独立文件成了重复定义，且没有任何脚本引用它。

**改动**：
- 删除 `docker-compose.rabbitmq.yml`
- 主 compose 的 rabbitmq 服务补回原文件的 `restart: unless-stopped`
  （原独立文件有、主文件漏了；重启 Docker 后 MQ 应自动恢复）
- `CLAUDE.md`、`start.txt` 里的启停命令改为 `docker compose up -d rabbitmq` /
  `docker compose stop rabbitmq`

**验证**：`docker compose config --quiet` 通过。VM 当时不可达（SSH 超时），
VM 上的 `docker-compose.offline.yml` 是部署专用的镜像覆盖文件，与此改动无关，
下次连上 VM 时删除其中残留的旧文件即可。

**保留**：`docker-compose.offline.yml` 只在离线部署包里（不在仓库），用于固定
`its-my-go-*:local` 镜像，不能并进通用 compose。

### 2026-10-27 · 商品评价 + 问大家（V30）

**定位**：按淘宝/天猫结构把商品详情原来的基础评价区升级成两个 Tab，而不是把
提问混进评分列表。

- **商品评价**：买家确认收货（`COMPLETED`）后评分；新增 5→1 星分布和星级筛选；
  评分仍按订单项唯一，图片/追评/商家回复暂未做。
- **问大家**：任何登录用户可提问；回答要求买过该商品（订单状态
  `PAID` / `SHIPPED` / `COMPLETED`）；问答不进入评分、评分分布和好评率。
- **后端**：V30 新增 `product_questions` / `product_answers`；回答数冗余在提问行，
  回答事务内原子递增；提问/回答都有频率限制；回答列表公开，提问/回答 POST 需登录。
- **前端**：`ProductCommunity.vue`，评价汇总、分布条、星级筛选、评价列表；
  提问输入、待回答/已回答筛选、回答预览、回答弹窗。`ProductDetail.vue` 只挂载组件。
- **验证**：VM 上 V30 迁移成功；testuser 提问成功，testuser 回答成功（订单 `PAID`），
  tsuk1 未购买回答返回 403；评价汇总接口返回 5→1 分布；浏览器实测两个 Tab 和回答预览。
  新增 `ProductQaControllerTest` 1 条（本机 Docker 未启动，未执行）。

**本版未做**：晒图/视频、追评、点赞、商家回复、管理端问答审核入口。
`status` 字段已预留。

### 2026-10-27 · 订单详情补商品详情入口

**现象**：订单详情只有图片和商品名，不能回到商品详情页，且不同状态页面表现不一致。

**修复**：顾客订单详情的商品图片、名称和新增的「查看商品」都链接到
`/product/:id`，不判断订单状态；管理端 / 商家端共用的订单详情抽屉里商品名也可点，
新标签页打开商城详情。商品记录被删除时仍按现有商品详情页的 404 处理。

**验证**：用 `testuser` 实测待发货订单与已取消订单，商品行均有
`/product/<id>` 链接；前端构建通过。

### 2026-10-27 · 修复品牌专区图片从 VM 访问不显示

**现象**：从宿主机打开 `http://<VM-IP>:8088`，品牌专区 Logo 全部走首字色块。

**原因**：`ProductList.vue` 把品牌图基址写死成 `http://localhost:9000/...`。
浏览器在宿主机上，`localhost` 指向宿主机而不是 VM，请求自然失败。

**修复**：品牌文件名映射移到 `ProductServiceImpl`，`BrandView` 新增 `logoUrl`；
`StorageService.publicUrl` 用后端 `MINIO_PUBLIC_ENDPOINT` 拼完整 URL。
前端只消费 `item.logoUrl`，加载失败仍回落到首字色块。

**验证**：`GET /api/products/brands` 返回 `http://10.76.196.106:9000/.../brands/*.png`；
宿主机直接访问图片 200；浏览器 8 个品牌 Logo 的 `naturalWidth=160` 且正常显示。

### 2026-10-26 · 智能体评测管理端

**目标**：让管理员在 ItsMyGo 后台直接跑 LLM-as-Judge，不用打开 rag_helper 的 8002 页面。
评测执行与结果文件仍在 rag_helper；Java 只做鉴权代理，**不新增 gRPC RPC**。

**后端**：新增 `AgentEvalClient`（RestClient → `http://rag-chat:8002`）、
`AgentEvalProperties`、`AdminAgentEvalController`（`/api/admin/agent-eval`）和 6 个 DTO。
`/runs` 限流 3 次/60s/用户，启动/停止写 `AGENT_EVAL_RUN` / `AGENT_EVAL_STOP` 审计；
结果 JSONL 的 `rows` / `summary` 保留 agent 结构，Java 不重复建模 claims/evidence。

**配置**：`itsmygo.agent.eval.url` / `key`，密钥默认复用 `AGENT_GRPC_KEY`，
Compose 默认 `AGENT_EVAL_URL=http://rag-chat:8002`。

**前端**：`/admin/agent-eval` 页面（菜单「智能体评测」）：用例多选、条数/重复/联网/
保留现场，启动确认，2s 轮询进度，汇总卡片、逐条结果表、claim/证据抽屉、Markdown 报告、
历史报告列表；刷新后能从 `/jobs` 恢复进行中的任务。新增「新建用例」弹窗，
自建用例写入 rag_helper 的 `output/eval/cases_custom.yaml`，立即参与评测。

**验证**：VM 上 Java 管理端真实启动 `hak180_temperature` 并完成（groundedness 0.6），
结果经 Java `/results/{name}` 回读；新建自建用例、重复 id 拒绝、自建用例真实跑完均通过；
浏览器实测页面、新建弹窗、详情抽屉与报告弹窗；前端 `npm run build` 通过。
新增 2 条控制器测试；本机 Docker 未启动，单测未执行（VM 端到端已覆盖）。

**部署注意**：联合部署时 agent-http 必须带 `docker-compose.itsmygo.yml` 重启，
否则它会脱离 `its-my-go-net`，Java 解析不到 `rag-chat`（本次已重新接入）。

### 2026-10-25 · Docker 一键部署与联合启动

**新增**：后端 `Dockerfile`（Maven 多阶段 → JRE 17）、`frontend/Dockerfile`
（Node 构建 → Nginx）、`frontend/nginx.conf`（`/api` 反代 backend、SSE 关闭缓冲、
200MB 上传上限）、根 `docker-compose.yml`、`.dockerignore`、
`deploy.sh` / `deploy.ps1`（唯一入口：自动生成 .env / 管理员 / 演示数据，
提供 up / down / logs / status / seed / reset）。

**地址分离**：`application.yml` 增加 `itsmygo.minio.public-endpoint`；
`StorageServiceImpl` 用 public endpoint 拼浏览器 URL。Compose 内
`ITSMYGO_MINIO_ENDPOINT=http://minio:9000`，public 取 `MINIO_PUBLIC_ENDPOINT`。

**联合部署**：backend 在 `its-my-go-net` 增加别名 `its-my-go-backend`；
Compose 的 agent 地址改用 `RAG_AGENT_GRPC_TARGET` / `RAG_AGENT_IMPORT_URL`；
frontend 通过 build args 接收 `VITE_TMAP_KEY`。

**验证**：`docker compose config` 通过。用「独立容器名 + 独立卷 + 备用端口」起冒烟栈实测：
MySQL healthy、Flyway 到 V29、backend `/api/health` 200、Nginx `/api` 反代 200、
bootstrap 管理员创建成功、seed 导入 44 个商品（修正 utf8mb4 后中文正常）、
上传测试图返回的 URL 用 `MINIO_PUBLIC_ENDPOINT` 且浏览器可 200 访问。
联合部署实测 Java → `rag-import` 上传 Markdown 并跑完导入、Java → `rag-agent`
gRPC 对话返回 SSE final；双向服务别名解析正常。
标准 Dockerfile 的 Maven/Node 基础镜像在本机 Docker Hub 受限，已用本地
`mvn package` + `eclipse-temurin:17-jre` 等价验证运行时，构建文件本身未改动逻辑。
全量测试 **251 条通过**。

### 2026-10-25 · 商户经营看板（M25）

**接口**：`GET /api/merchant/stats`，merchantId 只来自登录态；`MerchantStatsMapper`
所有 SQL 强制带 merchant_id，无新表。

**指标**：今日成交/订单、近 30 天 GMV/已支付订单/订单数/退款数/客单价、待发货、
待退款、在售商品、低库存 SKU；7 天趋势、热销 Top5、低库存 SKU 前 6、最近 5 单。

**页面**：商家后台默认进入 `/merchant/dashboard`，菜单新增「经营概览」；
KPI 卡片、趋势图、热销/低库存/最近订单三块。

**验证**：`MerchantStatsControllerTest` 2 条（本店聚合口径、顾客 403）；
端到端插入商品/订单实测页面并清理测试数据；前端构建通过。

### 2026-10-25 · 管理员治理（M24）

**bootstrap**：`AdminBootstrapRunner` 只在库中没有活跃 ADMIN 时创建
`BOOTSTRAP_ADMIN_*`，用户名已存在但不是 ADMIN 时拒绝自动提升。

**邀请**：V29 `admin_invitations`；管理员邀请普通顾客 → `PENDING_APPROVAL` →
另一位管理员批准 → `APPROVED` → 被邀请人接受 → `ACCEPTED`。token 32 字节随机、
只存 SHA-256、一次性、默认 24h；发起人不能自批；接受后重登生效。

**页面**：`/admin/invitations`（按用户名/昵称/手机号远程搜索顾客，发起/复制链接/批准/撤回）、
`/admin-invite`（接受）。
**审计**：发起/批准/撤回走 AOP；接受手动写 `ADMIN_INVITE_ACCEPT`。

**验证**：bootstrap 4 条、邀请 2 条单测；端到端实测并清理测试账号；全量 249 条通过。

### 2026-10-25 · 密码强度策略

**规则**：注册、修改密码的新密码必须 **8–64 位，且同时包含字母和数字**。
`RegisterRequest` / `ChangePasswordRequest` 均用 `@Pattern` 校验，前后端提示一致。
登录不重新校验强度，兼容历史账号；演示账号 `testuser` / `123456` 仍可登录。

**验证**：新增注册弱密码、改密弱密码各 1 条用例；前端构建通过。

### 2026-10-25 · 管理端知识库导入（M22）

**边界**：对接契约规定导入/管理端继续 HTTP + JSON（现见 `rag_helper/docs/architecture.md` §4、
`rag_helper/docs/requirements.md` §4），因此**不新增 gRPC RPC**；
浏览器只访问 Java，Java 带访问密钥代理到 rag_helper 8001。

**后端**：`AdminKnowledgeController` 四个接口（上传 / 文档列表 / 任务状态 / 撤回）；
`KnowledgeImportClient` 用 RestClient + JDK HttpClient 流式转发，支持 200MB PDF；
上传 / 撤回写审计，上传限流 5 次/60s。multipart 上限提到 200MB，
商品图在 `StorageServiceImpl` 单独保留 5MB。

**前端**：`/admin/knowledge` 页面 + 菜单；逐文件上传，按 taskId 轮询进度，
展示 PDF / MD 阶段、已导入文档表格与撤回二次确认。

**验证**：`AdminKnowledgeControllerTest` 3 条；实测文档列表 9 份、重复 PDF 正确查重、
中文文件名透传正常；前端构建通过。

### 2026-10-25 · AI 下单成功回复

**问题**：用户在聊天里确认订单草稿后，Java 创建订单并更新动作卡片，但 agent 没有
生成任何 assistant 消息，聊天里只剩卡片变化。

**修复**：`AgentActionServiceImpl.confirm` 在下单成功后调用 agent 内部事件
`order-confirmed`（payload：动作号 + 订单摘要），agent 侧 `order_confirmed_graph.py`
写一条「下单成功 + 订单号 / 应付金额」的 assistant 历史；**历史消息刻意不写
「当前待支付」这类会过期的状态**，状态以动作卡片和订单详情页为准；Java 侧通知失败只 warn，
不影响订单。前端 `AgentChatPanel.onActionUpdated` 在 `CREATE_ORDER` SUCCEEDED 后
重新拉历史，把这条回复显示出来。

**验证**：真实下单流程（奔图 P3030 ×1）确认后 1 秒内出现回复；刷新页面历史仍在；
agent 离线回归新增「下单确认回复」用例，全量 59 条 PASS。

### 2026-10-25 · 智能体执行条固定宽度

**问题**：智能体气泡宽度随回答内容长短变化，导致顶部「正在思考 / 执行过程」条
在流式输出时不断伸缩。

**修复**：`AgentChatPanel.vue` 的 `.agent-bubble` 由 `max-width: 88%` 改为
`flex: none; width: calc(100% - 34px); max-width: 88%`，气泡宽度固定，
执行条长度不再变化。浏览器实测从「正在思考…」到长工具步骤全程宽度一致。

### 2026-10-24 · 商户经营与商品运营（M19）

**范围**：商户列表经营列 + 详情抽屉；商品低库存 / 状态筛选、批量上下架、行内调库存；
看板低库存联动；V26 聚合索引。

**后端**：`AdminOperationsMapper` 批量聚合商户 30 天 GMV / 订单 / 退款与商品库存；
`AdminMerchantView` 增加统计字段；`GET /api/admin/merchants/{id}/operations` 返回
KPI / 7 天趋势 / 热销 Top 5 / 最近订单；商品列表支持 `status/lowStock`，
`PUT /api/admin/products/batch-status` 批量上下架并清缓存。

**前端**：商户页经营列与 `MerchantOperationsDrawer`；商品页状态 / 低库存筛选、
多选批量上下架、行内库存弹窗；Dashboard 低库存入口带 query。

**验证**：`AdminMerchantOperationsControllerTest` 1 条、低库存 + 批量上下架用例 1 条；
全量 236 条；浏览器实测商户抽屉、低库存筛选、批量栏与库存弹窗。

### 2026-10-24 · 用户管理与操作审计（M18）

**范围**：管理端用户列表 / 禁用启用；V25 `admin_audit_logs`；管理端写操作 AOP 审计；
前端用户页、审计页、菜单与路由。

**后端**：`AdminUserController/Service`、`AdminAuditController/Service`、
`AdminAuditAspect` + `@AdminAudit`；禁用后 evict 授权快照，旧 JWT 下一次请求 401；
最后管理员 `FOR UPDATE` 保护；审计记录操作人/动作/目标/结果/IP/UA/traceId，
审计写入失败不影响业务。

**前端**：`Users.vue`、`AuditLogs.vue`；用户页支持筛选/分页/禁用启用，
审计页只读筛选并展示 traceId；AdminLayout 菜单与 router 增加两项。

**验证**：`AdminUserControllerTest` 4 条、`AdminAuditControllerTest` 2 条；
全量 234 条；前端构建通过；浏览器实测用户页、禁用/启用审计记录与详情。

### 2026-10-24 · 日志与 traceId 体系

**范围**：新增 `logback-spring.xml`、`application-prod.yml`、`RequestIdFilter`；
开发控制台日志带 `traceId/userId`，prod 输出 JSON 文件并关闭 SQL 明细；
RabbitMQ 消费与定时扫描延续 traceId。

**验证**：prod 启动 `/api/health` 返回 `X-Trace-Id`，JSON 日志包含 `traceId/application`；
登录后 `/api/addresses` 日志带 `userId=3362`；prod 无 MyBatis SQL 明细；
开发控制台格式正常。管理端审计日志仍未建表，留待「用户与操作审计」阶段。

### 2026-10-23 · 催退款（M8 二期）

**范围**：`REFUNDING` 订单可在聊天里让买小购催商家处理退款；交互与催发货一致：
prepare 草稿 → 用户确认 → Java 内部事件 `urge-refund-confirmed` → agent 执行图调
Java 发送工具 → Java 重新校验退款中并以 AGENT 身份发商家消息 → agent 回复完成/致歉。

**后端**：`AgentActionType.URGE_REFUND`；Dtos `AgentUrgeRefund*`；`AgentActionServiceImpl`
抽出 `UrgeKind` 复用 confirm/execute/send；`prepareUrgeRefund` 仅 REFUNDING，
summary 带退款原因/申请时间，成功后 10 分钟冷却；`AgentToolController` 增加
`/internal/agent/actions/urge-refund` 与 `/send`。

**agent**：order-service 新增 `prepare_urge_refund`；新增 `refund_graph.py`
（发送 → 回复 → 保存）；`_run_internal_event` 支持两种事件；提示词与回归同步。

**前端**：`URGE_REFUND` 类型、摘要/结果、催退款卡片与刷新逻辑。

**验证**：新增 `AgentUrgeRefundControllerTest` 3 条；原催发货测试保持全绿；
agent 两个离线自测通过；前端构建通过。

### 2026-10-23 · 超时关单由 RocketMQ 迁移到 RabbitMQ

**范围**：删除 RocketMQ 依赖、gRPC 客户端、namesrv/broker/proxy/topic-init compose
与 broker.conf；改用 Spring AMQP + RabbitMQ 4-management，延迟用 TTL + 死信队列。
数据库扫描兜底、afterCommit 发送、`cancelIfExpired` 幂等逻辑保持不变。

**后端**：新增 `OrderTimeoutRabbitConfig`、`OrderTimeoutRabbitTopology`、
`RabbitMqOrderTimeoutSender`；重写 `OrderTimeoutConsumer` 为 `@RabbitListener`；
删除 `RocketMqConfig` / `RocketMqProperties` / `RocketMqOrderTimeoutSender`。

**部署**：新增 `docker-compose.rabbitmq.yml`（5672 / 15672，命名卷/网络）；
账号从 `.env` 的 `RABBITMQ_USERNAME/PASSWORD` 读取；`start.txt` 0.5 节改为 RabbitMQ；
旧的 RocketMQ compose 与容器/卷在验证后清理。

**验证**：新增 sender 2 条测试；全量测试通过；真实环境下单后 60 秒订单被 RabbitMQ
消费者取消。队列参数（TTL）变更需要先删延迟队列，见 §5.34。

### 2026-10-23 · 商品种子数据改为 rag_helper 手册型号

**范围**：`sql/seed-data.sql` 重写，商品全部来自 `rag_helper/doc` 的 44 份产品手册，
每个型号一件商品；分类调整为 8 个（新增「台式机」「平板电脑」，
移除没有对应手册的耗材 / 键鼠 / 存储 / 配件线材）。

**数据**：44 个商品、48 个 SKU；保留两件多规格演示商品 ——
奔图 P3030（套餐二选一）、MateBook B3-420（内存 × 硬盘四组合）。
导入时 MySQL 客户端必须带 `--default-character-set=utf8mb4`，否则中文入库乱码。

**验证**：商品列表、分类栏、商品详情（含 P3030 规格选择）浏览器实测正常；
导入后清 `its-my-go:category:tree` 并重启后端预热布隆过滤器。

### 2026-10-22 · RocketMQ 超时关单（M17，已被 RabbitMQ 迁移取代）

**范围**：下单后发 RocketMQ 延迟消息，默认 30 分钟未支付自动取消；保留数据库扫描兜底，
管理端手动入口不变。无 Flyway 迁移。

**后端**：
- `rocketmq-client-java:5.2.2`（gRPC，经 proxy 8081）+ `RocketMqConfig`；
  broker / namesrv / proxy 镜像 5.3.2。
- `OrderTimeoutPublisher` 在事务 `afterCommit` 发送；单条失败只 warn。
- `OrderService.cancelIfExpired(orderId, minutes)`：按 `id + PENDING_PAYMENT +
  created_at < NOW()-N` 查询，CAS 取消 + 回滚库存 / 券；重复消息幂等。
- `OrderTimeoutScanJob`：默认每 5 分钟，Redis SETNX 锁 + TTL，调现有 `cancelExpired`。
- 配置：`ORDER_TIMEOUT_*`、`ROCKETMQ_*`；测试 profile 关闭 MQ 与扫描。

**部署**：新增 `docker-compose.rocketmq.yml`（namesrv/broker/proxy/topic-init）、
`docker/rocketmq/broker.conf`；`start.txt` 增加 0.5 节；`.env.example` 增加变量；
`CLAUDE.md` 说明 RocketMQ 是本项目自有容器。

**验证**：新增 11 条测试；全量 223 条全绿；真实环境订单 778 在下单 60 秒后被 MQ 消费者
取消；关闭扫描、仅靠 MQ 也能关单；手动 `cancel-expired` 可清理存量。

**下一步（用户已选）**：用户与操作审计 → 商户与商品运营。

### 2026-10-22 · 订单与售后增强（M16）

**范围**：管理端订单筛选与 CSV 导出；退款记录（原因 / 申请时间 / 处理时间）；
顾客与管理端退款信息展示。**数据库 V24**（`V23` 已被发货地址占用）。

**后端**：
- `orders` 新增 `refund_reason` / `refund_applied_at` / `refund_handled_at`；
  迁移回填存量 `REFUNDING / REFUNDED` 订单。
- `applyRefund(userId, orderId, reason)` 记录原因与申请时间；同意 / 驳回写处理时间；
  再次申请清空上次处理时间；`status_before_refund` 收尾时清空（`LambdaUpdateWrapper`
  显式 `set(null)`，`updateById` 忽略 null）。
- `GET /api/admin/orders` 增加 `keyword`（订单号 / 收货人 / 电话 / 运单号）与
  `dateFrom` / `dateTo`（下单时间，含首尾）；`GET /api/admin/orders/export`
  按同条件导出 CSV，UTF-8 BOM + RFC 4180 转义，最多 5000 行。

**前端**：管理端订单页关键词 / 日期筛选、查询 / 重置 / 导出 CSV；
订单详情抽屉与顾客订单详情新增「退款信息」块；申请退款改为必填原因（≤200 字）；
`http.ts` 新增 blob `download()`。

**验证**：`OrderControllerTest` 30 条（含管理端筛选 + CSV 导出）通过；
Java 全量 **212 条全绿**；接口实测筛选 / 导出正常；浏览器实测筛选、导出、退款订单抽屉；
前端 `npm run build` 通过。

**下一步（用户已选）**：用户与操作审计 → 商户与商品运营。

### 2026-10-22 · 管理后台数据概览（M15）

**范围**：新增 `/api/admin/dashboard` 与 `/admin/dashboard` 默认页，
展示今日成交额 / 订单、待发货、待退款、待审核商户、低库存、近 7 天成交趋势与四块待办。

**后端**：`AdminDashboardMapper`（只读聚合 SQL）+ `AdminDashboardService`；
今日成交按 `paid_at` 且状态为 `PAID/SHIPPED/COMPLETED/REFUNDING`，低库存阈值 10；
无迁移。订单待办复用 `OrderService.pageForAdmin`，店铺名不 N+1。

**前端**：`views/admin/Dashboard.vue`；后台菜单第一项「数据概览」，
`/admin` 默认重定向到看板；指标卡 + SVG 折线趋势图（悬停提示）+ 待办列表，
点击跳对应管理页。

**验证**：`AdminDashboardControllerTest` 1 条；Java 211 条全绿；前端构建通过；
浏览器实测真实数据渲染正常。

**下一步（用户已选）**：订单与售后增强 → 用户与操作审计 → 商户与商品运营。

### 2026-10-22 · 订单状态文案改为待发货 / 待收货

`OrderStatus.PAID` 展示名从「已支付」改为「待发货」，`SHIPPED` 从「已发货」改为「待收货」；
枚举名、数据库存储值和接口 `status` 不变，无需迁移。顾客端订单 Tab 拆成
「待发货（PAID）」「待收货（SHIPPED）」，管理端 / 商家端状态列和筛选下拉同步。
后端测试断言已同步。

### 2026-10-22 · M8 催发货

**范围**：order-service 新增 `prepare_urge_shipment`；仅 `PAID` 未发货可催；
用户确认后 Java 触发 agent 执行图，agent 调 Java 发送工具，Java 校验后落库（原始实现为
AGENT 聊天消息，2026-11-08 改为商家站内通知，见 §6 最新记录）；
agent 再回复用户「已完成 + 代商家致歉」；10 分钟冷却；确认时重新校验状态。

**后端**：`AgentActionType.URGE_SHIPMENT`；prepare 只落 `PENDING_CONFIRM`，
confirm 用 CAS 防双击，只触发 agent、不直接发消息；发送工具
`POST /internal/agent/actions/urge-shipment/send` 用 tool ticket 鉴权，
`sendUrgeMessage` 原始实现调 `ChatService.sendAgentText` 写 AGENT 消息（2026-11-08 已改为
`NotificationService.notifyMerchant` 写 `URGE_SHIPMENT` 站内通知），
Redis 锁 + `finishExecution` CAS 防重复；`AgentGateway.internalEvent` 通过 gRPC metadata
触发 agent；平台自营店由管理员接收。无数据库迁移。

**前端**：`AgentActionCard.vue` 增加第三种卡片（标题 / 图标 / 「确认催发货」）；
聊天消息对 AGENT 显示「买小购 · 平台客服」；确认后对 `SUCCEEDED` / `FAILED` 都刷新 agent 历史，
显示完成或失败 + 致歉回复。

**rag_helper**：`order-service` 新增 `prepare_urge_shipment` 工具；新增
`shipment_graph.py`（`send_merchant_message → compose_reply → save_reply`）与
`urge-shipment-confirmed` 内部事件分支；离线检查 PASS。

**验证**：Java 210 条全绿（新增 `AgentUrgeShipmentControllerTest` 3 条，含 agent 回调发送工具）；
前端 `npm run build` 通过。浏览器实测订单 770：agent 收到内部事件并调用发送工具，
商家会话消息 `sender_type=AGENT`（2026-11-08 已改为商家站内通知，顾客—商家会话不再新增消息），
agent 聊天出现「催发货已完成 + 代商家致歉」，动作 SUCCEEDED，卡片隐藏。

### 2026-10-22 · 子智能体改名 order-query → order-service

rag_helper `613d696` 把子智能体注册名从 `order-query` 改为 `order-service`
（能力已从查订单扩展到地址、下单草稿、退款草稿）；Python 包与工具文件随后补改为
`order_service_agent` / `order_service.py`，`query_orders` 与 proto 字段不变。
ItsMyGo 文档与代码注释中的引用已同步。

### 2026-10-21 · M7.6 商家 / 平台发货地址

**范围**：商家和平台自营都能配置发货地址；发货时优先用商家坐标作为虚拟物流起点，
未定位时回退原虚拟转运中心池。

**数据库（V23）**：`merchants` 增加 `ship_province / ship_city / ship_district /
ship_address / ship_lng / ship_lat`。

**后端**：`ShipAddressRequest`；`MerchantService.updateShipAddress` 用
`LambdaUpdateWrapper` 写入（支持清空 null 坐标）；`PUT /api/merchant/ship-address`
（商家自设）与 `PUT /api/admin/merchants/{id}/ship-address`（平台代设，含 id=1）；
`ShipmentServiceImpl.createForOrder` 读订单所属商户，有坐标用 `<店铺名>发货仓`，
否则用原固定池。经纬度范围校验；老订单 merchantId 为空时不查商户。

**前端**：`utils/tencentMap.ts`（统一加载器 + Geocoder，脚本带 `libraries=service`）；
`ShipAddressDialog.vue`（省市区级联 + 详细地址 + 解析坐标 + 未定位提示）；
商家资料页新增「发货地址」区块，管理端商户列表新增「发货地」列和「发货地址」按钮
（平台自营行同样可用）。`LogisticsMap.vue` 改用统一加载器。

**验证**：Java 207 条全绿（新增发货地址起点、商家自设 / 清空 / 越权 2 条）；
浏览器实测两个入口的保存、回显、未定位提示和已定位区间；未改地址直接保存时坐标保留。
验证当天腾讯 Geocoder 日报额度用尽（status 121），坐标解析分支以失败提示验证，
「有坐标 → 商家发货仓」由后端测试覆盖。

**下一步**：M8 催办；`refund_applied_at` 改用 **V24**。

### 2026-10-21 · M7.5 虚拟物流

**范围**：发货生成虚拟运单；物流状态按时间推进，预计送达 = 实际送达；
订单详情页新增物流时间线与腾讯地图；agent 查订单能看到物流状态 / ETA。

**数据库（V22）**：`shipments`（order_id 唯一、carrier / courier / origin /
status / shipped_at / eta / delivered_at）。

**后端**：`ShipmentService` / `ShipmentServiceImpl`（固定池生成虚拟快递公司 /
快递员 / 发货仓；ETA = shippedAt + `itsmygo.logistics.delivery-minutes`；
阶段按秒推进；到点写 `delivered_at = eta`）；`OrderServiceImpl.doShip` 创建运单、
`doApproveRefund` 取消未送达运单；`GET /api/orders/{id}/logistics`；
老订单按 `shipped_at` 懒生成。`AgentOrderView` 增加 `logistics` 摘要，
Python order-service 工具输出物流状态 / ETA / 快递公司。

**前端**：`LogisticsPanel.vue`（状态、ETA、快递员、四段时间线）+
`LogisticsMap.vue`（腾讯地图 JS API GL：`TMap.Map` / `MultiPolyline` / `MultiMarker`，
Geocoder 解析地址 + 平滑曲线 + 按 progress 插值快递员；Geocoder 失败按城市中心兜底）；
订单详情页 30 秒轮询，送达 / 取消后停止；根目录 `.env.example` 增加
`VITE_TMAP_KEY`。

**验证**：Java **205 条全绿**（新增 `OrderLogisticsControllerTest` 3 条：
生成运单、ETA 到点即送达、未发货 / 越权）；浏览器两分钟演示
「已揽收 → 运输中 → 派送中 → 已送达（与预计送达时间一致）」；
未配腾讯 Key 时显示配置提示。

**下一步**：M8 催办；催退款还缺 `refund_applied_at`（用 **V24**，V23 已是发货地址）。

### 2026-10-21 · M11–M13 AI 导购与商品卡

**范围**：新增 AI 导购子 agent；商品搜索支持分类 / 价格 / 排序 / 销量 / 评分 / 库存；
关键词不足时语义检索；聊天里渲染商品卡并持久化到历史。

**Java**：`AgentCatalogService` 扩 `AgentProductSearchRequest`（keyword / categoryId /
priceMin / priceMax / sort / limit）；批量回填评价、店铺、分类；
`/internal/agent/catalog/products|all|categories` 三个内部接口；
`AgentProductView` 新增销量 / 评分 / 库存 / 店铺 / 分类 / 详情摘要；
proto 增加 `ProductCard`，`FinalEvent.products` / `HistoryMessage.products`。

**rag_helper**：新增 `product-guide` 子 agent（search_products /
semantic_search_products / list_categories）；`semantic_index` 用 DashScope embedding
+ 内存余弦（TTL 300s，关键词不足自动回退）；商品卡 ContextVar 收集，
`_merge_products` 去重、`_reconcile_reply_products` 按最终回复裁剪；
Mongo `chat_message.products` 存档并在 GetHistory 返回。

**前端**：`AgentProductCard.vue`（图片 / 价格 / 库存 / 销量 / 店铺 / 查看详情 /
让买小购下单）；`AgentChatPanel.vue` 在 final 与历史里渲染商品卡网格。

**验证**：Java **202 条全绿**（新增 AgentCatalogToolTest 2 条）；rag_helper 回归
**56/56**（新增导购工具、语义索引、商品卡往返、商品卡对账）；浏览器实测
「能做名片烫金的设备，预算 3000」→ 语义回退找到 HAK 180，商品卡与历史各 1 张。

**下一步**：M8 催办（仍跳过）或 M14 导购增强（对比 / 加入购物车）。

### 2026-10-21 · 动作卡片状态不随订单更新

**问题**：订单已经支付，买小购聊天框里的卡片标题还是「订单待确认」，
结果里还是「待支付」并挂着「去支付」。

**根因**：`agent_actions.result_json` 是执行时的快照，支付 / 发货 / 退款
不会回写；前端又只按动作状态渲染，标题固定写成「订单待确认」。

**修复**：
- `AgentActionServiceImpl.list` 批量回查 `orders`，用当前状态覆盖
  `result.orders[].status / statusLabel`（退款动作覆盖 `result.status`）
- 前端标题按动作状态切换（待确认 / 正在下单 / 订单已创建 / 下单失败…）；
  只有 `PENDING_PAYMENT` 才显示「去支付」，已完成卡片隐藏确认前的说明
- 已完成 / 已取消 / 已过期卡片默认隐藏；唯一例外是下单成功但订单仍待支付，
  保留卡片作为「去支付」入口，支付完成后自动消失
- `AgentChatPanel` 监听 `visibilitychange`，从订单页回来后重新拉动作
- 测试补「支付后 actions 返回 PAID」；浏览器实测三张卡变为
  「退款中 / 退款中 / 待发货」，支付后的去支付入口消失

### 2026-10-21 · 修复长执行流撑出聊天面板

**问题**：展开买小购的执行流后，偶发横向超出窗体。

**根因**：`ChatCenter` 的 `grid-template-columns: 300px 1fr` 中，`1fr` 的最小
尺寸是 min-content；执行流里的长 URL / 长 JSON / 无空格串把轨道撑宽，面板、
消息区、气泡按百分比跟着放大。

**修复**：改 `minmax(0, 1fr)`；面板 / 消息区 / 执行流链路补 `min-width: 0`；
执行流加 `overflow-x: hidden`、详情加 `max-width: 100%`。浏览器注入
400 汉字 + 600 无空格字母验证：气泡 712px、面板 854px、消息区 839px 不变，
执行流 200px 内部滚动；`npm run build` 通过。

### 2026-10-21 · M9/M10 智能下单与退款申请

**范围**：agent 能搜索商品、准备订单草稿、准备退款申请草稿；用户在聊天确认卡片
点击确认后，Java 才执行。M8 催办本轮按用户要求跳过。

**数据库（V21）**：`agent_actions`（action_no 唯一、payload / summary / result、
expires_at、target_id、状态机）。

**后端**：`AgentActionService` / `AgentActionServiceImpl`（prepare / confirm /
cancel / list）、`AgentCatalogService`（商品搜索 / 地址）、`AgentToolController`
增加内部准备接口、`AgentActionController`（浏览器确认，10 次/分钟）、
`AgentActionProperties`（enabled / expiry），下单复用 `OrderService.create`、
退款复用 `applyRefund`。下单在 prepare 时领提交令牌存 Redis，确认时消费；
退款按 `target_id` 幂等。

**前端**：`AgentActionCard.vue` 订单 / 退款两类卡片；`AgentChatPanel.vue` 在
`done` 与历史加载时拉动作，确认 / 取消就地更新；订单成功给「去支付」链接。

**Python**：`order-service` 子 agent 增加 `search_products` / `list_addresses` /
`prepare_order` / `prepare_refund`；共享 `its_mygo_client`；主 agent prompt 明确
「草稿不等于成功、必须让用户确认」。

**验证**：Java 200 条全绿（新增 `AgentActionControllerTest` 6 条）；rag_helper
回归 52/52（新增订单动作用例）；浏览器实测三张卡片、点击确认后生成新订单并出现
「去支付」；API 联调走通下单 → 支付 → 退款申请 → 订单变 REFUNDING。

**限制**：智能下单暂不支持优惠券；支付仍需在订单详情页完成。

**下一步**：M8 催办（可复用 `agent_actions`），或商家侧动作。

### 2026-10-21 · M7 真实订单查询接通（双仓库）

**范围**：买小购的 order-service 从固定 mock 换成 Java 的真实订单接口；
agent 能按订单号或最近订单查询**当前登录用户自己的**订单状态、商品、金额与物流单号。

**路线**：选 A（agent 回调 Java 内部接口），不是把订单预注入 ConverseRequest。
理由：后续下单 / 退款需要同步校验库存、地址、券，预注入给不了实时结果；
市面上 function calling / MCP 也是这个形状。详见 §6 下面的对比记录。

**Java**：
- `AgentToolTicketService`：每次 Converse 签发 `its-my-go:agent:tool-ticket:{uuid}`，
  Redis TTL 10 分钟；`AgentGrpcClient` 放 metadata `x-agent-tool-ticket`，**proto 未改**
- `AgentToolController` + `AgentOrderView`：`POST /internal/agent/orders/query`，
  只收 `{orderNo?, status?, limit?}`，票据解析 userId；响应**不含收货人/电话/地址**
- `OrderService.findForAgent`：按 `orderNo + userId` 或 `userId + status` 查，
  别人的订单返回空列表；`SecurityConfig` 放行 `/internal/agent/**`（票据是唯一凭证）
- 测试 +5：`AgentToolControllerTest` 4 条（本人可见、越权为空、最近订单限流、
  无效票据 401）+ `AgentControllerTest` 票据下发 1 条；全量 **194 条全绿**

**rag_helper**：
- 新增 `app/conf/its_mygo_config.py`（`ITS_MYGO_BASE_URL`，默认 8080）与
  `app/agent/tool_context.py`（ContextVar）
- `query_orders(order_no, status, limit)` 用 httpx 回调 Java；无票据 / HTTP 失败 /
  业务错误都降级成可读提示，不抛异常
- gRPC `_ident` 读 `x-agent-tool-ticket` → `run_main_agent(tool_ticket=...)` →
  worker 线程内设置 ContextVar；主 agent prompt 增加「订单信息只能来自工具返回、
  不许编造、目前只能查不能改」
- 回归新增「订单查询：票据与格式化」，**51/51 全绿**

**契约**：`proto/agent.proto` 不变；新增的是 `agent → Java` 的内部 HTTP 边，
已同步到 `rag_helper/docs/requirements.md` §4 与 `rag_helper/docs/architecture.md` §4，
以及两边 HANDOFF / README / implementation。

**E2E**：重启 8080 + 8003，用 `testuser` 问「我的订单现在都到哪一步了」——
执行流出现 `delegate order-service → tool query_orders`，final 返回 5 笔真实订单
（含店铺、金额、物流单号），且主动说明「只能查、退款/取消请去订单页」。

**坑**：见 §5.27，最要紧的是 ContextVar 不跨 `threading.Thread`，票据必须在
`run_main_agent` 的 worker 线程内设置。

**下一步**：M8 催办动作（催发货 / 催退款），按「提案 → Java 校验执行」做，
复用同一套票据与工具回调。

### 2026-10-20 · 客服执行流与图片展示修复

**问题**：展开执行流时内容无限拉长，把用户消息顶出可视区；召回图片没图号、
显示偏小且整行留白。

**修复**：
- 执行流摘要保持单行省略；展开列表 `max-height: 200px` + 内部滚动，
  `overflow-wrap: anywhere` 防横向撑破。
- 聊天区高度从 720px 提到 `min(860px, 100vh - 130px)`，最小 600px。
- 图片改为 `auto-fit minmax(240px, 1fr)` 网格、间距 12px、280px 高、
  `contain` 不裁切；左上角加「图 N」标号，图注在图下。
- assistant 气泡最大宽度放宽到 88%，`min-width: 0` 防止长内容撑破。

**验证**：14 张召回图片两列铺满、标号 图1–图14 正常；展开 14 步执行流时
列表内部滚动、页面无横向溢出，用户消息仍在可视区。type-check/build 通过。

### 2026-10-20 · 执行流折叠展示 + 历史执行流

**范围**：买小购的执行过程从“全部灰字铺开”改为默认一行、点击展开；
历史会话也能展开该轮的完整执行流。

**前端**：执行中显示转圈图标 + 最新一步（实时更新）；结束后显示
「执行过程 · N 步」；点击展开全部步骤，最新一步粉色高亮。
每条 assistant 消息独立记录展开状态；历史消息同样折叠。

**契约**：`proto/agent.proto` 的 `HistoryMessage` 增加 `repeated Trace trace = 5`
（加字段，向后兼容）；agent 的 GetHistory 从 `chat_message.trace` 读回，
Java 映射为 `traces[]`。重新生成 Python stub 时要修
`agent_pb2_grpc.py` 的导入为 `from app.agent.api.proto_gen import agent_pb2`，
否则 `ModuleNotFoundError: agent_pb2`。

**验证**：浏览器实测流式中“转圈 + 最新步骤”、结束后“执行过程 · 14 步”、
点击展开全部步骤；刷新后历史消息折叠行存在且可展开。Java 189 条测试全绿，
前端 type-check/build 通过。

### 2026-10-20 · 多用户客服会话治理（双仓库）

**范围**：让买小购的会话真正按用户隔离，并支持跨设备的历史会话列表。

**rag_helper**：
- `chat_message` 增写 `user_id` / `tenant_id`；新增 `chat_session` 集合
  （`session_id` 唯一，记录 owner、last_active_at）。
- `ensure_session_owner`：Converse / Stop / GetHistory 统一校验；
  owner 冲突返回 PERMISSION_DENIED；老消息缺 user_id 时首次认领补齐。
- `get_recent_messages` / `list_sessions` 支持 `user_id` 过滤；
  gRPC ListSessions/GetHistory 按 metadata 的 `x-user-id` 过滤。

**ItsMyGo**：
- `AgentGateway.sessions` + `GET /api/agent/sessions`；
  agent 结果再按 `agent_sessions` 过滤一次。
- 前端消息页加「历史」下拉，展示标题/条数，可切换会话；
  打开面板时优先恢复 localStorage 的会话，否则取最近一条；不再依赖单机 localStorage。

**测试**：rag_helper 历史模块自测新增“多用户会话归属”；ItsMyGo 新增
`sessionsOnlyReturnOwnedOnes`。ItsMyGo 全量 189 条全绿，前端 type-check/build 通过。

**联调**：merchantA 两个会话在历史下拉中可见并可切换；customer 账号的会话列表为空，
看不到 merchantA 的会话；customer 发首条消息后列表出现自己的会话。

### 2026-10-20 · M6 接入客服智能体「买小购」

**范围**：消息页的「买小购」从占位卡片变成真实客服：产品问答、执行流可见、
图片、用量、停止、历史恢复；Java 经 gRPC 调 rag_helper 8003，SSE 回浏览器。

**后端**：新增 `src/main/proto/agent.proto`（镜像契约）、grpc/protobuf 依赖与生成插件；
`AgentGrpcClient`、`AgentChatService`、`AgentController`（`/api/agent/converse|stop|history`）、
`AgentEventMapper`、`AgentSseSink`、线程池；V20 `agent_sessions` 做会话归属；
新会话由 Java 先生成 UUID 落库；SSE over POST；停止用 runId 调 Stop。

**前端**：`api/agent.ts` 用 fetch + ReadableStream 解析 SSE；
`AgentChatPanel.vue` 支持流式答案、灰色执行流、图片、usage、停止、新会话、
按用户 localStorage 恢复历史；卡片文案改为「商品咨询 · 执行过程可见」。

**测试 180 → 188**：新增 `AgentControllerTest` 5 条、`AgentEventMapperTest` 3 条。
全量 188 条全绿；前端 type-check/build 通过。
**联调**：启动 rag_helper gRPC 8003，`.env` 配 64 位 `AGENT_GRPC_KEY`；
浏览器实测：流式答案 + trace + usage、停止、刷新恢复历史、跨用户 404、
停掉 agent 显示 `AGENT_UNAVAILABLE`、恢复后正常。

**边界**：M6 不接真实订单（agent 的 order-service 仍是 mock），M7 再做 Java 订单查询接口。

### 2026-10-20 · 客服智能体更名为「买小购」

**范围**：客服智能体的对外名称由「掌柜智库」改为「买小购」，仓库内所有文案、
占位卡片、文档与 CLAUDE.md 已同步。外部 `rag_helper` 仓库尚未改动（需要时再同步）。

### 2026-10-20 · 后端 API 接口文档

**范围**：新增 `docs/api.md`，覆盖 `controller/` 下全部接口（当时 119 个，M6 后 122 个），
包含统一响应、认证与角色、分页、枚举、公共 DTO、各域接口清单、聊天 SSE 事件、
限流汇总与上传约束。

**维护约定**：新增/修改接口时同步更新 `docs/api.md`；README 的文档表已加入该文件。

### 2026-10-20 · 客服智能体前端占位卡片

**范围**：仅前端。顾客、商家、管理后台三个消息中心的会话列表顶部固定「买小购」卡片，
所有登录用户可见；点击进入 `.../messages/agent` 占位面板。

**实现**：`ConversationList` 增加置顶 agent 卡片；`AgentChatPanel.vue` 提供按角色的
欢迎语、建议问题和禁用输入框；`ChatCenter` 识别 `agent` 路由参数并切换面板。
**不调用后端、不改数据库**，M6 接入时替换为真实会话与 SSE。

**验证**：三个角色分别确认卡片存在、可选中、路由为对应 `.../agent`，输入框禁用。

### 2026-10-20 · 顶栏动态角标

**范围**：消息、领券中心、购物车都显示数量角标，数量为 0 时隐藏。

**实现**：消息继续用 SSE 的 `chatStore.unreadTotal`；新增 `stores/badge.ts`
维护「可领券数（`!claimed`） + 购物车数量之和」，30 秒轮询（后台标签页跳过），
并在加购、购物车增删改、领券后立即同步。匿名用户也能看到可领券数量。

**验证**：浏览器实测领券后角标 2→1、加购后购物车角标出现、移除后隐藏、
管理员发消息后消息角标实时 +1。

### 2026-10-20 · 平台管理员接管平台自营店消息

**范围**：平台自营商品恢复「联系卖家」入口；管理员在管理后台
`/admin/messages` 以商家身份处理 merchant_id=1 的会话。

**后端**：`startConversation` 允许平台自营店（owner 为 NULL）；新增
`/api/admin/chat/**`（列表/详情/消息/发送/已读/未读）只暴露 merchant_id=1 的会话；
平台自营店的消息推送给全部正常状态管理员，顾客已读回执也发给管理员；
管理员 SSE 连接计入平台自营店在线状态；管理员仍不能使用顾客侧聊天接口。

**前端**：`ChatCenter` 增加 `admin` 模式；`/admin/messages` 页面与菜单未读角标；
管理员顶栏「消息」指向 `/admin/messages`；商品/店铺/订单页对平台自营店恢复联系入口
（管理员自己浏览时不显示）。

**测试 178 → 180**：新增平台自营店管理员收/发/已读、管理员不能访问普通商家会话。
全量 180 条全绿。

**浏览器实测**：平台自营商品「联系卖家」→ 会话自动带商品卡 → 管理员后台看到未读并回复 →
顾客端显示回复；管理员 SSE 连接后顾客端显示「在线」。

### 2026-10-19 · 在线聊天与私信留言

**范围**：顾客 ↔ 商家按店会话；商家只能回复、不能主动私信；管理员不参与。
文本 + 图片 + 商品卡 + 订单卡；SSE 实时推送；未读角标、已读回执、在线状态、离线留言。

**数据库（V19）**：`conversations`（唯一键 customer+merchant、双方未读/已读指针、
最后消息预览）+ `messages`（sender_type 含 AGENT、content_type、卡片 JSON 快照）。

**后端**：`ChatService` / `ChatServiceImpl`、`ChatController`（`/api/chat`）+
`MerchantChatController`（`/api/merchant/chat`，无创建会话接口）；
`ChatTicketService`（Redis 票据）、`ChatStreamRegistry`（SSE 连接 + 在线状态）、
`ChatHeartbeatJob`（25 秒心跳）；发消息/已读原子 SQL，推送挂 afterCommit；
卡片由服务端按 ID 生成快照，图片只收 `chat/` 前缀。

**前端**：`stores/chat.ts`（EventSource 生命周期 + 角标 + 事件订阅）、
`components/chat/*`（ChatCenter / 会话列表 / 聊天窗口 / 气泡 / 输入框）、
`/user/messages` 与 `/merchant/messages`；商品详情 / 店铺页 / 订单详情加「联系卖家」，
顶栏与商家菜单加未读角标，移动端单栏切换。

**测试 167 → 178**：新增 `ChatControllerTest` 11 条（会话幂等、权限、消息校验、
卡片归属与快照、未读/已读、分页补齐、票据一次性）。全量 178 条全绿。

**浏览器实测**：商品页「联系卖家」自动发商品卡 → 顾客发文本 → 商家 curl 回复
在顾客页通过 SSE 实时出现 → 商家未读角标与已读回执 → 订单卡片点击跳订单详情 →
聊天图片上传与渲染 → 商家 SSE 在线/离线状态 → 移动端单栏切换。

### 2026-10-19 · 领券中心移到顶栏主导航

**范围**：领券中心是公共功能，不属于用户个人范畴。入口从登录后的用户抽屉面板
移到顾客顶栏主导航（「领券中心 / 购物车」），匿名用户也能直接进入；用户面板只保留
「我的优惠券」。

### 2026-10-19 · 商家 Logo 改为上传

**范围**：入驻申请页与商家店铺资料页的 Logo 从手填 URL 改为图片上传。

**后端**：`StorageService.uploadMerchantLogo` 存 `merchants/` 前缀、限 2MB；
新增 `POST /api/merchant-apply/logo`（任意登录用户可用，按用户限流 20/分钟），
解决申请人尚无 `MERCHANT` 角色、不能走 `/api/merchant/files/upload` 的问题。

**前端**：`ImageUpload` 从 `views/admin/components` 移到共享 `components/`，
新增 `apply` 模式；`Apply.vue` 用 `apply`、`Profile.vue` 用 `merchant`。
提交入驻申请成功后 `router.replace('/')` 回主页，刷新不会停在申请页。

**验证**：后端 167 条测试全绿，前端 `vue-tsc` 通过。

### 2026-10-19 · 多商户平台改造

**范围**：单商户自营 → 多商户平台。商家自助申请 + 平台审核；商品归属店铺；
跨店购物车按店拆单、分别支付；商家后台（商品 / 订单 / 店铺券 / 评价 / 资料）；
平台监管（商户审核、分类、全平台商品 / 订单 / 券 / 评价）。
**不做**佣金、分账、商家结算/提现、商家子账号、关注店铺。

**数据库（V16–V18）**：`merchants` + 默认商户 id=1 + `users.merchant_id`；
`products` / `orders` / `reviews` 加 `merchant_id`（存量回填 1）；
`coupons` / `user_coupons` 加可空 `merchant_id`（NULL=平台券）。

**后端**：角色加 `MERCHANT`；`AuthIdentityService` 按数据库实时算权限（60 秒缓存，
审核/禁用时 evict），旧 token 不再保留越权；商家商品 / 订单 / 券 / 评价接口全部按
token merchantId 过滤；购物车视图带店铺信息；`OrderServiceImpl` 按店分组拆单，
券在扣库存前全局预校验，Redis 预扣与令牌归还挂事务回滚回调；
`CheckoutView` 保留旧字段兼容测试；公开店铺、平台商户审核、平台/店铺券、商家评价接口。

**前端**：`/shop/:id` 店铺主页与商品详情店铺卡片；购物车 / 结算按店分组、每店选券；
`CheckoutResult` 多订单分别支付；订单与券展示店铺；`/merchant` 商家后台
（商品 / 订单 / 店铺券 / 评价 / 资料）复用 admin 组件（`merchant` prop 切 API）；
`/admin/merchants` 商户审核 + 各页店铺列/筛选。

**测试 148 → 167**：新增 `MerchantApplyControllerTest` 10、`MerchantProductTest` 4、
`OrderSplitTest` 4、`MerchantReviewTest` 1。全量 167 条全绿。

**浏览器实测**：顾客申请入驻 → 平台通过 → 商家后台建商品/SKU → 店铺页与详情店铺卡片；
跨店购物车两组 → 每店选券 → 提交生成 2 个子订单 → 分别支付 →
商家只看/只发本店订单，平台看全量；商家禁用后旧 token 被拦、店铺页 404。

**决策变更**：`decisions-ecommerce.md` §1.1/§1.2/§1.7 已同步为多商户定位，
并记录「佣金/分账/结算仍不做」。

### 2026-10-19 · 顾客端订单操作入口：取消 / 确认收货 / 申请退款

**范围**：订单详情页按状态显示操作按钮，复用后端已有接口，前端只加 API 封装与交互：

- 待支付：立即支付 / 取消订单
- 待发货：取消订单 / 申请退款
- 待收货：确认收货 / 申请退款
- 已完成：申请退款
- 退款中 / 已退款 / 已取消：无操作

按钮显隐与后端 `OrderStatus.cancellable()` / `refundable()` 口径一致；
取消、退款、超时取消都会回滚库存并退回未过期优惠券。所有操作带二次确认，
成功后直接用返回的 `OrderView` 更新页面，失败则重新拉取真实状态。

**验证**：浏览器完整走了两条链路 ——
① 新建待支付订单 → 取消 → 状态「已取消」；
② 新建订单 → 支付（待发货，出现取消/退款）→ 管理端发货（待收货，出现确认收货/退款）
→ 确认收货（已完成，出现退款与评价入口）→ 申请退款（退款中，无操作）
→ 管理端同意退款（已退款）。前端 `vue-tsc` 与 `vite build` 通过。

**顺带**：新增项目根目录 `start.txt`，把中间件/后端/前端的启动命令与常见问题整理成清单。

### 2026-10-18 · 用户中心后续：收藏 / 足迹 / 评价 / 优惠券

**范围**：收藏、浏览足迹、商品评价（含管理端隐藏）、满减优惠券
（领券中心 / 下单抵扣 / 取消退款退券），以及用户中心四个新子页。

**数据库（V13–V15）**：

- V13 `user_favorites`、`user_footprints`（按商品去重，只保留最近 100 条，`viewed_at` 用 `DATETIME(3)`）
- V14 `reviews`（`uk_order_item_id`，一个订单项只能评一次）
- V15 `coupons` / `user_coupons`（领取时快照条款；`uk_user_coupon` 每人一张；
  `uk_used_order` 一单一张），`orders` 加 `original_amount` / `discount_amount` /
  `user_coupon_id` / `coupon_name`，存量订单回填 `original_amount = total_amount`

**后端新增**：`FavoriteService` / `FootprintService` / `ReviewService` / `CouponService`
及对应 Controller；商品公开评价 `GET /api/products/{id}/reviews` + `/summary`；
管理端 `AdminCouponController` / `AdminReviewController`。
`OrderServiceImpl` 接入优惠券：`CreateOrderRequest.couponId`、下单后条件更新券为 USED、
取消/退款/超时取消统一 `restoreCoupon`；`OrderItem` 加 `reviewed` 并由 `ReviewMapper`
批量回填。`SecurityConfig` 只精确放行 `GET /api/coupons`。

**前端新增**：用户中心 `Favorites` / `Footprints` / `Coupons` / `Reviews`、
`CouponCenter`（`/coupons`）、`ReviewDialog`；商品详情加收藏按钮与评价区块、
加载成功上报足迹；订单页与订单详情加「评价」入口、显示优惠金额；
结算页加优惠券选择与抵扣；管理端加「优惠券管理」「评价管理」两页。
顶栏用户面板加收藏 / 我的优惠券 / 领券中心入口。

**决策变更**：`decisions-ecommerce.md` §1.7 原把「优惠券」列为明确不做，
本轮按用户要求解禁，已同步修改并注明变更记录；秒杀/拼团仍不做。

**测试 114 → 148**：新增 `FavoriteControllerTest` 4、`FootprintControllerTest` 6、
`ReviewControllerTest` 8、`CouponControllerTest` 9、`OrderCouponTest` 7。全量 148 条全绿。

**浏览器实测**：详情页收藏 → 用户中心收藏列表出现；浏览商品 → 足迹页按时间倒序且去重；
管理端建「满100减20」→ 领券中心领取 → 结算页选中后应付 329→309 →
下单后券变已使用 → 管理端取消超时订单 → 券恢复未使用；
完成订单后提交 5 星评价 → 商品详情显示 5.0 分/1 条 → 管理端隐藏后商品详情消失、
我的评价显示「已隐藏」。

**已知缺口**：顾客端仍没有取消订单 / 确认收货 / 申请退款的按钮（后端接口都有），
本轮验证评价链路时是用管理端 + SQL 把测试订单推到 `COMPLETED` 的；下一轮补。

**验证留下的演示数据**：开发库里有一条启用中的「满100减20」券（已领 1/5）、
一笔已完成订单（760）及一条可见评价；不需要可在管理端停用券/隐藏评价。

### 2026-10-18 · 管理端前端完成（分类 / 商品 / SKU / 订单）

**范围**：`/admin` 独立外壳 + 分类树 CRUD、商品列表/新增/编辑/传图/上下架、
规格与 SKU 编辑器、订单列表/详情/发货/退款审核/取消超时订单。
管理端**直接套 Element Plus 默认样式**；**不做商品硬删除**，只做上下架。

**访问控制**：`meta.requiresAdmin` + 守卫读 localStorage 的 role；
未登录跳登录并回跳，非管理员提示后回首页。顾客用户面板里仅在 ADMIN 时显示「管理后台」。
管理员靠 SQL 提权，**提权后必须重新登录**（JWT 里的 role 不会变）。

**后端新增**：`PUT /api/admin/products/{productId}/skus/{skuId}/stock`
（`AdjustSkuStockRequest` + `ProductSkuMapper.compareAndSetStock` + `ProductSkuService.adjustStock`）。
原因见 §5.22：多规格商品的已有 SKU 库存原本没有任何接口能改。
条件更新防丢更新，成功后刷 SKU 行 / 商品汇总 / Redis 三处。

**前端新增**：`api/admin.ts`、`utils/orderStatus.ts`、`views/admin/`（3 个页面 +
商品表单、SKU 编辑器、库存调整、订单抽屉、图片上传 5 个组件）；`App.vue` 在
`/admin` 下隐藏顾客顶栏。`vite.config.ts` 的代理目标支持 `API_TARGET` 环境变量
（验证时 8080 被别的会话占着，用 8081 跑了一遍）。

**测试 109 → 114**：`ProductSkuControllerTest` 新增 5 条（库存三处一致、CAS 过期被拒、
跨商品 SKU 404、负库存 400、顾客 403）。全量 114 条全绿。

**浏览器实测**：未登录 `/admin` 跳登录并回跳；分类新增/子分类/删除约束/父分类排除自身后代；
商品新增（自动默认 SKU）、编辑、多规格时价格库存禁用、上下架后顾客端不可见；
SKU 编辑器加规格生成组合、改价/改值后库存保住（25/30）、库存调整 CAS、删 SKU 二次确认；
订单筛选、详情抽屉、发货填单号、退款驳回/同意、取消超时未支付订单。

**清理**：验证用的测试商品已从库和 Redis 键里删掉；测试订单走完了
支付 → 发货 → 退款/取消的完整链路（属测试数据）。

### 2026-10-18 · 手机号校验按主流口径补齐

收货地址和用户资料里的手机号改成按大陆口径校验：`^1[3-9]\d{9}$`（1 开头、第二位 3-9、共 11 位），
和淘宝/京东一致，**只收手机号、不接座机**（地址表单里的「手机号或座机」提示一并改掉）。

前端 `el-form` 同一条正则即时提示，后端 `@Pattern` 兜底；个人资料的手机号是选填，空串放行。
地址与资料各补了一条测试（非法号码 400、空号码允许），共 **109 条**。

### 2026-10-18 · 地址表单改成省市区级联 + 可输入筛选

省 / 市 / 区从自由输入改成级联的 `el-select filterable`：选省后市跟着换、选市后区县跟着换，
也可以直接输入过滤（输「广东」只剩「广东省」）。

**数据**：没引 npm 包，从 `modood/Administrative-divisions-of-China` 取了民政部行政区划
（31 个省级），压成 `{省:{市:[区县]}}` 放在 `frontend/src/data/china-area.json`（约 47KB，去掉了编码）。
编辑老地址时，城市/区县若不在数据集里（直辖市的「北京市」在数据里叫「市辖区」），
会保留原值成一个选项，不会被清空 —— 这条有浏览器实测。

### 2026-10-18 · 用户中心：订单 / 地址 / 资料 / 改密 / 头像

**范围**：用户要「完整的用户中心」，经两轮确认，本轮先做骨架 + 订单 + 地址 + 资料（含头像），
收藏 / 足迹 / 优惠券 / 评价体系留到后续（其中「待评价」在没有评价表之前只是已完成订单的入口）。

**数据库**：`V12__user_avatar.sql` 给 `users` 加 `avatar`，schema 到 **v12**。

**后端新增**（`UserController` `/api/user/*`）：

- `GET/PUT /profile` —— 昵称、手机号。只更新传进来的字段，不把整条 User 写回去
- `PUT /password` —— 校验旧密码，**失败返回 400 而不是 401**（401 会让前端自动登出）
- `POST /avatar` —— `StorageService.uploadAvatar`，对象进 MinIO 的 `avatars/`，
  按用户限流 10/分钟、单独限 2MB；`LoginResponse` 顺带带上 avatar
- `GET /api/orders` 加 **status 参数**（逗号分隔），一个接口撑起订单页的六个 Tab
- `PUT /api/addresses/{id}/default` —— 独立的设默认接口，幂等

**前端**：`/user` 嵌套路由 + 守卫；四个子页；地址表单抽成公共组件
（结算页和地址管理页共用）；头像用 `el-upload` 的 `:http-request` 自定义上传
（默认 action 绕过 axios 会丢 JWT）。

**测试 95 → 107 条**：新增 `UserProfileControllerTest`（8 条，头像用 `@MockitoBean` 替掉
StorageService，不依赖 MinIO）、`AddressControllerTest` +3、`OrderControllerTest` +1。

**浏览器验证**：未登录访问 `/user/orders` → 跳登录并回跳；订单 Tab 筛选（待付款 5 单、
待评价带提示）；地址新增/编辑/设默认/删除；改昵称后顶栏与 localStorage 同步；
头像上传后 MinIO、库、页面三处一致；改密后强制跳登录，旧密码登录失败、新密码成功。

**顶栏用户区**（同日后补）：登录后是「圆形头像 + 昵称」，**鼠标移上去向下滑出抽屉面板**
（订单 / 地址 / 资料 / 改密 / 退出），移开收起；窄屏收起昵称。

### 2026-10-18 · 购物车页，结算接上购物车来源

**购物车页**（`views/Cart.vue` + `/cart` 路由）：勾选 / 改数量 / 移除 / 去结算。
失效行（下架、库存不够、规格被删）照常显示但选不了、并写明原因；
金额只算「勾选且可买」的行。后端每个写操作都返回整份 `CartView`，前端直接换状态。

**结算页支持两种来源**：带 `?productId=...` 是立即购买，不带就是从购物车结算 ——
后者提交时**不传 `items`**，后端按购物车勾选行下单并清空它们（这套后端本来就有，
这次只是把前端入口补上）。

**验证**（浏览器真走了一遍）：未登录进购物车 → 跳登录并带 `redirect=/cart`；
勾选联动金额（478 → 149）；改数量（1 → 2，小计和合计同步变）；
移除有二次确认、删完显示空状态；结算页只带勾选行（×2、298）；
提交后订单页显示规格快照，购物车只剩**没勾选**的那件。

### 2026-10-16 · 首页几处打磨（品牌专区 / 搜索 / 滚动加载）

- **品牌专区**：首屏改三栏（190px 品类栏 | 轮播 | 240px 品牌区），
  7 个品牌是**硬编码**的、只挑了商品名里真实出现过的词，点进去走关键词搜索
- **顶栏搜索框接上了**（之前一直是摆设），和 URL 的 `keyword` 双向同步；
  筛选条件（分类 + 关键词）统一下沉到 URL
- **商品列表改滚动加载**：去掉分页器，`IntersectionObserver` + 底部哨兵，
  `rootMargin: 200px` 提前触发；用「已拿到数 vs 总数」判断还有没有下一页
- **内容区 1200 → 1440**：1680 宽的屏上两侧空白从各 240px 降到 120px，商品网格 5 列变 6 列
- **卡片**：缩略图改 `aspect-ratio: 1/1`（原来写死 160px，卡片宽度是弹性的，所以不是正方形）；
  去掉卡片上的加购按钮，点进详情再买

### 2026-10-16 · 商品 SKU：多规格 + 每规格独立价格库存

**起因**：用户要给商品加「可供商户编辑的商品属性选择栏」（详情页那种
「款式：云宝 / 珍奇」）。确认按**完整 SKU** 做 —— 每个规格组合独立价格、独立库存；
管理端前端不做，顾客端详情页要做。

**动手前先探了三条链路**（库存与缓存、购物车与订单、商品 CRUD 与测试），
摸清「按 productId 建立的四处」：Redis 库存计数器、详情缓存、布隆过滤器、条件更新 SQL。
方案经 Plan agent 设计与复核后才开工。

**数据库（V9 / V10 / V11）**：

- V9 建 `product_specs` / `product_spec_values` / `product_skus`，并**给存量商品回填默认 SKU**
- V10 `cart_items` 加 `sku_id`，唯一键 `uk_user_product` → `uk_user_sku`
- V11 `order_items` 加 `sku_id` + **`spec_text` 快照**

**关键设计**：`spec_value_ids`（升序逗号分隔）作规格组合的规范键、落成唯一索引 ——
关联表表达不了「值集合唯一」。`products` 的 price/stock/sales 退化成汇总值，
列表页分页因此**零改动**。

**后端**：`ProductSkuService`（整组覆盖保存，**按组合键匹配以保住库存**）、
`ProductSkuMapper`（SKU 级条件更新）、`StockService` 改成 SKU 粒度并新增批量
`currentSkuStocks`（一次 multiGet）、详情与库存接口带上 SKU 列表。

**前端**：详情页规格选择栏（选中联动价格/库存/图片）、加购与立即购买带 `skuId`、
列表页多规格显示「¥19.8 起」且按钮变「选规格」、订单页显示规格快照。

**新增测试 19 条**（共 95）：`ProductSkuControllerTest` 7、`SkuCartTest` 5、
`SkuOrderTest` 5、`SkuStockConcurrencyTest` 2 —— 最后那条专门盯
「同商品两款互不串扰」，这是 SKU 化新引入的风险。

**踩的坑见 §5.21**（直插库的商品没 SKU、`reload` 传错 id）。
**种子数据也更新了**：HDMI 线配了长度三选一、键鼠套装配了颜色 × 版本四组合 ——
前端才有东西可看。

**验证**：浏览器里真走了一遍 —— 选规格后价格 129→149、库存 88→4 件跟着变，
加购、立即购买、下单、订单里显示「颜色:白色;版本:静音版」；
回查数据库确认**只扣了那一款**（4→3），另外三款纹丝不动。

### 2026-10-16 · 测试改用独立的库和 Redis db

**起因**：用户要求「搞个测试库」，解决的正是上一条里记的 §5.20（测试和开发共用一个库，
开发库导了种子数据后 5 条测试失败；反方向则是并发测试往开发库里写数据）。

**做法**：

- 建库 `its_mygo_test`（utf8mb4 / `utf8mb4_0900_ai_ci`，与 `its_mygo` 一致），授权给 `tsuk1`
- `src/test/resources/application.properties` 里写一句 `spring.profiles.active=test`
  —— **刻意不用测试类上的 `@ActiveProfiles`**：两个并发测试类不继承 `ApiTestBase`，
  用注解一定会漏掉谁
- `src/test/resources/application-test.yml` 覆盖数据源，并把 Redis 指到 **db 1**
- CI 的 `MYSQL_DATABASE` 跟着改成 `its_mygo_test`（CI 只跑测试，建这一个库就够）

**为什么 Redis 也要分 db**：库存计数器、商品缓存都按**商品 id** 命名，
两个库的自增序列各走各的，早晚撞到同一个 id。

**效果**：本地 76 条全绿（之前 5 红），**连跑两次稳定**，跑完开发库数据一条没少。
顺带改正了 §4.3 中间件表格里两处 `its-mygo` 的笔误（正确写法是 `its-my-go`）。

### 2026-10-16 · 立即购买 + 结算页 + 订单详情

**起因**：用户要在商品详情页「加入购物车」旁边加一个「立即购买」。

**先确认了语义**：主流电商（淘宝 / 京东）的「立即购买」是**跳过购物车直达确认订单**。
所以后端下单接口得支持两种商品来源，而不是「前端先加购再结算」——
后者会让购物车里出现用户没主动加过的记录。

**后端**：`CreateOrderRequest` 加可选 `items`。为空 → 从购物车勾选项下单并清空这些行；
传了 → 「立即购买」，**完全不碰购物车**。两种来源在 Service 里归一到同一个 `OrderLine`，
之后共用库存扣减、快照、令牌那一整套，唯一的分叉就是最后那句「要不要清购物车」。
**新增测试 3 条**：不动购物车、超库存被拒、中途失败要回补 Redis 预扣。

**前端**：详情页加「立即购买」按钮（实心 / 描边拉开层级）；新增 `Checkout.vue`
（选地址 + 内联新增地址 + 商品清单 + 提交）、`OrderDetail.vue`（订单信息 + 支付）、
`api/address.ts`、`api/order.ts`。链路是
详情页 → `/checkout?productId=X&quantity=N` → `/order/:id`。

**顺带修了一个真 bug**（详见 §5.19）：两个并发测试的 `@AfterEach` 用
`xxxMapper.delete(null)` 清数据，在 MyBatis-Plus 里那等于 `DELETE FROM 整张表` ——
跑一次测试就把开发库的订单、购物车、地址全抹掉。改成按本次测试的 `createdUserIds` 删。

**验证**：浏览器里真走了「未登录点立即购买 → 跳登录 → 回跳 → 结算 → 新增地址 → 下单 → 支付」
全流程；另外用接口确认**立即购买前后，购物车里那条商品和它的库存纹丝不动**。

**当时的遗留**：§5.20 —— 测试和开发共用一个库。**当天晚些就解决了**，见下一条。

### 2026-10-16 · M5 前端续：商品详情页 + 登录注册

**新增页面**：`ProductDetail.vue`（左图右信息 + 实时库存 + 加购）、
`Login.vue`（登录 / 注册同页签切换）。

**新增前端基建**：

- `stores/user.ts` —— 登录态的 Pinia store。凭据存 localStorage
  （`its-my-go:token` / `its-my-go:user`），**`api/http.ts` 是这两个 key 的唯一归属地**
- `api/cart.ts`、`api/auth.ts`
- `components/ProductImage.vue` —— 无图占位从列表页抽出来，列表 / 详情两处共用
- **401 自动登出**：`http.ts` 收到 401 就清凭据并广播事件，store 监听后同步内存状态。
  没有这一步，用户会卡在「顶栏显示已登录、但每个操作都报错」的状态里

**顺带接上的**：列表页卡片的「加入购物车」按钮（上一轮留下的空壳，点了没反应）
与卡片点击进详情。

**改了一处工具链**：`vite.config.ts` 的端口改成读 `PORT` 环境变量（没设时仍是 5173），
`.claude/launch.json` 开 `autoPort` —— 为了在浏览器里验证时不和**另一个会话已经占着 5173**
的 dev server 撞车。

**验证**（浏览器里真跑过一遍）：登录 → 带 `redirect` 回跳 → 加购 → 查购物车接口确认数据落库
→ 退出登录；另外看了商品不存在时的空状态。**前端仍无自动化测试。**

### 2026-10-16 · M5 前端起步：工程骨架 + 商品列表页

**先讨论了设计再动手**（用户明确要求"探讨一下前端设计"）：

- **一个工程还是两个** → 选一个（顾客端 `/` + 管理端 `/admin` 路由区分），
  两端共用 TypeScript 类型和 axios 封装
- **TypeScript 类型怎么对齐后端** → 手写（十几个 DTO，量不大）
- **订单列表缺明细** → 顺着这个问题聊了真实电商的做法：**1 条查订单 + 1 条 IN 查明细 +
  内存分组**，而不是 `JOIN ... LIMIT`（那会分页错乱，因为 LIMIT 限制的是 JOIN 后的行数）。
  已按这个改掉 `pageForCustomer`，加了 `previewLimit` 参数和 `itemCount` 字段，
  并补了测试验证「3 个订单只发 1 条明细 SQL」
- **配色** → 做了 [docs/color-preview.html](docs/color-preview.html) 三方案对比，
  用户选了「浅粉做面 + 深粉做点」

**产出**：Vite 8 + Vue 3.5 + TS 5.9 + Element Plus 2.14 + Pinia + Vue Router 的骨架；
`theme.css` 色板（含 Element 主题覆盖）；axios 封装；商品列表页；
种子数据（8 个商品，型号取自 rag_helper 手册语料）。
**目前还没有前端自动化测试。**

**踩了两个坑**（记进 §5.16 / §5.17）：TypeScript 7 生态没跟上、Git Bash 传中文乱码。

### 2026-10-16 · M4 支付与售后完成

**数据库**：`V8__payment.sql` —— 新建 `payments`（含 `uk_order_id` 唯一索引）、
`orders` 加 `status_before_refund` → schema 到 **v8**

**新增代码**：`entity/Payment`、`mapper/PaymentMapper`；
`OrderStatus` 加 `REFUNDING` / `REFUNDED` 两个状态；
`OrderMapper.compareAndSetStatus`（条件更新）；
`OrderServiceImpl` 的 `pay` 落流水、`applyRefund` / `approveRefund` / `rejectRefund`、`cancelExpired`；
Controller 加 4 个接口。

**新增测试 10 条**（共 70 个全绿）：`OrderControllerTest` 加 8 条（支付流水、退款全流程、
驳回回退、未支付不能退款、不能重复退款、顾客不能审批、超时取消、新单不被误伤），
新增 `PaymentConcurrencyTest` 2 条（**并发支付**、**并发取消**）。

**修了两个真 bug**（都记进了 §5）：

1. **状态流转不原子** —— 原先「读出来判断 → 写回去」两步之间有窗口。
   M3 时后果不明显，M4 加了支付流水后变成真资损：**并发取消会执行多次 `restoreStock`，
   库存凭空多出来**。改成 `WHERE status = 期望值` 条件更新。
   **变异验证证明了这条防线必要**：去掉条件更新后并发取消测试立刻失败（1 个成功变 5 个）
2. **数据库和应用差 8 小时** —— MySQL 容器跑 UTC、应用跑 UTC+8，
   刚下的订单被超时任务当成「已经 8 小时」立刻取消。
   用 `SET PERSIST time_zone='+08:00'` 统一了时区；超时判断也改成用数据库的 `NOW()` 做基准

**还学到一个测试教训**（§5.15）：并发测试要挑**没有唯一索引兜底**的场景 ——
我最初的并发支付测试被 `uk_order_id` 掩盖成"通过"，根本没测到状态机。

### 2026-10-15 · 配上 GitHub Actions CI

`.github/workflows/test.yml`：每次 push / PR 在全新 Ubuntu 上跑 `./mvnw test`，
用 `services` 起 MySQL 与 Redis（端口映射到 localhost，正好与应用配置一致，
**应用配置一行都没改**）。公开仓库，Actions 免费。

**跑通之前踩了三个坑**（都记进了 §5）：

1. `bitnami/minio:latest` 已从 Docker Hub 下架（manifest unknown）
2. 换官方 `minio/minio` 也不行 —— **MinIO 2025 年停止了官方镜像与二进制的公开分发**
   （Docker Hub 返回 denied、`dl.min.io` 返回 410 Gone）。
   最终让 `StorageServiceTest` 在 CI 跳过（57/60），本地仍全跑
3. **`./mvnw` 报 Permission denied** —— Windows 的 git 不记录可执行位，
   用 `git update-index --chmod=+x mvnw` 修索引里的模式（而不是在 CI 里 chmod 绕过）

README 顶部加了徽章：CI 状态（**真实**，来自 GitHub 自家域名）+ Stars + Last commit
+ 技术栈。**CI 徽章的意义在于它是真的** —— 点进去能看到每次跑了什么、耗时多久、日志长什么样。

### 2026-10-15 · 接口限流

**注解式**（`@RateLimit` + AOP + Redis Lua 固定窗口）：注册按 IP 5/分（防批量注册）、
登录按 IP 10/分（**防密码爆破**）、下单按用户 10/分、上传按用户 20/分。
带总开关 `itsmygo.ratelimit.enabled`（出事可一键止血）。

**踩了两个坑**（都记进了 §5）：

1. **Boot 4 把 `spring-boot-starter-aop` 改名成了 `spring-boot-starter-aspectj`**
   —— 这是本项目遇到的第四个 Boot 4 模块化差异
2. **`AuthControllerTest` / `AddressControllerTest` 没继承 `ApiTestBase`**（M1 写的，
   基类 M2 才有），基类的清理对它们从来没生效过。加了限流才暴露出来：
   这两个类的用例累积注册计数，跑几个就撞 429。
   排查绕了很久 —— 「单独跑通过、全量跑失败」很容易误判成顺序或残留问题

**解法**：把清限流计数放进 `customerToken` / `adminToken` 这些实际打认证接口的 helper 里，
比依赖 `@BeforeEach` 可靠。试过但没用的：`@ActiveProfiles` + `application-test.yml`、
`@TestPropertySource` 标抽象父类（上下文缓存的表现不如预期）。

**新增 `RateLimitTest` 3 条**，共 **60 个测试全绿**（连续跑两次验证稳定）。
**高并发清单到此清空。**

### 2026-10-15 · 防重复提交（下单幂等）

清单里最要紧的一项 —— 连点两次会生成两笔订单、扣两次库存，是真实资损。

**方案**：一次性提交令牌。`GET /api/orders/token` 领，`POST /api/orders` 带上，
服务端 **`DEL` 原子消费**（返回 1 放行、返回 0 拒绝）。
选它的理由：`DEL` 本身原子，**不需要额外加锁**；
而「请求内容 hash」会误杀用户真想买两次的合法场景。

三个细节：令牌 key 带 userId（别人的用不了）、消费放在业务逻辑之前、
**业务失败要归还令牌**（否则用户遇到「库存不足」改完数量就没法重试了）。

**新增测试 4 条**（共 57 个全绿）：同令牌重放被拒且只扣一次库存、令牌绑用户、
失败后令牌仍可用、无令牌被拒。

⚠️ **前端接下单时必须先领令牌** —— `POST /api/orders` 现在强制要求 `token` 字段。

### 2026-10-15 · 库存拆独立接口 + 布隆过滤器可重建

用户提出两个问题，本轮解决：

**① 库存显示滞后** → 新增 `GET /api/products/{id}/stock`，**数据源是 §3.8 那个库存计数器**
（下单 DECRBY、取消 INCRBY，本来就在实时维护），读它一次库都不用查。
详情接口里的 `stock` 也换成这个实时值。

⚠️ **引入了一个新同步点**：管理员改库存（`ProductServiceImpl.update`）必须
`stockService.reload(id)`，否则计数器还是旧值。**这个 bug 是测试抓出来的** ——
`updateInvalidatesCacheImmediately` 报 `expected: 5 but was: 10`。

**② 布隆过滤器漏手工插库的商品** → `ProductBloomFilter.rebuild()` 全量重建
（按主键游标分批 + 临时 key + `RENAME` 原子切换）、管理端手动接口、`@Scheduled` 每天兜底。

**新增测试 3 条**（共 53 个全绿）：库存实时性（详情与独立接口都要实时）、
管理员改库存立刻可见、重建后能认到手工插库的商品。

### 2026-10-15 · 加 Cache-Aside 缓存（商品详情 + 分类树）

**先讨论了方案**：用户问「能不能用 Redisson 读写锁保证双写一致性」，
结论是**不该用** —— 每次读要付 3 次 Redis 往返（把缓存的收益吃掉了）、
写锁会阻塞所有读、而且**锁只缩小窗口不根除不一致**（删缓存失败照样脏）。
最终选了业界主流的 Cache-Aside。

**新增**：`common/RedisCacheHelper`（读：互斥锁保护回源；写：`evict` 删缓存；TTL 带抖动）；
商品详情缓存（10 分钟）+ 分类树缓存（30 分钟，管理端那份不缓存）。

**新增测试 `CacheAsideTest`（3 条）**：第二次读走缓存（三次读只查一次库）、
**改完立刻读到新值**（验证缓存被删而不是等 TTL）、分类变更后树缓存失效。

**当天踩了三个坑**（都记进了 implementation §3.10）：
缓存不参与事务回滚（测试互相污染）、布隆过滤器不覆盖手工插库的商品、
以及「库存变动不失效详情缓存」这个**刻意保留**的取舍。

顺带清掉了数据库里两条测试残留的分类数据。

### 2026-10-15 · 补缓存穿透与雪崩防护

用户点名要的另两项（击穿已在同日早先补完）：

- **穿透** → `common/ProductBloomFilter`：Redis bitmap 自实现布隆过滤器
  （不用 Guava 本地版 —— 多实例各存一份且重启即丢）。
  6 个 hash 函数走一条 Lua 脚本，`BIT_SIZE = 2^20`。
  集成点：`ProductServiceImpl.create` 增量加入 + `ApplicationRunner` 启动预热。
- **雪崩** → 库存 TTL 从固定 30 分钟改为 **±5 分钟随机抖动**。

新增 `CacheProtectionTest`（3 条）：不存在的 ID 数据库零查询、存在的不被误挡、TTL 确实有抖动。
**47 个测试全绿**。

**踩坑**：Lua 里写 `ARGV[#ARGV + 1]` 取最后一个参数是**越界**（会得到 nil），
正确的是 `ARGV[#ARGV]`；后来改成把 TTL 放 `ARGV[1]`，语义更清楚。

### 2026-10-15 · 补缓存击穿防护（M3 收尾）

用户提出：「虽然是练手项目但也要考虑高并发」。据此给库存缓存的加载加了互斥锁。

**改动**：`StockServiceImpl.loadIfAbsent` 从「查一下没就写」改成
**SETNX 抢锁 + 双重检查 + 未抢到者自旋等待**；
新增 `StockCacheBreakdownTest`（20 并发断言数据库只被查 1 次）。

**做法**：临时去掉互斥锁跑了一次测试，确认会失败（`expected: 1 but was: 20`），
再恢复 —— 证明这个测试真的能测出击穿，不是白跑的。

**同时立下的规矩**：本项目**即使是练手项目也按高并发标准做**，
缓存/并发相关选型不因「反正没流量」而降低要求。

**顺带纠正**：此前文档里写的「数据库乐观锁」措辞不准确 ——
实际用的是**条件更新**（`WHERE stock >= ?`），与乐观锁的区别见 implementation §3.8。

### 2026-10-15 · M3 购物车与下单完成

**数据库**：`V6__cart.sql`（cart_items，含 `uk_user_product` 唯一索引）、
`V7__order.sql`（orders + order_items）→ schema 到 **v7**

**新增代码**：`entity/CartItem`、`entity/Order`、`entity/OrderItem`、
`entity/OrderStatus`（**状态机集中在这一个枚举里**）；
`service/StockService`（Redis Lua 原子预扣）；
`service/CartService`、`service/OrderService` 及其 impl；
`ProductMapper` 加 `deductStock` / `restoreStock` 两条条件更新 SQL；
`CartItemMapper` 加 `addQuantity`（`ON DUPLICATE KEY UPDATE`）；
`controller/CartController`、`OrderController`、`AdminOrderController`

**新增测试（+15，共 43 个全绿）**：`CartControllerTest`（6 条）、
`OrderControllerTest`（8 条，含订单快照与非法流转）、
**`StockConcurrencyTest`（1 条，10 买家并发抢 5 件，恰好 5 成功）**

**踩坑**：本次没踩硬坑（一次跑通）。但有两条**规矩**要记住：
Redis 不在事务里（§5.7）、订单快照不能 join 商品表（§5.8）。

**当天开工前**：`mysql` 容器又处于 stopped 状态，按 §4.3 自检拉起（这是第二次了）。

### 2026-10-13 · Service 层改为接口 + 实现类

按国内主流分层重构：**接口留在 `service` 包，实现移入 `service.impl` 并标 `@Service`**，
Controller 注入接口类型（Spring 自动匹配实现）。5 个 Service 全部改造，测试 28 个仍全绿。

顺带确认资源命名前缀统一为 **`its-my-go`** —— 文档、配置、MinIO 里的 bucket 本来就都是
这个写法，只有一处测试常量误写成 `itsmygo`（已修正）。

另外修掉 pom 里重复声明的 `spring-boot-starter-web`（**Maven 对重复依赖是直接报错
`must be unique`，不是警告**）。

### 2026-10-13 · M2 商品与分类完成

**新增依赖**：`mybatis-plus-jsqlparser`、`io.minio:minio:8.5.17`

**数据库**：`V3__user_role.sql`（users 加 role）、`V4__category.sql`、`V5__product.sql`
→ schema 到 **v5**

**新增代码**：`entity/Category`、`entity/Product`、对应 Mapper；
`service/CategoryService`（内存组树，避免按层查库）、`service/ProductService`、
`service/StorageService`（MinIO 上传 + 懒初始化 bucket + 公开读策略）；
`controller/` 六个（顾客端 CategoryController / ProductController，
管理端 AdminCategoryController / AdminProductController / AdminFileController）；
`config/MyBatisPlusConfig`、`config/MinioConfig`；
`security/` 全面支持 role（CurrentUser 加字段、JWT 带 role、过滤器转 `ROLE_xxx` authority）

**新增测试（+14，共 28 个全绿）**：`ApiTestBase`（基类，提供顾客/管理员 token）、
`CategoryControllerTest`（5 条）、`ProductControllerTest`（6 条）、
`StorageServiceTest`（3 条，含**上传后 URL 可匿名读取**的验证）

**踩坑**：MyBatis-Plus 分页拆包（§5.3）、MinIO 8.6.0 的 KMP 空壳问题（§5.4）；
另外自己犯过一次 YAML 重复顶级键的低级错误（写 `application.yml` 时又开了一个 `spring:`）

**当天开工前**：`mysql` 容器处于 `Exited (137)`（停摆 21 小时），按 §4.3 自检拉起

### 2026-10-12 · M1 账号体系完成

**新增依赖**：`spring-boot-starter-security`、`spring-boot-starter-validation`、
`jjwt-api` / `jjwt-impl` / `jjwt-jackson`（0.13.0）

**新增代码**：`config/SecurityConfig`、`security/`（CurrentUser / JwtService /
JwtAuthenticationFilter）、`service/AuthService`、`service/AddressService`、
`controller/AuthController`、`controller/AddressController`、`entity/Address`、
`mapper/AddressMapper`、`dto/`（4 个请求响应体）；`db/migration/V2__address.sql`

**新增测试（+10，共 14 个全绿）**：
`AuthControllerTest`（6 条：注册登录链路、无 token 401、坏 token 401、
重复用户名、密码错误、参数校验）、
`AddressControllerTest`（4 条：本人 CRUD、**越权访问返回 404**、默认地址唯一、未登录 401）

**配置**：`.env` 增加 `JWT_SECRET`（HS256，随机生成）；`application.yml` 增加 `itsmygo.jwt.*`

**踩坑**：Jackson 3 包名变更（§5.2）；`GlobalExceptionHandler` 需要
`Result.fail(ResultCode, String)` 重载

### 2026-10-12 · M0 骨架完成

**新增依赖**：`spring-boot-starter-web`、`spring-boot-starter-data-redis`、
`mybatis-plus-spring-boot4-starter:3.5.17`、`mysql-connector-j`、
`spring-boot-starter-flyway`、`flyway-mysql:12.4.0`、`lombok`、
`spring-boot-starter-webmvc-test`（测试用）

**新增代码**：`common/`（Result / ResultCode / BizException / GlobalExceptionHandler）、
`entity/User`、`mapper/UserMapper`、`controller/HealthController`；
`db/migration/V1__init.sql`（建 `users` 表）

**新增测试（4 个，全绿）**：
`MyBatisPlusCompatibilityTest`（CRUD）、`SharedRedisTest`（连通性 + 前缀 + TTL）、
`HealthControllerTest`（Web 层 + 统一响应）、`ItsMyGoApplicationTests`（上下文）

**配置调整**：`application.properties` → `application.yml`；凭据移入 `.env`（已 gitignore）；
`.gitignore` 增加 `.env` 排除规则

**踩坑**：Spring Boot 4 模块化（见 §5.1）—— 两条：Flyway 要换官方 starter、
`AutoConfigureMockMvc` 换了包路径

### 2026-10-12 · 立项与准备

- Maven 下载被截断（`Unexpected end of file from server`）→ 配阿里云镜像解决（§4.2）
- `JAVA_HOME` 指向 JDK 8 → 改到 `jbr-17.0.14`（§4.1）
- GitHub 公开仓库建好：https://github.com/Tsuki11111/ItsMyGo
  （账号下已有一个同名空私有仓库，由用户在 IDEA 里创建后改为公开）
- 需求分析 + 技术选型定稿 → `docs/decisions-ecommerce.md`
- 启动共用 `mysql` 容器，建 `its_mygo` 库并授权 `tsuk1` 账号
- 确认复用共用中间件的方案与命名约定（§4.3、§4.4）
