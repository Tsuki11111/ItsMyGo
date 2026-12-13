# 架构选型 · 一次买够（ItsMyGo）

> **本文定位**：回答「**选了什么、为什么选它、整体长什么样、契约怎么对接**」。
> 「要做什么、做到什么程度」在 [docs/requirements.md](requirements.md)；
> 「具体怎么实现、代价是什么」在 [docs/implementation.md](implementation.md)（代码的镜像）；
> 「当前状态 / 坑 / 操作」以 [HANDOFF.md](../HANDOFF.md) 为准；
> 接口清单与字段见 [docs/api.md](api.md)；部署见 [docs/deployment.md](deployment.md)；
> 决策记录（D1–D62）见 [docs/decisions.md](decisions.md)。
>
> 跨仓库：客服智能体的契约源码是 `rag_helper/proto/agent.proto`，
> 契约说明见 `rag_helper/docs/architecture.md` §4，对接前提见
> `rag_helper/docs/requirements.md` §4。
>
> 归并说明：原 `docs/decisions-ecommerce.md`（已于 2026-11-05 删除，原文可用 `git log` 查）
> 的技术选型、中间件约定与对接契约并入本文；
> 需求、验收、范围外、里程碑并入 [docs/requirements.md](requirements.md)。
> 2026-12-13：原 §6 决策表迁至 [docs/decisions.md](decisions.md)，D 编号不变；
> 本文新增 §3.11「数据存储结构设计」。

---

## 0. 文档定位与权威关系

| 问题 | 看哪里 |
|---|---|
| 要做什么 / 验收标准 / 范围外 | [docs/requirements.md](requirements.md) |
| 选了什么技术、为什么、整体架构、契约对接 | **本文** |
| 每个决策的内容、理由与现状（D1–D62） | [docs/decisions.md](decisions.md) |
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
| 事件体 | `OrderCreatedEvent { orderIds:[...], cartItemIds:[...] }` | 只传“要补哪些订单、清哪些购物车行”；消费端**不信任事件数据**，以 DB 中 `CREATING` 订单/明细为准做幂等 |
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

### 3.11 数据存储结构设计（MySQL / Redis / RabbitMQ）

> 本节回答「数据放在哪、长什么样、为什么这么放」。逐条实现与代码位置见
> [implementation.md](implementation.md)；表结构以 Flyway 迁移 `V1–V49` 为准。
> 对象存储（MinIO）只存图片，URL 约定见 §4.5，不在本节展开。

**三条总原则**：

1. **MySQL 是事实源，Redis 是加速层**：订单、库存、券、售后、关注、抽奖记录的最终状态都在
   MySQL；Redis 里的库存计数、奖池、角标、票据即使全部丢失，也只能影响性能或要求重新领票，
   不能改变已经成交的事实。
2. **Redis 每个 key 必须带 TTL，且以 `its-my-go:` 开头**：共用实例是 `volatile-lru`，
   无 TTL 的 key 在内存打满时会淘汰别人、并让后续写入失败；多步写入一律用 Lua 把
   「写值 + 设过期」放进一次执行，避免中途崩溃留下永久 key。
3. **MQ 只做异步与延迟，不承担事实**：消息至少一次投递，消费端按数据库状态做幂等；
   发送失败、消费失败、进程崩溃都由数据库扫描任务兜底。

#### 3.11.1 MySQL：按业务域的表结构

全部表 `InnoDB` + `utf8mb4`，主键 `BIGINT AUTO_INCREMENT`，金额 `DECIMAL(10,2)`，
时间 `DATETIME`；迁移脚本 `V1–V49` 按时间追加，Flyway 启动自动执行。

**用户、权限与平台**

| 表 | 关键列 / 约束 | 设计要点 |
|---|---|---|
| `users` | `username` 唯一；`password`（BCrypt）、`nickname`、`phone`、`avatar`、`role`、`merchant_id`、`status` | `role` 只是粗粒度用户类型（CUSTOMER / MERCHANT / ADMIN）；细粒度管理权限在 RBAC 表。`phone` 无唯一索引，短信登录按最早一条匹配（D62 已知限制） |
| `roles` / `permissions` / `role_permissions` / `admin_user_roles`（V36） | `permissions.code` 唯一；两张关联表均复合主键 | RBAC1（固定角色 + 权限码）；只约束 ADMIN，商家 / 顾客仍用 `users.role`；`RBAC_ENABLED` 默认关（D26 / D33） |
| `admin_invitations`（V29） | 邀请 token、目标子角色、过期时间、使用时间 | 管理员邀请制；一次性与过期由服务层校验 |
| `admin_audit_logs`（V25） | 操作人、动作、目标、明细、时间 | 管理端审计只追加；与业务日志分开（§3.8） |
| `user_agent_preferences`（V33） | 用户客服偏好 | 低频配置，读多写少 |
| `platform_policy` / `platform_policy_section`（V39） | 规则正文与分节 | 平台规则内容，管理端维护、顾客只读 |

**商品与目录**

| 表 | 关键列 / 约束 | 设计要点 |
|---|---|---|
| `categories`（V4） | 父 id、名称、排序、状态 | 分类树整体缓存（§3.11.2） |
| `products` | `merchant_id`、`category_id`、`name`、`brand`、`main_image` / `thumb_image`、`price` / `stock` / `sales`、`has_specs`、`detail`、`status`、`archived_at` | **`price` / `stock` / `sales` 是 SKU 的冗余汇总**：只为列表页分页与「¥x 起」展示，避免 join SKU 聚合；价格与库存真相在 `product_skus`（V9）。`archived_at` 支撑「下架 → 归档 → 无引用物理清理」（D27） |
| `product_specs` / `product_spec_values`（V9） | `product_id` / `spec_id`、名称或值、排序 | 规格定义与候选值；值可改名 / 删除，所以订单侧必须快照 |
| `product_skus`（V9） | `product_id`、`spec_value_ids`、`spec_text`、`price`、`stock`、`sales`、`image` / `thumb_image`、`status`；唯一键 `(product_id, spec_value_ids)` | **库存真相**。`spec_value_ids` 是升序、逗号分隔的规格值 id，空串代表默认 SKU，唯一键顺带保证每个商品只有一条默认 SKU；写入前必须按数值排序去重 |
| `product_price_history`（V34） | 商品、旧价、新价、时间 | 改价审计，不参与交易计算 |
| `reviews`（V14） | 商品、用户、评分、内容、`merchant_id` 快照、状态 | 商家端按店过滤；商品物理清理前检查引用（D30） |
| `product_questions` / `product_answers`（V30） | 商品、用户、内容、回答、状态 | 商品问答；同样属于商品引用 |
| `user_favorites` / `user_footprints`（V13） | 用户 + 商品、时间 | 收藏与足迹；商品清理前检查引用 |

**购物车与交易**（核心）

| 表 | 关键列 / 约束 | 设计要点 |
|---|---|---|
| `cart_items` | `user_id`、`product_id`、`sku_id`、`quantity`、`selected`；`uk_user_product(user_id, product_id)`（V6）、`uk_user_sku(user_id, sku_id)`（V10） | 同一用户同一商品 / 同一 SKU 只占一行；重复加购走数量累加。两个唯一键覆盖「按商品加购」与「按 SKU 改规格」两条入口 |
| `orders` | 见下方列组 | 平台核心聚合根；按店拆单后一次结算生成多张订单（D9） |
| `order_items` | 见下方列组 | 订单快照，展示不 join 当前商品 |
| `payments`（V8） | `payment_no` 唯一；`order_id` **唯一**；`order_no` 冗余；`user_id`、`amount`、`method`、`status`（SUCCESS / REFUNDED）、`paid_at` / `refunded_at` | 一单最多一条成功支付流水；`uk_order_id` 是并发重复支付的最后一道闸，业务状态机在前、唯一键兜底 |

`orders` 的列组：

| 列组 | 列 | 说明 |
|---|---|---|
| 身份 | `order_no`（唯一）、`user_id`、`merchant_id` | `merchant_id` 决定商家端可见范围 |
| 金额 | `original_amount`、`discount_amount`、`total_amount`、`refunded_amount` | `original_amount` 是优惠前商品总额；`total_amount` 是**实付**；`discount_amount` 是优惠额；`refunded_amount` 累计已退，等于 `total_amount` 即整单退完（D17） |
| 状态 | `status`、`status_before_refund`、`create_error`、`create_attempts` | 状态机集中定义在 `OrderStatus`（含 `CREATING` / `CREATE_FAILED` / `AFTER_SALE`）；`status_before_refund` 供退款驳回 / 售后结束恢复；`create_error` / `create_attempts` 是异步补账失败原因与重投次数（V32） |
| 收货快照 | `receiver`、`phone`、`address` | 下单时快照；用户改地址 / 删地址不影响历史订单（D8） |
| 券快照 | `user_coupon_id`、`coupon_name`、`discount_amount` | 券退回后可能被新订单复用，历史订单只能读快照，不能 join `user_coupons` |
| 旧退款记录 | `refund_reason`、`refund_applied_at`、`refund_handled_at` | 旧整单退款接口保留期间的记录（D20） |
| 时间 | `paid_at`、`shipped_at`、`completed_at`、`cancelled_at`、`created_at`、`updated_at` | 超时扫描与报表的时间依据 |

`orders` 索引：`uk_order_no`；`idx_user_id`；`idx_status`；
`idx_merchant_status(merchant_id, status, id)`；`idx_orders_merchant_paid / created`（V26）；
`idx_orders_status_created(status, created_at)`（V32，补账与超时扫描）；
`idx_orders_paid_at`、`idx_orders_created_at`（V47，报表）。索引全部跟真实查询走。

`order_items` 的列：`order_id`、`product_id` / `sku_id`（**仅供追溯**）、
`product_name`、`product_image`、`spec_text`、`unit_price`、`quantity`、`subtotal`；
索引 `idx_order_id`。商品改名、改价、删规格都不能改变历史订单。

**售后**

| 表 | 关键列 / 约束 | 设计要点 |
|---|---|---|
| `after_sales`（V31） | `after_sale_no` 唯一；`order_id` / `order_no` 快照、`user_id`、`merchant_id`、`type`、`status`、原因、`evidence_images`（JSON 文本）、`apply_amount`、`refund_amount`、`reject_reason`、退货单号 / 承运商、`review_deadline` 与各生命周期时间 | 一次售后诉求的完整生命周期；一个订单可有多条售后（D16）。索引：`idx_after_sale_user(user_id, created_at)`、`idx_after_sale_merchant(merchant_id, status, created_at)`、`idx_after_sale_status(status, review_deadline)`、`idx_after_sale_return(status, shipped_back_at)`、`idx_after_sale_order(order_id)`、报表用的 `refunded_at` / `created_at`（V47） |
| `after_sale_items` | `after_sale_id`、`order_item_id`、商品 / SKU / 名称 / 图片 / 规格 / 单价快照、`quantity`、`refund_amount`；唯一键 `(after_sale_id, order_item_id)` | 支持按项、按数量部分退款；唯一键防止同一订单项在同一售后单里重复计入 |
| `after_sale_reasons` | `code` 唯一、`label`、`sort`、`status` | 平台维护的原因字典；申请时按 code 引用，展示按 label |

**优惠券**

| 表 | 关键列 / 约束 | 设计要点 |
|---|---|---|
| `coupons`（V15） | `merchant_id`（NULL = 平台券）、`discount_type`（AMOUNT / RATE）、`threshold_amount`、`discount_amount`、`discount_rate`、`total_count`、`claimed_count`、有效期、`status`、`visible` | 券模板；`visible = 0` 是签到宝箱内部券，不在领券中心展示（D51）；索引 `idx_status_valid(status, valid_to)`、`idx_merchant_status` |
| `user_coupons` | 用户、模板、名称 / 门槛 / 减免 / 折扣率 / 有效期**快照**、`status`（UNUSED / USED / EXPIRED）、`used_order_id`、`source`（CLAIM / LOTTERY）、`source_id` | 领取时快照，模板后续修改不影响已领券；`uk_user_coupon_source(user_id, coupon_id, source, source_id)` 允许领券中心与抽奖各持一张（D45）；`uk_used_order(used_order_id)` 保证一张订单最多用一张券；`idx_user_status`、`idx_user_merchant` |

**客服、通知与审计**

| 表 | 关键列 / 约束 | 设计要点 |
|---|---|---|
| `conversations`（V19） | `customer_user_id`、`merchant_id`、最后消息 id / 预览 / 时间、双方未读数、双方已读指针 | 一店一客一会话，唯一键 `(customer_user_id, merchant_id)`；未读与已读指针避免每次 count 消息表 |
| `messages`（V19） | `conversation_id`、发送者、`content_type`、`content`、`card_data`（JSON 快照） | 消息只追加；`idx_conversation(conversation_id, id)` 支撑按会话翻页 |
| `agent_sessions`（V20） | 用户与 agent 会话映射 | 删除会话时一并清理（D54）；agent 侧消息存 Mongo，不在本库 |
| `agent_actions`（V21） | `action_no` 唯一、`user_id`、`session_id`、`target_id`、`type`、`status`、`payload_json`、`summary_json`、`result_json`、`expires_at` | `payload_json` 是**服务端执行快照**，确认时只按它执行；状态含待确认 / 执行中 / 成功 / 失败 / 取消 / 过期，以及关注单的 `PENDING`（D57）；索引 `idx_user_status`、`idx_target`、`idx_session` |
| `notifications`（V35） | `user_id`、`type`、`title`、`content`、`link`、`biz_key`、`read_at` | `uk_notification_user_biz(user_id, biz_key)` 做事件幂等（biz_key 为 NULL 时不受限）；`idx_notification_user_read(user_id, read_at, created_at)` 支撑未读与列表 |

**活动与签到**

| 表 | 关键列 / 约束 | 设计要点 |
|---|---|---|
| `activities`（V40，V42 由 `lottery_activities` 改名） | `type`（LOTTERY）、`description`、`primary_color`、`cover_image`、`start_at`、`end_at`、`status` | 活动主表，抽奖只是第一种类型；`end_at` 允许 `NULL` 表示无限期（D47）；`idx_type_start`、`idx_status_end` |
| `lottery_prizes` | `activity_id`、名称、`image`、`weight`、`prize_type`（COUPON / PHYSICAL）、`coupon_id`、`stock` | `stock` 是**初始**库存，实时剩余以 Redis 奖池 `SCARD` 为准（D38）；`weight` 决定中奖概率，前端扇区只做视觉（D40） |
| `lottery_draw_records` | `activity_id`、`user_id`、`draw_date`、`draw_no`、`prize_id`、`prize_code`、`result` | 每次抽奖一条（含谢谢参与）；`uk_activity_user_day_no(activity_id, user_id, draw_date, draw_no)` 是并发资格的最终兜底（D42 / D50）；`uk_prize_code` 防重复发奖 |
| `lottery_prize_claims`（V44） | `draw_record_id` 唯一、活动 / 奖项 / 用户、`status`（PENDING_ADDRESS / PENDING_SHIPMENT / SHIPPED）、收货地址快照、运单号 | 实物奖品独立领取单，不塞进 `orders`（D44） |
| `user_lottery_chances`（V46） | `user_id` 主键、`balance` | 额外抽奖次数余额；扣减用条件更新 `balance >= 1` 防超发（D50） |
| `checkin_records`（V46） | `user_id`、`sign_date`、`energy`；唯一键 `(user_id, sign_date)` | 签到事实源；Redis Bitmap 丢失时从这里重建（D48） |
| `checkin_chests` / `checkin_chest_rewards` / `checkin_chest_claims`（V46） | 档位 / 能量门槛 / 启用；奖励类型（COUPON / LOTTERY_CHANCE）与数量；领取记录唯一键 `(user_id, claim_month, chest_id)` | 宝箱规则运营可调；领取记录唯一键防重复领取（D51） |

**商家与其他**

| 表 | 关键列 / 约束 | 设计要点 |
|---|---|---|
| `merchants`（V16） | 店铺主体、联系人、状态、发货地址（V23） | 商家端数据范围按 `merchant_id` 过滤 |
| `shipments`（V22） | 订单、承运商、运单号、节点时间 | 演示用虚拟物流，不接真实快递（D19） |

**跨域约定**

- **快照优先**：订单、订单项、售后项、用户券都保存下单 / 领取时的名称、价格、图片、地址；
  历史数据不依赖当前商品或地址，`product_id` / `sku_id` / `order_item_id` 只用于追溯与关联查询。
- **唯一约束兜底并发**：`uk_order_no`、`payments.uk_order_id`、`uk_user_coupon_source`、
  `uk_activity_user_day_no`、`uk_prize_code`、`uk_notification_user_biz`、`uk_user_sku`、
  `uk_after_sale_no`、`uk_after_sale_item` —— 应用层校验负责体验，唯一键负责最终正确性。
- **状态流转用 CAS**：`UPDATE ... WHERE id = ? AND status = ?`，影响 0 行视为已被并发处理；
  合法流转集中在 `OrderStatus` 与各服务入口，不散落到控制器。
- **Flyway 只增不改**：`V1–V49` 已执行脚本不可修改，新变更追加 `V50+`；
  改 schema / 删列 / 跑迁移必须先确认（CLAUDE.md 边界）。

#### 3.11.2 Redis：key 目录与失效策略

开发连共用实例的 db0，测试实例连 db1（`SPRING_DATA_REDIS_DATABASE=1`）；
key 前缀统一 `its-my-go:`，与同实例的其他项目隔离。所有 key 必须带 TTL。

**（1）库存、购物车与下单**

| Key 模式 | 类型 | TTL | 用途 / 失效与降级 |
|---|---|---|---|
| `its-my-go:stock:sku:{skuId}` | String（整数） | 30 分钟 ±5 分钟抖动 | Redis 预扣后的实时库存；未命中从 `product_skus` 懒加载。DB 条件更新才是最终真相；键丢失只影响预判，不产生超卖 |
| `its-my-go:stock:sku:{skuId}:loading` | Hash（锁） | 5 秒 | 库存回源互斥锁，防热点 key 过期时的缓存击穿 |
| `its-my-go:order-token:{userId}:{token}` | String | 10 分钟 | 下单一次性令牌；`DEL` 原子消费，两个并发只有一次成功；业务失败时 `restore` 还回令牌 |
| `its-my-go:cart:count:{userId}` | Hash（`count`、`builtAt`、`sku:{id}`） | 5 分钟 ±20% | 顶栏购物车角标，只服务高频轮询；写路径与下单补账只删 key，不更新；读命中不续期，避免活跃用户永远看到旧值；Redis 故障降级直查 MySQL（D37 / D53） |
| `its-my-go:cart:count:{userId}:loading` | Hash（锁） | 5 秒 | 角标重建互斥锁 |

**（2）缓存与身份**

| Key 模式 | 类型 | TTL | 用途 / 失效与降级 |
|---|---|---|---|
| `its-my-go:product:{id}` | String（JSON） | 10 分钟 ±20% | 商品详情 Cache-Aside；更新 / 归档后删缓存。缓存故障直接回源，不影响正确性 |
| `its-my-go:category:tree` | String（JSON） | 30 分钟 ±20% | 分类树；变更时删缓存，TTL 兜底 |
| `its-my-go:bloom:product` | Bitmap（2²⁰ 位，6 个哈希） | 7 天，写入时续期 | 商品 ID 布隆过滤器，防缓存穿透；每天 04:17 从 MySQL 全量重建，先写 `:rebuilding` 临时 key 再 `RENAME`，避免重建窗口把全部商品判为不存在 |
| `its-my-go:auth:user:{userId}` | String（JSON） | 60 秒 | 认证身份快照（role / merchantId / status）；角色变更主动 evict，60 秒是兜底（D10） |
| `its-my-go:rbac:perm:{adminUserId}` / `its-my-go:rbac:roles:{adminUserId}` | String（CSV） | 60 秒 | 管理端子角色与权限码；权限变更 evict |
| `its-my-go:rbac:all-permissions` | String（CSV） | 5 分钟 | 权限码全量列表，管理端低频读 |

**（3）票据、一次性凭证与限流**

| Key 模式 | 类型 | TTL | 用途 / 失效与降级 |
|---|---|---|---|
| `its-my-go:chat:ticket:{ticket}` | String（userId） | 60 秒 | SSE 连接票据；`GETDEL` 一次性消费，避免 JWT 进 URL（D12） |
| `its-my-go:agent:tool-ticket:{ticket}` | String（`userId` / `sessionId`） | 10 分钟 | gRPC 工具票据；一轮内可多次回调，随轮次过期（D14） |
| `its-my-go:agent:action-token:{actionNo}` | String | 600 秒（可配） | 动作确认令牌；`GETDEL` 一次性消费 |
| `its-my-go:agent:form:{userId}:{formId}` | String | 660 秒 | 会话内表单一次性提交；`SETNX` 抢占，Redis 故障降级放行 |
| `its-my-go:agent:profile:{userId}` | String（JSON） | 30 分钟 | 客服用的用户画像缓存 |
| `its-my-go:auth:sms-code:{phone}` | String | 2 分钟 | 短信验证码；Lua 原子「比对 + 删除」，错 5 次作废（D62） |
| `its-my-go:auth:sms-cooldown:{phone}` | String | 60 秒 | 同号发送冷却（`SETNX`） |
| `its-my-go:auth:sms-fail:{phone}` | String（计数） | 2 分钟 | 验证码错误次数，新码重置 |
| `its-my-go:rate:{scene}:{identity}` | String（计数） | 窗口长度（如 60 秒） | 固定窗口限流；`INCR + EXPIRE` 一条 Lua；Redis 故障 fail-open（D7） |

**（4）锁、抽奖与签到**

| Key 模式 | 类型 | TTL | 用途 / 失效与降级 |
|---|---|---|---|
| `its-my-go:after-sale:scan-lock` / `its-my-go:order-timeout:scan-lock` / `its-my-go:order-create:scan-lock` / `its-my-go:product-cleanup:scan-lock` | Hash（锁） | 默认 240 秒（可配） | 各扫描任务互斥，保证单实例内只有一个执行者 |
| `its-my-go:agent:watch-scan-lock` | Hash（锁） | 55 秒 | 订单关注扫描互斥 |
| `its-my-go:agent:watch:{actionNo}` | Hash（锁） | 30 秒 | 关注投递防重；关注单本身在 MySQL，锁过期后扫描会重试 |
| `its-my-go:agent:urge-prepare:{type}:{userId}:{orderId}` / `its-my-go:agent:urge-send:{actionNo}` / `its-my-go:agent:urge-refund-send:{actionNo}` | Hash（锁） | 30 秒 | 催办 prepare 与发送的并发防重 |
| `its-my-go:lottery:participants:{activityId}:{yyyyMMdd}` | Set | 2 天 | 当天已抽奖用户，按天分 key，跨天自动失效（D42） |
| `its-my-go:lottery:prize-pool:{activityId}:{prizeId}` | Set（奖券码） | 活动结束 +1 天；无限期活动 365 天 | 实时奖池；`SPOP` 原子领奖不超发；MySQL 写入失败时把奖券放回（D38 / D46 / D47） |
| `its-my-go:lottery:winners:{activityId}` | Set | 同上 | 中奖名单缓存，MySQL 是权威 |
| `its-my-go:lottery:initialized:{activityId}:{prizeId}` | String | 同上 | 奖池已初始化标记；过期后按 MySQL 已发奖券排除重建 |
| `its-my-go:lottery:init-lock:{activityId}` | Hash（锁） | 初始化期 | 同一活动奖池只灌一次 |
| `its-my-go:checkin:{yyyyMM}:{userId}` | Bitmap | 次月 8 号 | 第 1 天 = bit 0；MySQL `checkin_records` 是事实源，位图丢失按当月记录重建（D48） |

**Redis 使用约定**

- 缓存一律 Cache-Aside：读未命中抢锁回源，写库后**删缓存而不是更新缓存**，TTL 兜底；
  商品 / 分类 TTL 加 ±20% 抖动，库存加 ±5 分钟抖动，避免同批 key 集体过期（D5）。
- 限流、表单消费等保护性组件在 Redis 故障时 fail-open；缓存与角标故障降级查库；
  库存预扣依赖 Redis，Redis 不可用时下单失败 —— 宁可不可用，不可超卖。
- 所有多步写入用 Lua：库存预扣、角标重建、限流 `INCR + EXPIRE`、签到 `SETBIT + EXPIRE`、
  奖池 `SADD + EXPIRE`、锁的 `HSET + PEXPIRE`。
- 分布式锁 `RedisLock` 的结构是 Hash：field = 实例 id + 线程 id，value = 重入次数；
  可重入、无看门狗，TTL 必须远大于一次业务耗时。

#### 3.11.3 RabbitMQ：拓扑、消息体与可靠性

本项目自有容器 `its-my-go-rabbitmq`；只有两条拓扑，均为 direct exchange + durable queue。

| 用途 | Exchange | Queue | Routing key | TTL / 死信 |
|---|---|---|---|---|
| 超时关单（延迟） | `its-my-go-order-timeout-exchange` | `its-my-go-order-timeout-delay-queue` | `order-timeout-delay` | 队列级 `x-message-ttl = order-timeout.minutes`（默认 30 分钟，上限 3 天）；到期死信到同一 exchange 的 `order-timeout-work` |
| 超时关单（消费） | 同上 | `its-my-go-order-timeout-work-queue` | `order-timeout-work` | 无 TTL；消费者按 orderId 幂等取消（D11） |
| 下单异步补账 | `its-my-go-order-created-exchange` | `its-my-go-order-created-queue` | `order-created` | 无 TTL / 无死信（D21 / D22） |

**消息体**

| 消息 | Body | Header / properties | 消费语义 |
|---|---|---|---|
| 超时关单 | `String.valueOf(orderId)` | `messageId = orderNo`；`X-Trace-Id = traceId` | `cancelIfExpired(orderId, minutes)`：按状态 + `NOW()` 幂等；已支付 / 已取消 / 未到期正常 ack |
| 订单创建 | JSON `OrderCreatedEvent { orderIds, cartItemIds }` | `X-Trace-Id = traceId` | `settle`：先 CAS `CREATING → PENDING_PAYMENT` 抢到订单，再扣 DB 库存 / 占券 / 清购物车行；重复消费在 CAS 处被挡掉。事件只传引用，不传需要信任的业务数值 |

**可靠性设计**

- **发送侧**：超时关单发送失败只记日志，`OrderTimeoutScanJob`（默认 5 分钟、Redis 锁）兜底；
  下单补账消息在同步事务提交后发送，`OrderCreationScanJob`（默认 60 秒、`CREATING` 超时
  120 秒、最多重投 3 次）兜底。
- **消费侧**：业务失败先做失败收尾（`CREATE_FAILED` + 回补 Redis / 券），再 `reject` 且不重投，
  避免无限重投；临时异常也直接 reject，交给扫描。
- **不追求严格一次**：至少一次投递 + 数据库状态幂等；失败最坏延迟 = 扫描间隔。
- **队列级 TTL**：所有延迟消息超时时间一致，先进先过期，不会有「长 TTL 消息堵住短 TTL 消息」
  的队头阻塞；代价是改 `order-timeout.minutes` 需要重建队列（HANDOFF §5）。
- **开关**：`ORDER_TIMEOUT_MQ_ENABLED=false` 关闭超时 MQ，`ORDER_CREATE_ASYNC=false`
  退回同步补账；测试与无 MQ 环境两个都关，扫描与同步路径仍可工作。
- **进程内事件不走 MQ**：`OrderStatusChangedEvent`（订单关注）、`CartChangedEvent`（角标失效）
  是 Spring 事务事件，单实例可用；多实例要换 MQ / outbox（§7 已知限制）。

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
| 文档分层（requirements / architecture / implementation / HANDOFF + decisions 决策记录） | 每份文档读者明确，减少互相漂移 | 改动要按分类落到对的文档（见 §6 维护规矩） |

---

## 6. 决策记录与维护规矩

**决策记录（D1–D62）已于 2026-12-13 抽离到 [docs/decisions.md](decisions.md)**：
D 编号是稳定标识，全仓（HANDOFF、requirements、implementation、提交记录、rag_helper 对接说明）
按编号引用，**永不重排、永不复用**；新增决策一律追加到该文档表尾，编号 = 当前最大值 + 1，
被推翻的决策只改「现状」列并注明替代决策，不删除原行。

**三条业务红线**（做任何功能都成立）：

1. **LLM 不直接写业务库** —— 只能「提议动作」，由 Java 校验并执行；
2. **风控不用 LLM** —— 规则判定，资损可解释、可复现；
3. **高危动作人工审批 + 全程审计** —— 退款审核、用户禁用、管理员变更都要留痕。

**维护规矩（防止文档再次漂移）**：

1. 需求 / 范围类改动只写 requirements；选型 / 架构 / 契约概览类改动只写 architecture；
   决策记录只写 [decisions.md](decisions.md)（追加编号，不改历史行）；
   实现细节只写 implementation；**原 decisions-ecommerce 已删除，不要再新建重复的「需求 + 选型」文档**；
2. 状态、踩坑、操作步骤仍然只写 HANDOFF；
3. 契约以 `rag_helper/proto/agent.proto` 为准，本文 §4 只是说明性概览；改 proto 必须双端同步；
4. 文档之间若互相矛盾：状态以 HANDOFF 为准、实现以 implementation 为准，
   并回头修 requirements / architecture；决策以 decisions 的编号记录为准。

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

