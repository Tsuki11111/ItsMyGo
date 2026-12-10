# 架构选型 · 一次买够（ItsMyGo）

> **本文定位**：回答「**选了什么、为什么选它、整体长什么样、契约怎么对接**」。
> 「要做什么、做到什么程度」在 [docs/requirements.md](requirements.md)；
> 「具体怎么实现、代价是什么」在 [docs/implementation.md](implementation.md)（代码的镜像）；
> 「当前状态 / 坑 / 操作」以 [HANDOFF.md](../HANDOFF.md) 为准；
> 接口清单与字段见 [docs/api.md](api.md)；部署见 [docs/deployment.md](deployment.md)。
>
> 跨仓库：客服智能体的契约源码是 `rag_helper/proto/agent.proto`，
> 契约说明见 `rag_helper/docs/architecture.md` §4，对接前提见
> `rag_helper/docs/requirements.md` §4。
>
> 归并说明：原 `docs/decisions-ecommerce.md`（已于 2026-11-05 删除，原文可用 `git log` 查）
> 的技术选型、中间件约定与对接契约并入本文；
> 需求、验收、范围外、里程碑并入 [docs/requirements.md](requirements.md)。

---

## 0. 文档定位与权威关系

| 问题 | 看哪里 |
|---|---|
| 要做什么 / 验收标准 / 范围外 | [docs/requirements.md](requirements.md) |
| 选了什么技术、为什么、整体架构、契约对接 | **本文** |
| 每个机制具体怎么实现 | [docs/implementation.md](implementation.md) |
| 现在做到哪、有哪些坑、怎么操作 | [HANDOFF.md](../HANDOFF.md) |
| 接口清单、请求 / 响应、限流 | [docs/api.md](api.md) |
| 部署、端口、联合启动、生产 VM | [docs/deployment.md](deployment.md) |
| gRPC 契约字段 | `rag_helper/proto/agent.proto`（字段源码即权威） |

**冲突时的优先级**：状态与坑以 HANDOFF 为准；实现细节以 implementation 为准（本文与之冲突时
以实现为准并回头修本文）；契约以 rag_helper 的 proto 为准；需求与范围以 requirements 为准。

---

## 1. 系统总览

### 1.1 形态：一个 Java 单体 + 一个外部 agent

```
浏览器 ──HTTPS──> Java 单体（登录 / 权限 / 业务 / 页面 / SSE 转发）──gRPC──> 买小购 agent（rag_helper·8003）
                                                  ▲                              │
                                                  └──── 内部 HTTP + X-Agent-Ticket ┘
                                                        （agent 反向回调 Java 查数据 / 发消息）
```

- **浏览器只跟 Java 说话**：页面、接口、SSE 全部由 Java 提供；浏览器不直连 agent。
- **Java 是 gRPC 调用方**：`Converse` 的 server streaming 事件原样转成 SSE。
- **agent 只在内网**：只允许本单体访问；反向调用走 `/internal/agent/**`，凭证是 Java 签发的
  短期票据（模型不参与身份）。
- **单实例**：Java 与 agent 都是单实例；多实例的已知债见 requirements §6。

### 1.2 三条边界（来自 rag_helper，本仓库不能自行更改）

1. 浏览器只跟 Java 说话；
2. agent 服务只在内网、只允许本单体访问；
3. 知识库导入与智能体评测是 agent 的管理端行为，由 Java 管理端代理，浏览器不直连 agent。

### 1.3 部署形态

| 形态 | 用途 | 入口 |
|---|---|---|
| 本机开发 | 改代码，复用本机共用 MySQL / Redis / MinIO | 后端 8080 + 前端 5173 |
| Compose 全栈 | 新克隆 / 演示 / 内网部署 | `./deploy.sh` → 8088 |
| 联合部署 | 与 agent 一起跑 | `rag_helper/deploy.sh joint` |
| 生产（演示） | 内网 VM（DHCP、离线镜像包、图片同源） | `http://10.176.144.106:8088` |

端口 / 环境变量 / 离线部署细节见 [docs/deployment.md](deployment.md)。

---

## 2. 技术栈与选型理由

| 层 | 选型 | 为什么选它 | 被否 / 代价 |
|---|---|---|---|
| 后端形态 | **Spring Boot 4.1.1 单体**（单模块 Maven） | 练手项目要的是业务建模与 gRPC 接入，不是分布式治理；单模块构建快、心智负担低 | 不拆微服务；多实例问题留到需要时再说 |
| Web 栈 | **Spring MVC**（不用 WebFlux） | gRPC 走阻塞 stub，事件流用 `SseEmitter`；同步链路调试简单 | 高并发 I/O 不如 WebFlux，但本项目不是 I/O 瓶颈 |
| ORM | **MyBatis-Plus 3.5.17** | SQL 可控（库存条件更新、复杂聚合），分页 / CRUD 少写样板 | 已实测 Boot 4.1.1 兼容；分页拦截器需**手动注册**，见 HANDOFF §5.3 |
| 数据库 | **MySQL 8**（复用共用容器） | 本机已有且多项目共用；事务与条件更新是库存真相 | 库 `its_mygo` / 测试库 `its_mygo_test` 分离 |
| 缓存 | **Redis 7**（复用共用容器） | 库存预扣、缓存三防、限流、令牌、票据都靠它 | 共用实例是 `volatile-lru`：**所有 key 必须带 TTL**，前缀 `its-my-go:` |
| 表结构迁移 | **Flyway 12.4.0** | 迁移可追溯、测试库自动建表；不用 `ddl-auto` | 必须用 `spring-boot-starter-flyway`（Boot 4 模块化，见 HANDOFF §5.1）；脚本只增不改 |
| 安全 | **Spring Security 7.1 + JWT（jjwt 0.13.0）** | 无状态、前后端分离友好 | **JWT 里的 role 不能当权限**：只放 userId，角色按库实时推导（见 D10） |
| 对象存储 | **MinIO 8.5.17**（复用共用容器） | S3 兼容，商品图 / 头像 / 聊天图统一 | 8.6+ 的 okhttp 5 元数据空壳问题，固定 8.5.17（HANDOFF §5.4） |
| 消息队列 | **RabbitMQ 4**（本项目自有容器） | 超时关单用 TTL + 死信延迟队列，避免逐消息 TTL 的队头阻塞 | 从 RocketMQ 迁移而来（Boot 4 生态 + 运维更轻）；数据库扫描做最终兜底 |
| gRPC 客户端 | **原生 `grpc-java` + `protobuf-maven-plugin`** | Boot 4 没有官方 starter；原生可控 | 版本必须用 `grpc-bom` 锁死，否则运行时 `NoSuchMethodError`（HANDOFF §5.26） |
| 前端 | **Vue 3 + Vite + TypeScript + Element Plus + Pinia** | 前后端分离、组件生态成熟 | 无前端自动化测试，手工走查 + build |
| 流式 | **SSE（`SseEmitter`）** | 浏览器侧只需单向推送；gRPC 事件流 → SSE | SSE 带不了 Authorization：聊天用一次性票据换 SSE（见 D12） |
| 部署 | **Docker Compose + 离线镜像包** | 一键起全栈；内网 VM 不能拉 Docker Hub | 生产是演示环境，见 deployment.md 的缺口表 |
| 日志 | **SLF4J + Logback**（Boot 默认；prod 用 logstash JSON encoder，dev 控制台 UTF-8） | 单模块不引入额外日志框架；JSON 便于将来接采集；traceId 由 MDC 统一注入 | 不引入 ELK / Loki / Prometheus（演示环境无集中平台）；详见 §3.8 与 implementation §3.28 |
| 报表导出 | **手写 CSV（UTF-8 BOM）+ EasyExcel 4.x** | CSV 零依赖、Excel 用户可直接打开；EasyExcel 流式写、API 比裸 POI 简单 | 新增一个依赖（间接带 POI）；只支持同步导出 + 5000 行上限，大数据量需换异步任务（D52） |

**Boot 4 的四个结构化差异**（动手前必读）：自动配置拆成独立模块、Jackson 3 包名 `tools.jackson`、
MyBatis-Plus 分页插件拆包、`spring-boot-starter-aspectj` 改名。详见 HANDOFF §5.1–§5.4、§5.9。

---

## 3. 总体架构

### 3.1 组件与端口

| 组件 | 宿主机端口 | 说明 |
|---|---|---|
| 前端（Vite / Nginx） | 5173 / 8088 | 开发用 Vite，部署用 Nginx（同源反代 `/api`、商品图、`/rag-images`） |
| 后端（Java） | 8080 | REST + SSE；`/internal/agent/**` 只在内网 |
| MySQL / Redis / MinIO | 3306 / 6379 / 9000·9001 | 本机共用容器（本项目不另起） |
| RabbitMQ | 5672 / 15672 | 本项目自有（`its-my-go-rabbitmq`） |
| agent（rag_helper） | 8001 / 8002 / 8003 | 导入 / HTTP·评测 / gRPC；联合部署时走 `rag-*` 别名 |

### 3.2 一次下单的数据流（M31 起目标形态：D1 半同步占位 + 异步补账）

> M31 之前是单事务同步链路（Redis 预扣 + DB 扣库存 + 订单/明细/券落库一起提交）。
> 两段式已于 **2026-11-06 落地**（实现细节见 implementation §3.36、验收见 HANDOFF §6）；
> `itsmygo.order-create.async=false` 时退回同步补账，行为与旧链路一致。

```
浏览器 → POST /api/orders（带提交令牌）
  ── 同步段（一个事务）──
  → Security：JWT → AuthIdentityService 推导 role/merchantId
  → OrderService：校验令牌 → 校验商品/SKU/店铺/券 → 按 store 分组拆单
      → StockService：Redis Lua 预扣（挡流量）
      → 写 orders（status=CREATING，金额/收货快照）+ order_items（快照）
  → 事务提交后发 MQ「订单已创建」事件（事件含订单 id、下单行快照、购物车行 id）
  → 返回 CheckoutView（订单状态「创建中」）

  ── 异步段（MQ 消费，一个事务）──
  → DB：UPDATE product_skus SET stock = stock - ? WHERE stock >= ?（最终真相）+ 商品汇总
  → DB：优惠券条件占用（markUsed）
  → DB：按快照 id 清空本次下单的购物车行
  → DB：orders CAS CREATING → PENDING_PAYMENT
  → 提交后：为每张订单发 RabbitMQ 延迟消息（30 分钟超时关单）
  → 任一步失败：回滚 + Redis 预扣回补 + 券回滚 + 订单置 CREATE_FAILED（写原因）
```

超时未支付：延迟队列到期 → `cancelIfExpired`（状态 + `NOW()` 幂等）→ 回滚库存与券；
MQ 不可用时 `OrderTimeoutScanJob` 兜底。`CREATING` 超时由新的扫描任务兜底（重投事件，
仍失败则失败补偿）。

### 3.3 一次客服问答的数据流

```
浏览器 → POST /api/agent/converse（SSE）
  → Java：校验登录 → 签发工具票据 → gRPC Converse(authorization, x-user-id, x-agent-tool-ticket)
  → agent：输入护栏 → 主 agent 编排 subagent → 必要时回调 /internal/agent/**
  → Java：事件流（start/trace/delta/usage/final/error）逐条转 SSE
  → 前端：渲染执行流 / 正文 / 商品卡；动作卡按 sessionId 从 Java 拉取
```

动作类：agent 只 `prepare` → Java 落 `agent_actions` → 用户点确认 → Java 用快照执行 →
触发内部事件（`order-confirmed` / `urge-*-confirmed`）→ agent 写一条 assistant 消息。

关注类（M32）：催办成功 / 用户明确要求「有进展告诉我」→ Java 落
`agent_actions(ORDER_WATCH, PENDING)` → 订单状态提交后发 `OrderStatusChangedEvent` →
`AgentOrderWatchService` → 内部事件 `order-watch-fired` → agent 按订单快照模板写一条
assistant 消息；退款完成另发 `AGENT_FOLLOWUP` 通知。关注单 7 天过期，删除会话即取消。
前端在会话打开且非流式时每 **10 秒**刷新一次历史；通知链接
`/user/messages/agent?sessionId=…` 直接选中对应会话。

### 3.4 模块划分

包结构、每层的类清单与职责见 [HANDOFF.md](../HANDOFF.md) §3.1；
每个机制的具体实现见 [docs/implementation.md](implementation.md)。
本文只保留「分几层、各层边界」，不重复类清单。

### 3.5 售后领域模型与状态机（M30）

**模型**（V31 迁移，详见 requirements §2.5）：

| 表 | 关键字段 | 说明 |
|---|---|---|
| `after_sales` | `after_sale_no`(唯一)、`order_id`、`merchant_id`、`user_id`、`type`、`status`、`reason_code`、`reason_text`、`images`(JSON)、`apply_amount`、`refund_amount`、`reject_reason`、`return_tracking_no/carrier`、`review_deadline`、各时间戳 | 一次售后诉求的完整生命周期 |
| `after_sale_items` | `after_sale_id`、`order_item_id`、`quantity`、`refund_amount` | 支持按项、按数量部分退款 |
| `after_sale_reasons` | `code`(唯一)、`label`、`sort`、`status` | 平台维护的原因字典 |
| `orders` | 新增 `refunded_amount` | 已退金额累计；等于 `total_amount` 即整单退完 |

**状态机**（服务层唯一入口 + CAS 条件更新，禁止散落判断）：

```
PENDING_REVIEW ─同意(REFUND_ONLY)──────────> REFUNDED
      │   └──同意(RETURN_REFUND)──> WAITING_RETURN ──买家填单号──> RETURN_SHIPPED
      │                                                              │
      │                                                     商家确认收货 → REFUNDED
      ├──驳回(必填理由)──> REJECTED（可再次申请）
      └──买家撤销──> CANCELLED
```

**金额口径**：项金额 = 订单项单价 × 退款数量；优惠按订单**等比分摊**
（`项小计 × totalAmount / originalAmount`），尾差归最后一次退款；
**券只在订单全部退完时退回**，部分退款不退券；无运费字段。

**超时处理**：`AfterSaleScanJob`（`@Scheduled` + Redis 锁，复用订单超时扫描的模式）——
商家 48h 未审核自动同意；退货寄出 7 天未确认自动确认收货并退款。两个值都可配
（`itsmygo.after-sale.*`），不引入 RabbitMQ（售后量小、规则可能频繁调，扫描更灵活）。

**与旧整单退款的关系**：旧接口/旧状态（`REFUNDING`/`REFUNDED`）保留不动，新售后单独立推进；
两者都调用同一套补偿（库存/券/支付流水），补偿逻辑抽成按订单项的方法，避免两套实现。

### 3.6 下单异步补账的模型、状态机与 MQ 拓扑（M31 / D1）

**状态机**（`orders.status` 增加两个值，其余状态机不动）：

```
CREATING ──异步补账成功──> PENDING_PAYMENT ──支付──> PAID → SHIPPED → COMPLETED
    │                                              └─取消/超时→ CANCELLED（回滚库存与券）
    ├──补账失败 / CREATING 超时──> CREATE_FAILED（终态；买家常“重新下单”）
    └──CREATING 期间：不能支付、不能取消、不能退款
```

`OrderStatus` 需要同步新增 `CREATING` / `CREATE_FAILED`，并明确：
`payable()` 只含 `PENDING_PAYMENT`；`cancellable()` 不含 `CREATING`；
超时关单（`cancelIfExpired`）只处理 `PENDING_PAYMENT`。

**数据模型（V32 迁移）**：
- `orders.create_error`（varchar 200）：补账失败原因，仅 `CREATE_FAILED` 时有值；
- 不新增占位明细表：同步段已写 `orders` + `order_items` 快照，异步段只做“可重试的补账动作”；
- **不新增 Outbox 表**（见 D22）：用 `CREATING` 超时扫描重投兜底，保持表结构简单。

**MQ 拓扑**（新增，与 D11 超时关单并列）：

| 元素 | 名称 | 说明 |
|---|---|---|
| Exchange | `its-my-go-order-created-exchange`（direct, durable） | 订单创建事件 |
| Queue | `its-my-go-order-created-queue`（durable） | 补账消费队列 |
| Routing key | `order-created` | — |
| 事件体 | `{ requestId, orderIds:[...], cartItemIds:[...], lines:[{skuId, productId, quantity}], coupon: {orderId,userCouponId} }` | 消费端**不信任事件数据**，以 DB 中 `CREATING` 订单/明细为准做幂等 |
| 失败处理 | 消费异常：业务失败走失败补偿并 ack；不可恢复异常 reject 不重投（进日志/人工） | 与现有超时消费者风格一致，避免无限重投 |

**消费语义**：至少一次投递 + 按状态 CAS 幂等（非 `CREATING` 的订单直接跳过）；
补账事务提交后才发超时关单消息，保证“关单消息不会早于订单可用”。

**降级模式**：`itsmygo.order-create.async=false` 时，同步段提交后直接在当前线程执行同一套
补账逻辑（等价旧链路行为），供测试与无 MQ 环境使用；`async=true` 才真正发 MQ。

---

### 3.7 权限与授权模型（目标态，2026-11-08 设计）

> 现状：3 个硬编码用户类型 + URL 前缀 `hasRole` + 服务层归属校验；无权限码/菜单/按钮/数据范围。
> 本节是 v1 目标设计，落地分阶段（见下方）：**P1 后端 + P2 基础前端已于 2026-11-08 落地，
> 开关保持默认关闭；P2.1 邀请管理员选角色已确认不做，因此不启用开关**。

**授权链路（目标态）**：

```
JWT(userId) → AuthIdentityService（按库实时推导，60s 缓存）
  → 用户类型 ROLE_CUSTOMER / ROLE_MERCHANT / ROLE_ADMIN_<SUBROLE>
  → ADMIN 额外加载权限码集合（DB: role_permissions）
  → SecurityContext.authorities = ROLE_* + 权限码
  → ① SecurityConfig URL 前缀粗筛（保留）
  → ② @EnableMethodSecurity + @PreAuthorize("hasAuthority('admin:order:ship')") 细粒度
  → 服务层数据范围：ADMIN=ALL；MERCHANT=本店；CUSTOMER=本人（沿用现有归属校验）
```

**为什么不是“纯前端隐藏”**：前端只负责体验，后端方法级校验是唯一可信边界；
前端权限码仅用于菜单/按钮显隐。

**表结构（V36 草案）**：

```sql
CREATE TABLE roles (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  code VARCHAR(64) NOT NULL UNIQUE,   -- SUPER_ADMIN / OPERATOR / CUSTOMER_SERVICE / FINANCE
  name VARCHAR(64) NOT NULL,
  description VARCHAR(255) NOT NULL DEFAULT '',
  builtin TINYINT NOT NULL DEFAULT 1, -- v1 固定角色，禁改
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE TABLE permissions (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  code VARCHAR(96) NOT NULL UNIQUE,   -- admin:order:ship
  name VARCHAR(64) NOT NULL,
  module VARCHAR(32) NOT NULL,        -- order / aftersale / merchant / product ...
  type VARCHAR(16) NOT NULL,          -- API / MENU / BUTTON
  description VARCHAR(255) NOT NULL DEFAULT '',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE role_permissions (
  role_id BIGINT NOT NULL,
  permission_id BIGINT NOT NULL,
  PRIMARY KEY (role_id, permission_id)
);

CREATE TABLE admin_user_roles (
  user_id BIGINT NOT NULL,
  role_id BIGINT NOT NULL,
  PRIMARY KEY (user_id, role_id)
);
```

**初始化数据**：4 个内置角色 + requirements §2.9 的权限码 + 角色映射；
现有 `users.role='ADMIN'` 用户写入 `admin_user_roles(SUPER_ADMIN)`；
商家/顾客**不迁移**（继续用 `users.role` 作为用户类型）。

**分阶段落地**：

| 阶段 | 内容 | 验收 |
|---|---|---|
| P0（当前） | requirements §2.9 + 本节 + D26 评审，不改代码 | 用户确认 |
| P1 后端 | ✅ 2026-11-08 已落地：V36 建表/seed；AuthIdentityService + JwtAuthenticationFilter 加载 ADMIN 权限码并缓存；`@EnableMethodSecurity`；18 个管理端 controller 加 `@PreAuthorize`（活动管理权限码由 V43 追加）；`itsmygo.rbac.enabled` 默认 **false**（关闭=现状 ADMIN 全通）；单测覆盖 403/200/子角色边界 | 开关关闭时全量测试不变；打开后按权限码生效 |
| P2 前端 | ✅ 基础版 2026-11-08：`/api/auth/permissions` + 权限 store + `v-permission` 指令 + 管理端菜单过滤 + 订单操作按钮显隐；**P2.1 邀请选角色已确认不做** | 无权限菜单/按钮不渲染；直接调接口仍 403 |
| P3 灰度 | ⏸️ 暂不执行：P2.1 不做，`RBAC_ENABLED` 保持 false；清理 `hasRole` 硬编码和灰度验收一并搁置 | 不启用开关 |

**回退**：`itsmygo.rbac.enabled=false` 立即回到现状（ADMIN 全通、前端不按权限码过滤）；
权限缓存 60s + 角色变更主动 evict，旧 token 不受影响（角色仍按库推导）。

**备选方案对比**：

| 方案 | 结论 |
|---|---|
| 自研 DB RBAC + Spring Method Security（选中） | 复用现有 JWT/AuthIdentityService，成本低、可审计、与现有归属校验衔接自然 |
| Keycloak/OIDC | 多应用统一认证才划算；本项目单体 + 自建登录，引入成本高 |
| Casbin/OPA 策略引擎 | 策略热更新、规则复杂时合适；当前权限规则少且稳定，运维/学习成本不划算 |
| 前端隐藏权限 | 只能做体验，不能作为授权（直接调接口可绕过） |

**风险与对策**：

1. **接口漏配权限码**：P1 启动时输出未标注的管理端接口清单；未标注接口默认拒绝并记审计；
2. **缓存不一致**：权限变更 evict `its-my-go:auth:perm:{userId}`，TTL 60s 兜底；
3. **既有测试**：`rbac.enabled=false` 时行为不变；打开后种子管理员为 SUPER_ADMIN，测试仍通过；
4. **商家/顾客不受影响**：v1 不迁移，避免面过大。

---

### 3.8 日志与可观测性

> 实现细节见 implementation §3.28；这里只讲**选型与边界**。

**选型**：SLF4J + Logback（Spring Boot 默认，不换 log4j2），不引入 ELK / Loki / Prometheus / OTel。
理由：单体 + 演示环境，没有集中日志平台与运维团队；Logback 足够覆盖“排障 + 审计”两个诉求，
JSON encoder（`net.logstash.logback`）让以后接采集系统不用改业务代码。

**两种输出**：

| 环境 | 输出 | 说明 |
|---|---|---|
| dev / test | 控制台（UTF-8，`logback-spring.xml` CONSOLE） | 格式 `时间 level [thread] [traceId] [userId] logger - msg`；Windows 终端代码页问题见 HANDOFF §5.40 |
| prod | 控制台 + **JSON 文件** `logs/its-my-go.log` | 按天 + 100MB 滚动，保留 14 天 / 总上限 2GB；stdout 留给容器采集 |

**traceId 贯穿**：`common/logging/RequestIdFilter` 从 `X-Request-Id` 或生成 ID 写入 MDC，
响应头回传；RabbitMQ 消息头携带 traceId；扫描任务用 `scan-*` 前缀；日志 pattern 统一带
`traceId` 和 `userId`（未登录为空）。

**应用日志 ≠ 审计**：操作审计走 `@AdminAudit` → `admin_audit_logs` 表（可查询、可追责），
应用日志只用于排障；两者字段与保留策略不同，不能互相替代。

**敏感信息边界**：密码 / token / 表单值不落明文日志；异常栈里可能出现 SQL 参数，
因此 **prod 关闭 SQL 明细**（`application-prod.yml`）；日志只记 id / 字段名。

**当前缺口（明确不做/以后补）**：无集中日志、无 metrics、无链路追踪；dev 看 `.dev-logs/` 或终端，
prod 只有 VM 上的 JSON 文件（未接采集）。要做时方向：Loki + Promtail / ELK 采 JSON 文件，
Micrometer + Prometheus 暴露指标，OTel 接 trace。

---

### 3.9 商品生命周期与归档

`上架(1) ⇄ 下架(0) → [下架 ≥180 天] 归档(archived_at) → [归档 ≥30 天且无引用] 物理清理`

- 归档 = 自动隐藏 + 清购物车/缓存，**可恢复**；
- 物理清理只针对“无订单/售后/评价/问答/收藏/足迹”的商品，保证交易与用户数据不断链；
- 图片对象暂不删除（订单快照可能引用），后续做对象存储清理任务；
- 定时任务默认关闭 + dry-run，先出报告再执行（见 D27 / implementation §3.46）。

### 3.10 数据报表导出（M-report）

四类只读聚合报表：销售汇总（按日）、商品销售（按商品 / SKU）、商户经营汇总（仅平台）、
售后汇总（按日 / 店铺）。两端共用一套报表能力：

```
GET /api/admin/reports/{type}          → 预览（表头 + 前 200 行）
GET /api/admin/reports/{type}/export   → CSV / XLSX 同步下载
GET /api/merchant/reports/{type}       → 商家端同上，merchantId 取自登录态
```

- **报表提供者策略**：四类报表各实现一个 `ReportProvider`（表头 + 聚合行），
  service 统一做日期校验、5000 行上限、权限与格式分派；控制器只做参数接收与文件响应。
- **口径**：成交按支付时间、退款按售后单退款完成时间；旧整单退款与售后单退款不重复计算；
  商品退款只能到 SKU 粒度，旧整单退款不分摊到订单项（requirements §2.18）。
- **不缓存**：管理端低频只读，统计必须反映最新交易；V47 只补查询索引，不新增缓存层。
- **同步导出**：单次最多 5000 行，直接写响应流，不落盘、不建任务表（D52）。

## 4. 接口与契约概览

### 4.1 对外 REST

全部接口、请求 / 响应、权限、限流与 SSE 事件见 [docs/api.md](api.md)。
路径分层（以 `SecurityConfig` 为准）：

| 前缀 | 权限 |
|---|---|
| `/api/health`、`/api/auth/register|login`、GET `/api/products/**` `/api/categories/**` `/api/shops/**` `/api/coupons` | 匿名 |
| GET `/api/chat/stream` | 匿名，凭 60 秒一次性票据 |
| `/internal/agent/**` | `permitAll`，凭 `X-Agent-Ticket`（**只在内网**） |
| `/api/merchant/**` | `hasRole("MERCHANT")` |
| `/api/admin/**` | `hasRole("ADMIN")` |
| 其余 | 登录 |

### 4.2 gRPC 契约（Java 是调用方）

> 字段源码：`rag_helper/proto/agent.proto`（**唯一权威**，`option java_multiple_files = true`）；
> 说明性概览：`rag_helper/docs/architecture.md` §4；对接前提：`rag_helper/docs/requirements.md` §4。

- **4 个 RPC**：`Converse`（server streaming）/ `Stop` / `ListSessions` / `GetHistory`。
- **`Event` 是 oneof，6 类**：`start`（session_id + run_id）、`trace`（统一执行流）、
  `delta`（流式增量）、`usage`（累计用量）、`final`（回复 + 图片 + 商品卡）、`error`。
- **`Trace.kind`**：`delegate` / `tool` / `result` / `reply` / `node`，前端统一渲染成执行流。
- **metadata**：`authorization: Bearer <服务端密钥>`、`x-user-id: <顾客ID 字符串>`、
  `x-agent-tool-ticket: <每轮票据>`；Java 注入前**先剥离客户端同名 metadata**。
- **票据**：Java 每轮签发（Redis 10 分钟，必须 ≥ `AGENT_GRPC_DEADLINE_SECONDS=240`）；
  回调时经 `X-Agent-Ticket` 带回，Java 只认票据里的 userId。
- **run_id**：由 agent 生成；Java 存映射，**不透传当 thread_id**。
- **会话内表单（2026-11-07，方案 A）**：`FinalEvent.forms` 是流式下发的**可交互**表单，
  `HistoryMessage.forms` 是**只读**回放；用户提交走下一轮 `ConverseRequest.form_result`
  （Java 只透传、不落库），服务端按 `form_id` 校验一次性 / 过期后直接调工具。
  首批 `form_type=refund_reason`；退款原因随草稿落 `agent_actions`，确认时传入 `RefundRequest`。
- **契约铁律**：**只加字段不删改**（老消息返回空列表）；改 proto 必须双端同步；
  Java 侧由 proto 生成 stub。

### 4.3 agent 反向回调 Java 的内部接口

| 方向 | 接口 | 用途 |
|---|---|---|
| agent → Java | `POST /internal/agent/orders/query` | 查当前用户订单（含物流摘要，**无 PII**） |
| agent → Java | `POST /internal/agent/catalog/products`、`GET /internal/agent/catalog/all\|categories\|addresses` | 商品目录 / 分类 / 收货地址 |
| agent → Java | `POST /internal/agent/actions/order|refund|urge-shipment|urge-refund`（及 `/send`） | 准备草稿 / 执行发送 |
| agent → Java | `POST /internal/agent/watches` | 建立订单进展关注（M32；`{orderNo, event}`，会话取自票据） |

- 全部 `permitAll`、只在内网、**票据是唯一用户身份**；不要把 `/internal/agent/**` 暴露公网。
- 工具回调失败必须返回可读字符串 / 明确错误，让 agent 能转述，而不是中断整轮。

### 4.4 确认卡片与内部事件

```
agent 工具 prepare（只生成草稿）→ Java 落 agent_actions（PENDING_CONFIRM 快照）
  → 用户在聊天卡片确认 → Java 用服务端快照执行（参数不来自模型）
  → Java 触发内部事件（order-confirmed / urge-shipment-confirmed / urge-refund-confirmed）
  → agent 执行图：调 Java 发送工具（或直接生成回复）→ 写一条 assistant 历史

订单关注（M32）：订单状态提交后 → Java 触发内部事件 order-watch-fired
  → agent 不进模型，按订单快照模板写一条 assistant 历史（不写用户消息）
```

**红线**：工具返回文本必须写明「尚未下单 / 尚未提交 / 草稿已生成」；模型不许声称已执行；
卡片与状态的 source of truth 在 Java（前端按 `sessionId` 拉取，不信任模型文本）。

### 4.5 图片与存储 URL

- 数据库只存**同源相对路径** `/its-my-go-product-images/...`；
  开发由 Vite、生产由 Nginx 反代到 MinIO。
- `MINIO_PUBLIC_ENDPOINT` 保持 `/`；配成绝对地址会把主机名固化进库，换 IP 后历史图片全部失效
  （2026-11-05 事故，HANDOFF §5.39）。
- 客服召回图走 `/rag-images/` → rag_helper 的 MinIO（9000），同样只在展示层转换。

### 4.6 售后接口（M30）

| 端 | 接口 | 权限 | 说明 |
|---|---|---|---|
| 顾客 | `GET /api/after-sales/reasons` | 登录 | 原因字典 |
| 顾客 | `POST /api/after-sales` | 登录 | 申请售后（订单、类型、订单项与数量、原因、凭证图） |
| 顾客 | `GET /api/after-sales` / `GET /api/after-sales/{id}` | 登录 | 我的售后列表 / 详情（含时间线） |
| 顾客 | `POST /api/after-sales/{id}/cancel` / `ship-back` | 登录 | 撤销申请 / 填退货单号 |
| 商家 | `GET /api/merchant/after-sales` / `{id}`、`POST /{id}/approve` `/{id}/reject` `/{id}/confirm-received` | MERCHANT | 审核 / 驳回（必填理由）/ 确认收货 |
| 管理 | `GET /api/admin/after-sales` / `{id}`、`POST /{id}/approve` `/{id}/reject` `/{id}/confirm-received` | ADMIN | 平台介入（同商家动作 + 审计） |
| 管理 | `GET/POST /api/admin/after-sale-reasons`、`PUT /api/admin/after-sale-reasons/{id}` | ADMIN | 原因字典维护 |

**幂等与并发**：审核类操作全部 CAS（`WHERE id=? AND status='PENDING_REVIEW'`），
重复点确认只会成功一次；申请时对订单行 `SELECT ... FOR UPDATE`，防止同一订单项并发超量申请。

### 4.7 下单接口的变化（M31）

对外 REST 形状**保持不变**：`POST /api/orders` 仍返回 `CheckoutView`，只是返回时订单状态为
`CREATING`（`statusLabel` 为「创建中」）。前端需要轮询订单详情/创建状态，直到
`PENDING_PAYMENT`（可支付）或 `CREATE_FAILED`（提示原因）。

| 接口 | 变化 |
|---|---|
| `POST /api/orders` | 同步段缩短：只落占位订单 + 明细；返回 `CREATING`；`async=false` 时退化为旧同步行为 |
| `GET /api/orders/{id}` / 列表 | 新增 `CREATING` / `CREATE_FAILED` 状态与中文名；`createError` 随订单返回 |
| `POST /api/orders/{id}/pay` | 仅 `PENDING_PAYMENT` 可支付；`CREATING` 返回业务错误「订单创建中，请稍后」 |
| `POST /api/orders/{id}/cancel` | 仅 `PENDING_PAYMENT` / `PAID` 可取消；`CREATING` 不可取消（由扫描兜底） |
| MQ 事件 | 内部契约，不对外暴露；rag_helper 无需改动 |

---

## 5. 关键设计取舍汇总

| 决策 | 取舍 | 代价 / 边界 |
|---|---|---|
| 单体 + 单模块 | 构建快、边界清晰、调试简单 | 不能水平扩容；多实例问题延后 |
| 库存两层防线（Redis 预扣 + DB 条件更新） | 挡流量 + 保证最终真相，并发不超卖 | 同一 SKU 行串行更新带来约百 ms 级延迟（实测 300ms 内） |
| 缓存与数据库不同事务 | 缓存不参与回滚，必须手动回补 | 回补只补已存在的键，防止凭空造库存 |
| 提交令牌 + 条件更新 | 防重复提交与重复状态流转 | 前端必须先领令牌，流程多一步 |
| 越权一律 404 | 不泄露数据存在性 | 前端要按「不存在」处理而非「无权限」 |
| JWT 只放 userId | 角色变更立即生效（含禁用 / 审核通过） | 每次请求多一次身份推导（带 60 秒缓存） |
| 图片同源相对路径 | 换 IP / 换域名不裂图 | 反代规则成为部署必需项 |
| AI 客服走 gRPC + 内部回调 | 浏览器不触达 agent，模型不持有身份 | 多一层票据与事件映射；agent 必须在内网 |
| 订单关注复用 `agent_actions` + 状态事件 | 不新增表；关注单有归属、过期、审计；agent 不轮询订单 | 多一个 `ORDER_WATCH` 类型与 `PENDING` 状态；进程内事件需扫描兜底 |
| 动作 prepare / 确认 / Java 执行 | 资损风险不在模型手里 | 多一套 `agent_actions` 状态机与内部事件 |
| 售后单独立模型 | 一个订单可有多条售后 / 支持按项部分退款 / 保留处理时间线 | 多两张表 + 状态机；与旧整单退款并存一段时间 |
| 部分退款优惠等比分摊、整单退完才退券 | 金额可解释、避免券重复使用 | 尾差要靠「最后一次退款」兜住；用户看到的退款额可能不是整项原价 |
| 售后超时用 `@Scheduled` 扫描 + Redis 锁 | 规则可频繁调、无需引入新 MQ 拓扑 | 单实例假设；处理延迟上限 = 扫描间隔 |
| 下单改为 D1 半同步占位 + 异步补账 | 缩短响应、保留订单立即可查（读己所写）；MQ 可重试 | 多两个订单状态、消费幂等与补偿、失败后置；`async=false` 可退回同步链路 |
| 变量：不用事务 Outbox，用 CREATING 扫描重投兜底 | 不新增 outbox 表与 relay，改动面小 | 事件非严格一次；依赖扫描兜底窗口（默认 2 分钟） |
| 文档分四层（requirements / architecture / implementation / HANDOFF） | 每份文档读者明确，减少互相漂移 | 改动要按分类落到对的文档（见 §6 维护规矩） |

---

## 6. 决策记录（D1–D62）

| # | 决策 | 理由 | 现状 |
|---|---|---|---|
| D1 | 单体 + 单模块 Maven | 练手项目重心在业务建模与 gRPC；分布式治理不是目标 | 一直沿用 |
| D2 | 技术栈定稿：Boot 4.1.1 + MyBatis-Plus + Flyway + MySQL/Redis/MinIO | 本机中间件已就绪、生态成熟；选型风险已在 M0–M1 实测 | 已在生产链路使用 |
| D3 | 中间件复用 + `its-my-go` 命名 + Redis key 必须 TTL | 本机多项目共用；`volatile-lru` 下无 TTL 的写入会直接失败 | 硬约束，有回归用例守着 |
| D4 | 库存：Redis Lua 预扣 + `WHERE stock >= ?` 条件更新 | 「先查再改」是并发丢更新的经典错误 | 已落地，压测 10 抢 5 恰好 5 成功 |
| D5 | 缓存三防：布隆过滤（穿透）/ 互斥锁（击穿）/ TTL 抖动（雪崩） | 不让请求打到 DB 才是缓存存在的意义 | 已落地，均有测试 |
| D6 | 下单提交令牌（一次性、原子消费） | 防重复提交不能靠前端 | 已落地，前端进结算页就领 |
| D7 | 注解式限流（AOP + Redis 固定窗口） | 统一入口、可一键关闭止血 | 已落地，`itsmygo.ratelimit.enabled` |
| D8 | 订单快照（商品名 / 单价 / 图片 / 收货信息冗余） | 商品改价、用户改地址不能改变历史订单 | 已落地；空图只对拍照兜底 |
| D9 | 多商户按店拆单：一个事务 + 事务回调回补 Redis | 提交阶段失败不会进业务 catch | 已落地，含券的全局去重与顺序校验 |
| D10 | JWT 只带 userId，角色按库实时推导；越权 404 | 旧 token 不能继续持有已撤销的角色 | 已落地，60 秒缓存 + 变更 evict |
| D11 | 超时关单用 RabbitMQ TTL + 死信，DB 扫描兜底 | 队列级 TTL 无队头阻塞；不依赖 MQ 可用性 | 从 RocketMQ 迁来；队列参数变更需删队列 |
| D12 | 聊天 / 客服流用 SSE + 一次性票据；单实例注册表 | EventSource 带不了 Authorization | 单实例假设，见 requirements §6 |
| D13 | 图片 URL 同源相对路径（`MINIO_PUBLIC_ENDPOINT=/`） | 绝对地址会把主机名固化进库，IP 一变全裂 | 2026-11-05 已迁移并验证 |
| D14 | AI 客服：Java 调用方 + 动作 prepare/确认/执行 + 卡片 Java 为准 | 资损与身份都不交给模型 | 已落地，真实链路联调完成 |
| D15 | 文档分四层并归并旧文件（本次） | 原 decisions-ecommerce 同时承担需求 / 选型 / 路线，边界不清 | 本次改造，见 §6 后维护规矩 |
| D16 | 售后单独立建表（`after_sales` + `after_sale_items`），不继续在 orders 上加字段 | 一单可多售后、支持部分退款与时间线；订单状态无法表达多路售后 | 已落地（V31） |
| D17 | 退款金额：项单价 × 数量，优惠按订单等比分摊，尾差归最后一次；**券仅整单退完才退回** | 金额可解释、对账简单；部分退款退券会造成券重复使用 | 已落地，有单测 |
| D18 | 商家超时用 `@Scheduled` 扫描 + Redis 锁（48h 自动同意 / 7 天自动确认收货） | 售后量小、规则可能频繁调；不引入新 MQ 拓扑 | 已落地，参数可配 |
| D19 | 退货物流走演示单号手填 + 商家确认收货 | 与现有虚拟物流一致，不接真实快递 | 已落地 |
| D20 | 旧整单退款接口保留、新售后单并存 | 历史数据、既有测试与 AI「催退款」依赖 `REFUNDING`；一次性切换风险大 | 并存期；后续统一下线（技术债 §7） |
| D21 | 下单采用 **D1 半同步占位 + 异步补账**，不采用纯异步落库 | 纯异步会让“读己所写”消失、支付门槛与失败不可见；占位订单同步落库保住可查性，把可重试写移出响应路径 | 已落地（M31，2026-11-06）；`async=false` 可退回同步链路 |
| D22 | 异步补账的可靠消息**不用事务 Outbox**，用「MQ 至少一次 + 消费幂等 + `CREATING` 超时扫描重投」 | 不引入 outbox 表、relay 与清理任务，复杂度可控；扫描本身兼具对账作用 | 已落地（M31）；代价是事件非严格一次、最坏延迟 = 扫描间隔 |
| D23 | 新增 `CREATING` / `CREATE_FAILED` 两个订单状态，支付 / 取消 / 退款只对既有可操作状态开放 | 状态机显式化，避免“异步中间态”被误当成可支付订单；失败终态可带原因让用户重下 | 已落地（M31） |
| D24 | 后台站内通知不新增常驻 SSE：**30s 可见轮询 + 铃铛下拉**；SSE 仍只服务聊天页 | 与 2026-11-07 多标签连接池治理一致，避免每标签常驻连接；未读延迟 ≤30s 可接受 | 已落地（2026-11-08，V35） |
| D25 | **发货权归店铺**：管理端只代发平台自营店（`merchant_id=1`）订单；第三方店铺订单管理员发货直接 403，前端不显示发货按钮；退款/售后仍保留平台介入 | 避免管理员替第三方商家发货造成权责错乱；自营店由平台运营，仍需管理端代发 | 已落地（2026-11-08） |
| D26 | 权限模型采用「**固定用户类型 + 管理端 RBAC1（子角色-权限码）+ 现有对象归属校验**」；可自定义角色 / Casbin / OPA / Keycloak / ReBAC 留到以后 | 复用现有 JWT + `AuthIdentityService`，成本低、可审计、与归属校验衔接自然；当前角色少、规则稳定，策略引擎/外部 IdP 收益不足 | P1 后端 + P2 基础前端已落地（2026-11-08，V36，开关默认关）；P2.1 邀请选角色已确认不做，开关保持关闭 |
| D27 | 长期下架商品采用「**自动归档 → 无引用才物理清理**」；默认关闭 + dry-run，先出报告再执行；图片暂不删 | 订单/售后快照、评价、问答、收藏都引用商品，物理删除会断链；归档可恢复且已满足“清理无效商品”的诉求；dry-run 避免误删 | 已落地（2026-11-08，V37，默认关） |
| D28 | **已支付订单不允许取消**，退款统一走售后（REFUND_ONLY/退货退款）；只有 `PENDING_PAYMENT` 可取消 | 取消只回滚库存/券、不产生退款流水，会形成“已付款又已取消”的坏账；售后已有审批/退款/通知链路，复用成本最低 | 已落地（2026-11-08） |
| D29 | 登录页演示账号提示改为构建期开关 `VITE_SHOW_DEMO_HINT`（DEV 默认显示，交付构建默认不显示）；演示账号固定 CUSTOMER，生产只保留 bootstrap 管理员 | 演示提示 + 弱密码账号混入交付库会成为管理员入口；构建期剔除最彻底，也保留 demo 演示能力 | 已落地（2026-11-08） |
| D30 | 商品硬删除加引用保护（订单/售后/购物车/评价/问答/收藏/足迹 → 409），与自动清理共用 `ProductReferenceChecker` | 物理删除有引用商品会导致历史数据孤儿；共用判断避免两处规则不一致 | 已落地（2026-11-08） |
| D31 | 运营“直达详情”采用**列表页 + 查询参数自动开抽屉/弹窗**，不新增独立详情路由；通知 link 直接带业务主键 | 现有详情都在抽屉/弹窗里，新增路由会复制页面与权限逻辑；query 参数改动小、可回退、历史 keyword 链接仍兼容 | 已落地（2026-11-08） |
| D32 | 商品「基础编辑」与「规格编辑」合并为一个弹窗（双页签 + 单保存），抽出 `SkuEditorPanel` 复用 | 两个弹窗来回切换、保存两次，运营容易漏存；合并后一个入口一次保存，逻辑仍复用原 SKU 编辑器 | 已落地（2026-11-08） |
| D33 | **RBAC P2.1（邀请管理员选子角色）与商户与商品运营二期（商品审核 / 券运营 / 对账）确认不做**；RBAC 开关保持默认关闭，二期需求移出路线图 | 用户明确不再投入；P2.1 缺口会让新管理员等同超管，因此不能开开关；商户二期不再排期，避免文档/评审继续挂着“未开始” | 已确认（2026-11-08） |
| D34 | 顾客端站内通知**复用 `notifications` 表与现有铃铛组件**，只补「订单已发货」「售后处理结果」两类事件；不建公告表、不做独立通知中心 | 表/接口/30s 轮询已具备，新增事件即可复用；公告属于运营内容、通知属于个人事件，混在一起会污染未读语义；移动端只加图标入口，避免再开页面 | 已落地（2026-11-09） |
| D35 | 下单草稿支持改规格：`PUT /order-draft` 继续接收完整 `items`（含 skuId），前端补 SKU 下拉；智能体生成新下单草稿时，在同一事务里 CAS 作废同用户同会话的旧 `PENDING_CONFIRM` 草稿 | `buildOrderDraft` 已能按 skuId 重新校验/计价，只差前端入口；旧卡不取消时聊天区按 FIFO 只显示最早一张，用户可能确认错误规格；放在 `prepareOrder` 事务内避免“旧卡已取消、新卡没落库” | 已落地（2026-11-09） |
| D36 | 代码质量整改按 **R5 包边界 → R1/R2 大类拆分 → T5 前端测试 → R3 状态标签单一来源** 推进；R5 用 shared kernel + 端口接口破循环，R1/R2 只拆编排不改行为，T5 先测纯逻辑，R3 由后端统一给 `statusLabel` | 循环依赖会让包边界失效、单测难隔离；`doCreate` / `AgentActionServiceImpl` 混了校验、落库、分派，修改风险高；前端零测试无法守住重构；状态中文名双份维护已开始漂移 | 已落地（2026-11-09） |
| D37 | 购物车角标改为 **Redis Hash 计数缓存**（`its-my-go:cart:count:{userId}`，TTL 5 分钟 ±20%），写操作与下单补账后失效；购物车页与下单仍实时查 MySQL；**不把 Redis 当购物车唯一存储** | 顶栏 30 秒轮询是购物车最热的读路径，每用户每分钟要查 4 条 SQL，而角标只需要一个数字。缓存只承载展示数量、最长旧 5 分钟，交易正确性不依赖它；共用 Redis 是 `volatile-lru` 且所有 key 必须带 TTL，把唯一一份购物车变更放进去会因淘汰 / 过期丢数据 | 已落地（2026-11-27），有命中、失效、降级测试 |
| D38 | 抽奖模块：**Redis Set 做快速判断与实时奖池，MySQL 做活动 / 奖项 / 每次抽奖记录**；每人 1 次、多奖项按 `weight` 加权、抽完记 `THANKS`；MySQL `stock` 是初始库存，实时剩余以 Redis `SCARD` 为准；MySQL 唯一键兜底，DB 失败把奖券放回池子 | `SISMEMBER/SADD` 做快路径、`SPOP` 原子领奖且不超发，正好匹配「一人一次 + 随机领奖」；但 Lua 管不了 MySQL 插入，所以用「Redis 快挡 + `uk_activity_user` / `uk_prize_code` 兜底 + 失败补偿」，不把 Redis 当唯一事实源 | 已落地（2026-11-27），含 20 并发抢 5 奖测试；资格由 D42 调整为每人每天一次 |
| D39 | 顾客端活动入口：**活动中心 `/activities` 卡片列表 + 抽奖详情 `/lottery/:activityId`**；活动与奖池公开只读，抽奖 / 我的记录需登录；顶栏「活动中心」入口 | 多个活动需要一个总览页；单活动详情仍保留独立路由，抽奖转盘和记录不塞进列表。活动与奖池匿名可看，写操作和个人记录仍要登录 | 已落地（2026-11-27），浏览器走通活动中心 → 抽奖 → 结果 |
| D40 | 转盘视觉：奖品增加 **`image` 实物图 + `weight` 权重**；后端按权重抽奖，前端 8 等分扇区 + 4.8 秒旋转动画；小额券权重高、实物大奖权重低 | 扇区等分只做视觉，真实概率必须由后端决定，避免前端伪造概率；实物图复用商品缩略图，优惠券空图用券图标兜底；等分扇区比按权重画宽窄更易读 | 已落地（2026-11-27），浏览器验证停在正确扇区 |
| D41 | 活动平台化：`lottery_activities` 改名 **`activities`**，增加 `type / description / primary_color / cover_image`；抽奖是 `type = LOTTERY` 的活动；活动中心与管理端统一用 `Activity` 模型，旧 `/api/lottery/active` 和 `/api/admin/lottery/activities/**` 删除 | 抽奖只是第一种活动，后续签到/领券等类型共用主表和管理入口；早期就把主表抽象出来，避免每加一种活动就复制一套活动 CRUD。活动卡片用主色调 + 封面图，类型专属配置留在子表 | 已落地（2026-11-27，V42） |
| D42 | 抽奖资格改为**每人每天 1 次**：`lottery_draw_records.draw_date` + `UNIQUE(activity_id, user_id, draw_date)`；Redis 资格 Set 的 key 按天区分，TTL 2 天；`/me` 只返回当天记录 | 用户敲定「每人每天一次」；日期维度进唯一键才能在活动期内多天参与，同时保持并发闸门；Redis 按天 key 让资格缓存自动过期，不用随活动结束清理 | 2026-11-28 落地（V44） |
| D43 | 奖品**类型化**：`lottery_prizes.prize_type`（`COUPON` / `PHYSICAL`）+ `coupon_id`；券类中奖在抽奖事务内直接发一张 `user_coupon` 快照，**不占券模板的领取库存**；实物类生成领取单 | 奖品必须能真正兑现；不占领取库存避免「活动承诺了奖品，但券被领完发不出」；券模板校验（平台券、有效期覆盖活动结束）放在配置奖项时 | 2026-11-28 落地（V44） |
| D44 | 实物奖品走**独立领取单** `lottery_prize_claims`（一奖一单）：`PENDING_ADDRESS → PENDING_SHIPMENT → SHIPPED`，用户填收货地址快照，管理端填运单号；不接真实物流轨迹 | 奖品不是订单，硬塞进 `orders` 会污染交易账目与售后；独立单据足够表达履约，后续要接物流再扩展 | 2026-11-28 落地（V44） |
| D45 | 券来源区分：`user_coupons` 增加 `source`（`CLAIM` / `LOTTERY`）+ `source_id`（领券为 0，抽奖为抽奖记录 id），唯一键改为 `(user_id, coupon_id, source, source_id)`；领券中心的重复领取判断只看 `source = CLAIM` | 允许同一用户同时持有领券中心和抽奖得到的同款券；`source_id` 让不同活动/多次抽奖互不挤占；代价是索引调整和领券判断多一个条件 | 2026-11-28 落地（V44） |
| D46 | 奖项可**编辑 / 删除**：库存走 Redis 奖池**差量调整**（加库存补新序号奖券码、减库存 `SPOP` 未发出的码）而不重建池；新库存不能小于已中出数量；有中奖记录后**奖品类型冻结**、奖项**不能删除**（409） | 重建池有并发窗口会把刚发出的码重新灌回（重复发奖），差量调整只碰未发出的码；历史中奖记录没有奖品快照，类型一变「券已发 / 实物待发」的语义就错；删除有记录的奖项会让记录悬空，按项目「硬删除有引用保护」的惯例拒绝 | 2026-11-28 落地 |
| D47 | 活动支持**无限期**：`activities.end_at` 允许 `NULL`，从开始时间起长期有效，直到管理端手动结束；管理端表单用「无限期」开关；抽奖校验、活动阶段判断、活动中心展示都把 `NULL` 视为不设结束时间。Redis 奖池 TTL 用固定上限 365 天，过期后按现有「初始化标记 + 已发奖券排除」机制重建；无限期活动跳过「券有效期覆盖活动结束」校验 | 无限期的自然表达是「没有结束时间」，用 2099 之类的哨兵日期会污染展示和查询语义；Redis 不能存无 TTL 的 key，奖池本身可从 MySQL 重建，TTL 只是缓存生命周期，不影响正确性；券有固定有效期，不可能覆盖「永久」，跳过校验是唯一自洽的处理 | 2026-11-30 落地（V45） |
| D48 | 签到用 **Redis Bitmap**：`its-my-go:checkin:{yyyyMM}:{userId}`，bit = day - 1，TTL 到次月 8 号；MySQL `checkin_records` 是事实源，Redis key 丢失时按当月记录重建；能量在应用层按已签到日期的工作日 / 周末权重累加 | 用户明确要求用 Bitmap；per-user 月 key 比全局大位图稀疏、易设置 TTL；`BITCOUNT` 只能数总天数，能量要区分工作日 +10 / 周末 +20，因此读出日期集合后按日历计算；签到频率低，MySQL 兜底与重建成本可接受 | 2026-11-30 落地（V46） |
| D49 | 优惠券增加**折扣券类型**：`discount_type`（`AMOUNT` / `RATE`）+ `discount_rate`；用户券快照同样带类型与折扣率；订单优惠按商户分组计算——满减取 `min(discountAmount, 组总额)`，折扣取 `组总额 × (1 - rate)` 保留 2 位且不超过组总额 | 签到宝箱奖励包含「7 折券」，现有满减模型无法表达百分比折扣；快照折扣率保证模板修改不影响已发券；按组计算与现有按商户拆单的优惠分摊一致；退款仍基于订单 `discount_amount` 快照，不需要改分摊逻辑 | 2026-11-30 落地（V46） |
| D50 | 抽奖增加**额外次数**：`user_lottery_chances` 余额；今天基础机会未用先用基础（`draw_no = 1`），已用则条件扣减 1 次额外机会（`balance >= 1`）；`lottery_draw_records` 增加 `draw_no`，唯一键改为 `(activity_id, user_id, draw_date, draw_no)` | 签到宝箱要发「抽奖机会」，而 D42 的每人每天一次由唯一键卡死；`draw_no` 让同一天多次抽奖在 MySQL 层可表达且并发可控；扣次数用条件更新避免超发，记录唯一键兜底重复插入；Redis 资格 Set 继续只表示「基础机会已用」 | 2026-11-30 落地（V46） |
| D51 | 签到宝箱做成**全局 5 档配置**（`checkin_chests` + `checkin_chest_rewards`），管理端可改门槛、启用与奖励组合；领取记录 `checkin_chest_claims(user_id, claim_month, chest_id)` 唯一键防重；迁移预置 4 张内部券模板与默认 5 档配置，券模板 `visible = 0` 不在领券中心展示 | 宝箱规则固定但门槛 / 奖励需要运营可调；全局模板比按月配置简单，符合当前需求；内部券避免用户从领券中心直接领走签到奖励；领取记录按月 + 宝箱唯一，重复领取返回 400 | 2026-11-30 落地（V46） |
| D52 | 数据报表采用「**统一报表端点 + `ReportProvider` 策略 + 同步导出**」：`/api/admin/reports/{type}`、`/api/merchant/reports/{type}` 预览，`/export?format=csv\|xlsx` 下载；CSV 手写 UTF-8 BOM、Excel 用 EasyExcel；预览 200 行、导出 5000 行上限；报表只读不缓存，V47 补 `orders.paid_at` / `orders.created_at` / `after_sales.refunded_at` / `after_sales.created_at` 索引；新增 `admin:report:view` / `admin:report:export` 权限码 | 四类报表的筛选、权限、限额与文件写出完全相同，差异只在聚合 SQL 与列；用 Provider 收拢差异，避免 16 个重复控制器方法和两套 CSV / Excel 写出。同步导出匹配当前数据量级与单实例，异步任务表 + 文件存储 + 轮询对演示项目收益不足；报表不缓存是因为管理端读取频率低、统计必须反映最新交易。新权限码复用现有 RBAC 与商家本店隔离 | 已落地（2026-11-30）；代价：请求线程内生成文件，超过 5000 行只能截断，将来要支持大数据量需改异步任务 |
| D53 | 顶栏角标统一治理：新增聚合读接口 `GET /api/badges`（购物车 / 消息未读 / 可领券一次返回）；购物车角标缓存失效改用 Spring 事务事件（`CartChangedEvent` + `@TransactionalEventListener(AFTER_COMMIT, fallbackExecution = true)`），不再在 5 个写路径手写 `evict`；不做「角标计算切面」或通用角标框架 | 角标是多个业务域在顶栏的投影，读侧聚合省掉每轮 3 个请求，写侧事件统一事务时序（有事务提交后删、无事务立即删）；各域计数语义不同（缓存计数 / 物化列汇总 / 列表派生），把计算切面化只会得到过度抽象的万能框架；AOP 注解式失效还有自调用不生效、SpEL key 失配两个坑，收益不如显式事件 | 2026-12-06 落地 |
| D54 | 删除会话走**新增 gRPC `DeleteSession`（additive，两仓库 proto 同步）**：agent 侧清 `chat_message` + `chat_session` 归属 + 检查点线程，Java 侧取消该会话 `PENDING_CONFIRM` 动作并删 `agent_sessions`；`query_runs` 保留；会话正在回复中禁止删除（Java `activeStreams` → 429）；前端「新会话」用 localStorage 标记，跨路由重进不恢复旧会话 | 删除要跨 agent 与 Java 两侧一致执行，HTTP 管理通道只认访问密钥、拿不到顾客身份，放 gRPC 才能复用 `x-user-id` 归属校验；`query_runs` 是内部审计与知识缺口报表的数据源，删会话不应连带销毁运营数据；删除不可恢复，二次确认与流式保护先于便利性；新会话标记修复「离开页面再回来又被恢复成旧会话」的错误续聊 | 2026-12-06 落地 |
| D55 | AI 客服对话的流式生命周期归**应用级 store**（`frontend/src/stores/agentChat.ts`），`AgentChatPanel` 只做视图；路由切换 / 面板卸载**不 abort、不调 Stop**，回答继续在后台生成；登出时 `reset()` 中止并清空；**不把流放到全局 SSE** | 面板随路由和消息工作台切换挂载 / 卸载，而 Java 侧一旦 SSE 断开就会 `CancellableContext.cancel` + gRPC `Stop`，把流放在组件里等于「切页面 = 取消回答」。对话是用户级状态，不是页面级状态，和 `chat` / `badge` store 一样应常驻；但只有一条 HTTP 流，不引入全局 SSE 的连接池问题。登出必须清空，避免同一标签换账号后看到上一个用户的消息 | 2026-12-06 落地 |
| D56 | 催发货 / 催退款**免确认**：Java 在 prepare 内完成校验与发送，动作直接落 `SUCCEEDED / FAILED`；两类统一只发 `notifications` 平台通知（`URGE_SHIPMENT` / `URGE_REFUND`），不写顾客—商家会话；升级前遗留的 `PENDING_CONFIRM` 催办草稿由 V49 一次性置 `CANCELLED`。商家端全局催办提示条**复用通知列表轮询**（10s + 回前台立即刷新），只展示最新一条未读催办通知，按创建时间 60 秒窗口自动消失，点击已读并跳订单页；**不加库、表、后端接口** | 催办是低危、可重复的提醒动作，用户明确要求去掉二次确认；发送留在 Java 的 prepare 内而不是再走 gRPC 内部事件，少一次跨进程往返，且工具返回时已是最终状态，agent 当轮就能如实回复。两类催办统一走通知，是因为平台通知有幂等键、未读角标和跳转链接，而站内聊天消息只适合顾客—商家对话，不适合平台代催。提示条复用现有通知读接口与 60 秒窗口，避免为一次性 UI 新建表；离线不补弹保证「最多存在 1 分钟」不被历史通知破坏 | 2026-12-06 落地（V49） |
| D57 | 订单进展主动回访复用 `agent_actions` 做**关注单**：新增类型 `ORDER_WATCH` 与等待状态 `PENDING`，`payload_json` 存目标状态 / 会话 / 目标文案，`expires_at` 7 天；催办成功后 Java 自动建关注（best-effort，失败不影响催办），用户说「发货了告诉我」时由 agent `watch_order` 调 `POST /internal/agent/watches` 建关注。`OrderStateService.transition` 发 `OrderStatusChangedEvent`，`@TransactionalEventListener(AFTER_COMMIT, fallbackExecution = true)` 交给专用线程池；`AgentOrderWatchService` 以 CAS `PENDING→EXECUTING` 防重，经现有 gRPC 内部事件 `order-watch-fired` 让 agent 用固定模板把回访写入原会话（以 `watchActionNo` 幂等），成功后 `SUCCEEDED`；失败有限重试，`@Scheduled` + Redis 锁的扫描任务兜底漏发 / 过期、目标不可达时提前 `CANCELLED`。发货复用 `ORDER_SHIPPED` 通知，退款完成在消息写入成功后新增 `AGENT_FOLLOWUP` 通知并链接 AI 会话；删除会话时未触发关注一并取消；触发前再校验会话归属，不存在则置 `CANCELLED`，不重建已删除会话；`GET /api/agent/actions` 不返回 `ORDER_WATCH`，关注单不渲染成聊天动作卡。不新增表 / 迁移，也不新增 gRPC RPC | 关注是「等待外部事件」而不是「等用户确认」，复用 `agent_actions` 直接获得归属、审计、过期与状态机，避免为一次性功能建表；事件驱动让 agent 不必轮询订单；内部事件复用现有 gRPC 通道，agent 拥有 `chat_message` 和话术，Java 只提供事实快照与触发。模板而非自由生成，保证发货 / 退款事实不被编造。发货已有 `ORDER_SHIPPED`，不重复发；退款完成原本没有顾客通知，补 `AGENT_FOLLOWUP` 是缺口最小的做法。当前单实例 + 进程内事件，扫描兜底覆盖漏发；多实例 / 跨进程可靠投递留给 MQ / outbox | 已实现（2026-12-06，implementation §3.27.1；联合栈 E2E 已验证：830 发货 / 退款、765 重走退款并点击通知直达会话） |
| D58 | 顾客端订单列表「退款/售后」标签改为按「**订单状态 `REFUNDING` / `REFUNDED` 或存在有效售后单**」筛选：`GET /api/orders` 新增 `scope=after-sale`；`OrderView` 附带 `afterSale`（`status` + `statusLabel`，进行中优先、同优先级取最新；`REJECTED` / `CANCELLED` 不算有效）。**订单状态保持单值**，售后状态只作为列表附加展示；D59 上线后售后申请会把订单切到 `AFTER_SALE`，本决策的售后单条件保留用于兼容存量数据；详情场景不带该字段（订单详情已有「售后记录」区块）。售后状态经 `AfterSaleService` 批量契约查询，订单模块不直接访问 `after_sales` 表 | 售后单独立建模（D16）后订单状态表达不了「售后进行中」，原标签只覆盖旧整单退款，导致有售后单的订单在列表里「看不见」；批量查询保证列表页每页一次售后查询，避免 N+1 | 2026-12-06 落地（implementation §3.62） |
| D59 | 售后申请驱动**订单状态切换**：新增 `OrderStatus.AFTER_SALE`（售后中）。`AfterSaleApplyService.apply` 在订单行锁事务内把 `PAID` / `SHIPPED` / `COMPLETED` 切到 `AFTER_SALE`，并用已有的 `orders.status_before_refund` 记录申请前状态；售后单结束（退款完成 / 驳回 / 撤销）时，若该订单无其他进行中售后单则恢复原状态，整单退完仍走 `REFUNDED`。`AFTER_SALE` 期间不可发货 / 确认收货 / 评价 / 取消，订单详情页不显示「申请售后」按钮（后端对同一订单其他订单项的申请接口暂保留，前端无入口）；AI 客服催退款对 `REFUNDING` 与 `AFTER_SALE` 都开放（2026-12-06 修正：售后中可催退款，催发货仍只允许 `PAID`）。订单状态仍是单值；不新增表 / 字段；上线前存量数据不回填，由 D58 的 `scope=after-sale` 的售后单条件兼容 | 用户反馈「申请了售后订单却还是待收货」不可接受：订单只有一个状态，进入售后就必须切换过去，不能订单与售后单各说各话。原设计「售后单独立、订单状态不变」只适合作为内部记录模型，不适合对用户展示的订单状态。恢复原状态保证驳回 / 撤销后订单回到正常履约；复用 `status_before_refund` 是因为旧整单退款与新售后单互斥（新入口一律售后单），不额外加字段 | 2026-12-06 落地（implementation §3.63） |
| D60 | AI 客服**查售后 + 订单商品关键词**：新增内部契约 `POST /internal/agent/after-sales/query`（`X-Agent-Ticket` 鉴权，只查票据用户；参数 `afterSaleNo` / `orderNo` / `status` / `limit`，最多 10 条），售后模块提供 `AfterSaleService.findForAgent(...)`，agent 模块只经契约取数；`POST /internal/agent/orders/query` 新增 `keyword`，用 `EXISTS (SELECT 1 FROM order_items oi WHERE oi.order_id = orders.id AND oi.product_name LIKE ...)` 过滤本人的订单。rag_helper 新增 `query_after_sales` 工具，`query_orders` 增加 `keyword` | 顾客最常给的是 `AS` 开头的售后单号，原订单查询只认订单号，客服只能反复要单号；「打印机订单」这类自然语言没有商品关键词入口。售后单与订单分离查询符合 D16 单独立模型；EXISTS 走 `order_items.order_id` 索引、最多 10 条，不新增表 / 迁移。工具描述明确「AS 单号用售后查询」，避免模型把售后单号当订单号 | 2026-12-06 落地（implementation §3.64） |
| D61 | AI 会话「有更新」实时推送：新增 `GET /api/agent/events`（SSE，按当前用户订阅，单实例内存 `SseEmitter` 注册表）；回访消息写入成功后 `AgentOrderWatchServiceImpl` 调 `AgentSessionEventService.notifySessionUpdated`，前端 `subscribeAgentEvents`（fetch 流，可带 Authorization）收到 `session-updated` 后刷新当前会话；更新属于**别的会话**时弹站内提示（点击直达）而不切换当前对话，同一会话 15 秒去重。只推「哪个会话有更新」，不推消息内容；断线 3 秒重连，10 秒轮询保留兜底；30 秒心跳、30 分钟连接超时 | 回访由后台异步写入 Mongo，浏览器没有推送通道，只能靠 10 秒轮询——用户感觉「要点通知 / 刷新才看到」。SSE 复用现有 fetch 流模式（与 D55 对话流同款），不引入 WebSocket；只推信号不推内容，避免两处维护消息与 PII。跨会话提示解决「关注被新会话刷新后，旧会话看不到回访」：既不能把 B 的消息塞进 A，也不能要求用户先点系统通知。单实例内存表与 D55 同口径，多实例需 Redis Pub/Sub 或 MQ | 2026-12-06 落地（implementation §3.65） |
| D62 | 短信验证码登录：新增匿名接口 `POST /api/auth/sms-code`（6 位码存 Redis `its-my-go:auth:sms-code:<phone>`，TTL 2 分钟；同号 60 秒 SETNX 冷却 + IP 限流；**演示模式响应直接回显 code**）与 `POST /api/auth/sms-login`（Lua 脚本原子「比对 + 删除」，一次性；错 5 次作废；按 phone 查 `users`，不存在则自动建 `CUSTOMER`：username `u<phone>`、随机 BCrypt 密码、昵称「手机用户XXXX」，`uk_username` 兜并发）。复用 JWT / `LoginResponse` / `users` 表，不新增表 / 迁移 | 用户明确要求仿黑马点评且验证码直接显示在顶部提示；演示项目没有短信通道，回显是最小实现。验证码是短生命周期一次性凭证，放 Redis 而不是 session / MySQL，天然 TTL 且多实例可共享；比对与删除必须原子（Lua），否则并发重放能重复登录。自动注册沿用黑马点评体验，但本项目 `users` 的 username / password 非空，需要生成；`phone` 无唯一索引，取最早一条，记为已知限制 | 2026-12-08 落地（implementation §3.66） |

**三条业务红线**（做任何功能都成立）：

1. **LLM 不直接写业务库** —— 只能「提议动作」，由 Java 校验并执行；
2. **风控不用 LLM** —— 规则判定，资损可解释、可复现；
3. **高危动作人工审批 + 全程审计** —— 退款审核、用户禁用、管理员变更都要留痕。

**维护规矩（防止文档再次漂移）**：

1. 需求 / 范围类改动只写 requirements；选型 / 架构 / 契约概览类改动只写 architecture；
   实现细节只写 implementation；**原 decisions-ecommerce 已删除，不要再新建重复的「需求 + 选型」文档**；
2. 状态、踩坑、操作步骤仍然只写 HANDOFF；
3. 契约以 `rag_helper/proto/agent.proto` 为准，本文 §4 只是说明性概览；改 proto 必须双端同步；
4. 四份文档若互相矛盾：状态以 HANDOFF 为准、实现以 implementation 为准，
   并回头修 requirements / architecture。

---

## 7. 已知限制与技术债

架构层面的已知问题只列在这里；完整清单（含高并发遗留项）见
[HANDOFF.md](../HANDOFF.md) §5 末尾。

| 限制 | 影响 | 备注 |
|---|---|---|
| 单实例 | SSE 在线状态、布隆预热、订单扫描都按单实例写 | 扩容前需 Redis Pub/Sub 或粘性会话 |
| 订单号冲突 | 高并发下会撞唯一索引，当前直接报错不重试 | 概率低，暂不处理 |
| 连接池默认 10 | 压测前必须调大 | 只在压测时用启动参数覆盖 |
| CI 无 MinIO | 4 条依赖 MinIO 的用例被跳过 | 已知缺口，非遗漏（`SKIP_MINIO_TESTS`） |
| 前端仅纯逻辑测试 | 页面/交互回归仍依赖手工走查 | T5 已覆盖状态 tag、权限指令、登录态；页面级 Playwright smoke 未做 |
| 生产（演示）无 HTTPS / 备份 / 监控 | 内网演示可接受，不可当真实运营环境 | 缺口表见 deployment.md |
| 无集中日志 / 指标 / 链路追踪 | dev 看控制台或 `.dev-logs/`；prod 仅 `logs/its-my-go.log` JSON 文件（未采集），无 metrics / tracing | 演示可接受；接入方向见 §3.8 |
| 售后与旧整单退款并存 | 两套入口、两套状态语义（`REFUNDING` vs 售后单） | 旧接口仅兼容历史；新入口统一走售后单，后续下线（D20） |
| 售后退款无真实资金流水表 | 部分退款只累计 `orders.refunded_amount` + 售后单记录 | 演示环境可接受；接真实支付时需补退款流水表 |
| 售后结果只有站内通知 | 无短信 / 邮件触达，离线用户感知弱 | 站内通知已覆盖商家与买家；外部通道未做 |
| 售后超时靠扫描 | 处理延迟上限 = 扫描间隔；单实例假设 | 参数可配；多实例时需分布式锁（现有 Redis 锁可复用） |
| 下单异步补账无 Outbox | MQ 发送失败/消息丢失时，靠 `CREATING` 超时扫描重投兜底，非严格一次 | 最坏延迟 = 扫描间隔（默认 2 分钟内重投）；接受“至少一次”语义 |
| `CREATING` 期间体验 | 订单可查但不可支付/取消，前端需轮询 | 正常窗口毫秒~秒级；补账失败会转 `CREATE_FAILED` 并显示原因 |
| async=false 降级模式 | 与异步模式是两条代码路径，测试需覆盖两者 | 默认测试用降级模式保持旧行为；异步路径单独测消费逻辑 |
| 订单关注走进程内事件 | 订单状态提交后若进程退出，可能漏发，靠定时扫描兜底；多实例没有跨进程投递 | 当前单实例可接受；扩容时改 MQ / outbox，关注单本身已在 DB |
| 关注扫描无专用索引 | `ORDER_WATCH` 扫描按 type/status 过滤，数据量大时是全表扫 | 当前 `agent_actions` 量小；真要做大需评估新增索引（属 schema 变更） |

---

## 8. 与详细实现文档的关系

- **本文**：选型、架构、边界、契约、决策 —— 读者是评审者、新加入者、要判断「为什么」的人；
- **[implementation.md](implementation.md)**：每条请求的流转、认证链路、每个机制的落地方式与坑
  —— 读者是改代码的人；
- 两者允许重复观点，但**细节只在 implementation**；本文若与 implementation 冲突，
  以实现为准并回头修本文。

---

## 9. 跨仓库协作（Java ↔ rag_helper）

**分工**：浏览器 ↔ Java 是 REST + SSE；Java ↔ agent 是 gRPC（问答链路）+ 内部 HTTP（工具回调）。
对接的「字段」以 rag_helper 的 `proto/agent.proto` 为准；「说明」在 rag_helper 的
`docs/architecture.md` §4；「前提」在其 `docs/requirements.md` §4。

**契约变更的固定顺序**（顺序错了必返工）：

1. 两边 HANDOFF 各读一遍现状；
2. **先定契约**（proto / 两个新文档的 §4）—— 改它 = 改双方；
3. rag_helper 侧实现 + 回归（`.venv/Scripts/python.exe -m app.core.regression`）+ `eval_judge check`；
4. Java 侧实现 + `./mvnw test`；
5. 两边分别同步文档（各自 requirements / architecture / implementation / HANDOFF）并 commit / push；
6. 端到端：`rag_helper/deploy.sh joint` → Java 侧真实聊一轮 / 上传一份 MD 验证导入。

> rag_helper 2026-11-05 做过一次文档归并：`evolution-plan.md` 与 `docs/decisions-evolution.md`
> **已删除**（内容并入 `docs/requirements.md` / `docs/architecture.md`）；原 evolution-plan
> §5 / §6 对应现 `docs/architecture.md` §4 与 `docs/requirements.md` §4，
> `proto/agent.proto` 字段未变。

**管理端代理三条线**（都不属于 gRPC 契约，新增时**不改 proto**，浏览器也不直连 agent）：

| 管理域 | Java 端点 | rag_helper 端点 | 密钥 |
|---|---|---|---|
| 知识库导入 | `/api/admin/knowledge/**` | 8001 `/upload`、`/documents`、`/status` 等 | `AGENT_IMPORT_KEY` |
| 智能体评测 | `/api/admin/agent-eval/**` | 8002 `/eval/**` | `AGENT_EVAL_KEY` |
| 知识缺口（2026-11-06） | `/api/admin/knowledge-gaps/**` | 8001 `/knowledge-gaps*`（5 个） | `AGENT_IMPORT_KEY` |

知识缺口的流程是「机器挖缺口 → **人工核实** → 发布入库」，rag_helper 侧的草稿接口只生成文本、
不落库；发布复用既有导入链路，返回 `taskId` 后由平台用知识库页的进度接口轮询。

