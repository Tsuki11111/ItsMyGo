# 架构选型 · 一次买够（ItsMyGo）

> **本文定位**：回答「**选了什么、为什么选它、整体长什么样、契约怎么对接**」。
> 「要做什么、做到什么程度」在 [docs/requirements.md](requirements.md)；
> 「具体怎么实现、代价是什么」在 [docs/implementation.md](implementation.md)（代码的镜像）；
> 「当前状态 / 坑 / 操作」以 [HANDOFF.md](../HANDOFF.md) 为准；
> 接口清单与字段见 [docs/api.md](api.md)；部署见 [docs/deployment.md](deployment.md)；
> 决策记录（D1–D71）见 [docs/decisions.md](decisions.md)。
>
> 跨仓库：客服智能体的契约源码是 `rag_helper/proto/agent.proto`，
> 契约说明见 `rag_helper/docs/architecture.md` §4，对接前提见
> `rag_helper/docs/requirements.md` §4。
>
> 归并说明：原 `docs/decisions-ecommerce.md`（已于 2026-11-05 删除，原文可用 `git log` 查）
> 的技术选型、中间件约定与对接契约并入本文；
> 需求、验收、范围外、里程碑并入 [docs/requirements.md](requirements.md)。
> 2026-12-13：原 §6 决策表迁至 [docs/decisions.md](decisions.md)，D 编号不变；
> §3 重组为八个架构视图（运行形态 / 模块地图 / 领域模型 / 关键链路 / 横切机制 /
> 数据存储 / 前端 / 演进边界），原「数据存储结构设计」编号为 §3.6。

---

## 0. 文档定位与权威关系

| 问题 | 看哪里 |
|---|---|
| 要做什么 / 验收标准 / 范围外 | [docs/requirements.md](requirements.md) |
| 选了什么技术、为什么、整体架构、契约对接 | **本文** |
| 每个决策的内容、理由与现状（D1–D71） | [docs/decisions.md](decisions.md) |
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
| 后端形态 | **Spring Boot 4.1.1 模块化单体**（多模块 Maven，单进程单 jar） | 练手项目要的是业务建模与 gRPC 接入，不是分布式治理；按大领域拆 Maven 模块用编译期依赖守边界，构建与调试仍是一个进程 | 不拆微服务；模块只经契约 / 端口交互，不共享 mapper（D63）；多实例问题留到需要时再说 |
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
| 日志 | **SLF4J + Logback**（Boot 默认；prod 用 logstash JSON encoder，dev 控制台 UTF-8） | 单体不引入额外日志框架；JSON 便于将来接采集；traceId 由 MDC 统一注入 | 不引入 ELK / Loki / Prometheus（演示环境无集中平台）；详见 §3.5.4 与 implementation §3.28 |
| 报表导出 | **手写 CSV（UTF-8 BOM）+ EasyExcel 4.x** | CSV 零依赖、Excel 用户可直接打开；EasyExcel 流式写、API 比裸 POI 简单 | 新增一个依赖（间接带 POI）；只支持同步导出 + 5000 行上限，大数据量需换异步任务（D52） |

**Boot 4 的四个结构化差异**（动手前必读）：自动配置拆成独立模块、Jackson 3 包名 `tools.jackson`、
MyBatis-Plus 分页插件拆包、`spring-boot-starter-aspectj` 改名。详见 HANDOFF §5.1–§5.4、§5.9。

---

## 3. 总体架构

> 本节按**架构视图**组织，而不是按功能上线顺序：运行形态 → 模块边界 → 领域模型 → 关键链路 →
> 横切机制 → 数据存储 → 前端 → 演进边界。每个视图只回答一类问题；里程碑、日期与踩坑只记在
> [HANDOFF.md](../HANDOFF.md)，决策编号（D1–D71）见 [decisions.md](decisions.md)。

### 3.1 运行形态与组件

| 组件 | 宿主机端口 | 说明 |
|---|---|---|
| 前端（Vite / Nginx） | 5173 / 8088 | 开发用 Vite，部署用 Nginx（同源反代 `/api`、商品图、`/rag-images`） |
| 后端（Java） | 8080 | REST + SSE；`/internal/agent/**` 只在内网 |
| MySQL / Redis / MinIO | 3306 / 6379 / 9000·9001 | 本机共用容器（本项目不另起） |
| RabbitMQ | 5672 / 15672 | 本项目自有（`its-my-go-rabbitmq`） |
| agent（rag_helper） | 8001 / 8002 / 8003 | 导入 / HTTP·评测 / gRPC；联合部署时走 `rag-*` 别名 |

**运行链路**：浏览器只跟 Java 说话；Java 单体承担认证、业务、页面与 SSE 转发；
需要智能客服时经 gRPC 调 agent，agent 反向回调 `/internal/agent/**`（短期票据，模型不参与身份）。
三条边界与部署形态见 §1.2、§1.3，端口与环境变量见 [deployment.md](deployment.md)。

**单实例假设**：SSE 注册表、布隆预热、订单/售后扫描都按单实例写；多实例需要 Redis Pub/Sub、
分布式锁或 MQ，见 §3.8 与 §7。

### 3.2 模块地图与依赖规则

代码按**三层**拆成 3 个 Maven 模块（对标 sky-take-out 的 common / pojo / server），仍打成一个可执行 jar、跑一个进程（模块化单体，D65 替代 D63 的八模块划分）；目录按标准 Spring Boot 技术层组织，**不再按业务域分子包**（D67–D71）。
`controller → service → mapper` 是单向依赖；模块依赖只能沿链向下，业务域之间不再有编译期边界，靠统一分层包与代码评审约束。

**模块依赖图**：

```
itsmygo-app          启动、controller(59：admin 20 / merchant 10 / internal 2 / api 27)、
                     service(48 接口) / service.impl(52 接口实现) / service.support(25 无接口服务与协作组件)、
                     mapper(52)、aspect(2)、config(3)、task(8 定时任务)、mq(9 MQ 拓扑 / 发送 / 消费)、
                     runner(3 启动初始化)、listener(2 事件监听)、cache(8 业务缓存)、security(3 认证与安全配置)、
                     properties(13 @ConfigurationProperties)、util(2)、agent(client 5 / support 4，买小购)、
                     resources、src/main/proto/agent.proto、全部测试（integration + 同构单测）
  └──> itsmygo-model   dto(100) / entity(46) / vo(80) / enums(11)（包根 com.tsuk1.itsmygo.*，无 pojo 中间层）
          └──> itsmygo-common  共享内核（common 根 Result/ResultCode、audit、cache、lock、constants、event、exception、logging、ratelimit、security、storage、util）
```

`app` 依赖 `model` / `common`；`model` 只依赖 `common`；`common` 不依赖任何业务模块，也不包含 `service` 包、业务配置或业务缓存。项目根目录 `lua/` 存放 11 个 Redis Lua 脚本，由 `itsmygo-common` 打包到 classpath `lua/`（D71）。

| Maven 模块 | 职责 | 主要契约 / 边界 |
|---|---|---|
| `itsmygo-common` | 根包 `common`（`Result` / `ResultCode`）、`common.audit`（`@AdminAudit`）、`common.cache`（`RedisCacheHelper` 通用 Cache-Aside）、`common.lock`（`RedisLock` 通用分布式锁）、`common.constants`（24 个 `XxxConstants`）、`common.event`（购物车 / 订单领域事件）、`common.exception`、`common.logging`（`RequestIdFilter`）、`common.ratelimit`（注解与限流器）、`common.security`（`CurrentUser` / `TokenIssuer` / `JwtService` / `PermissionReader`，含 jjwt 依赖）、`common.storage`（`StorageService` / `StorageServiceImpl`）、`common.util`（`TransactionCallbacks` / `RedisScriptUtils`） | **共享内核**：不依赖任何业务模块、不含业务配置 / 业务缓存，不出现 `service` 包；基础设施包 `storage` / `security` 按内聚约定端口与实现同包 |
| `itsmygo-model` | `dto`（100）/ `entity`（46）/ `vo`（80，含 SSE 协议 `ChatEvent`）/ `enums`（11，状态与类型枚举） | 共享模型；只被依赖，不反向依赖 |
| `itsmygo-app` | 启动类 `ItsMyGoApplication`、`controller`（按访问面分子包：`admin` 20 / `merchant` 10 / `internal` 2 / `api` 27）、`service`（48 接口）/ `service.impl`（52，仅接口实现）/ `service.support`（25，无接口具体服务与协作组件）、`mapper`（52）、`aspect`（`RateLimitAspect`、`AdminAuditAspect`）、`config`（Agent 线程池 / MinIO / MyBatis-Plus）、`task`（8，仅 `@Scheduled` 定时任务）、`mq`（9，RabbitMQ 拓扑 + 发送器 + 消费者）、`runner`（3，`AdminBootstrapRunner` / `PlatformPolicySeedRunner` / `ProductBloomFilterWarmupRunner`）、`listener`（2，事务事件监听）、`cache`（8，`ProductCache` / `CategoryTreeCache` / `AuthIdentityCache` / `CartCountCache` / `ProductBloomFilter` / 签到 / 抽奖业务缓存及 `CartCountSnapshot`）、`security`（3，`SecurityConfig` / `JwtAuthenticationFilter` / `AuthIdentityResolver`）、`properties`（13 个 `@ConfigurationProperties`）、`util`（2，`PlatformPolicyParser` / `ReportFormatUtils`）、`agent`（`client` 5 + `support` 4，买小购）、`resources`（`application.yml`、Flyway 迁移、政策种子）、`src/main/proto/agent.proto` 与生成 stub、全部测试（`src/test`） | 接入与装配层 + 全部业务实现；Controller 薄、装配不含业务规则；外部契约以 `proto/agent.proto` 为准；测试全部集中在 app 模块 |

**原跨模块端口（合并后保留为普通接口）**：

- `ChatCardProvider`（`service`）提供商品卡 / 订单卡快照，`ChatCardProviderImpl`（`service.impl`）实现，
  `ChatServiceImpl` 只依赖接口；订单支付 / 发货流通知客服时传共享 DTO `ChatOrderNotice`（`dto`）。
- `MerchantAdminQueryPort`（`service`）提供商户维度的经营聚合与最近订单，
  `MerchantAdminQueryPortImpl`（`service.impl`，`AdminOperationsMapper` + `OrderMapper`）实现，
  `MerchantServiceImpl` 只依赖接口。
- 切面统一放 `itsmygo-app` 的 `com.tsuk1.itsmygo.aspect` 包：`AdminAuditAspect` 切点
  `execution(public * com.tsuk1.itsmygo.controller..Admin*Controller.*(..))`（`..` 覆盖 `controller.admin` 子包），
  直接注入 `AdminAuditService` 写 `AdminAuditLog`（不再需要 `AdminAuditRecorder` 端口）。

**分层与落位规则（D67–D71）**：

- **app 业务层**：`controller` 只按访问面分 `admin`（`/api/admin/**`）/ `merchant`（`/api/merchant/**`）/
  `internal`（`/internal/agent/**`）/ `api`（顾客与匿名接口），不按业务域分子包；`service` 只放接口（48），
  `service.impl` 只放实现这些接口的类（52），无接口的具体服务 / 协作组件放 `service.support`（25；
  订单拆分、售后协作、抽奖、聊天流 / 票据、Agent 协作等）；`ReportFormatUtils` 是跨 provider / exporter
  共用的工具，放 `util`。`mapper` 平铺。
- **技术层入口**：所有 `@Scheduled` 只在 `task`（`ProductBloomFilter` 只保留缓存读写，预热在
  `runner.ProductBloomFilterWarmupRunner`、每日重建在 `task.ProductBloomFilterRefreshJob`；会话 SSE 心跳
  调度在 `task.AgentSessionHeartbeatJob`）；所有 RabbitMQ 配置 / 发送 / 消费只在 `mq`；所有
  `@TransactionalEventListener` 只在 `listener`；所有 `ApplicationRunner` 只在 `runner`；`SecurityConfig`、
  `JwtAuthenticationFilter`、`AuthIdentityResolver` 收拢在 `security`；业务缓存组件统一在 app 的 `cache`（业务层通过它们访问）；全部
  `@ConfigurationProperties` 在 app 的 `properties`。
- **model**：去掉 `pojo` 中间层，`com.tsuk1.itsmygo.dto` / `entity` / `vo` / `enums` 四包平铺；枚举不混在
  实体 / DTO 包；SSE 事件协议 `ChatEvent` 归 `vo`，app 不再有 `event` 包。领域事件仍在 `common.event`。
- **common**：只放共享内核与通用基础设施，不放业务配置、业务缓存或业务解析器；根包只留 `Result` /
  `ResultCode`，`RedisCacheHelper` 归 `common.cache`，`RedisLock` 归 `common.lock`，`TransactionCallbacks` 归
  `common.util`，`CurrentUser` 归 `common.security`；基础设施包（`storage` / `security`）端口与实现同包，
  应用服务层保持 `service` / `service.impl` 分离。
- **agent**：保留在 app，不并入 common；内部按技术角色分 `agent.client`（`AgentGateway` + gRPC 客户端）
  与 `agent.support`（`AgentEventConverter` / `AgentFormGuard` / `AgentSseSink` / `AgentToolTicketStore`）。
- **命名约定（D69）**：类名后缀对应层次 / 职责——`Controller` / `Service` / `ServiceImpl` /
  `Mapper`（仅 MyBatis）/ `Properties` / `Config` / `Aspect` / `Filter` / `Listener` / `Job` /
  `Runner` / `Consumer` / `Publisher` / `Store` / `Converter` / `Resolver` / `Utils`；非 service 层的
  支撑组件不用 `Service` 后缀，非 MyBatis 持久层不用 `Mapper` 后缀；Controller 名称体现访问面与业务语义
  （如 `ConsumptionReportController`、`AgentUserProfileController`）。
- **缓存边界（D70）**：`common.cache` 只放与业务无关的通用 Cache-Aside（`RedisCacheHelper`），
  不含业务 key / TTL / Redis 专用数据结构；通用锁 `RedisLock` 独立在 `common.lock`；Redis key 前缀与
  `redisKey()` 统一在 `CommonConstants`。`app.cache` 按业务域封装缓存组件（`ProductCache` /
  `CategoryTreeCache` / `AuthIdentityCache` / `CartCountCache` / `CheckinRedisStore` / `LotteryRedisStore` /
  `ProductBloomFilter`，`CartCountSnapshot` 为角标快照），业务服务只通过 app 缓存组件访问缓存。
- **Redis Lua 脚本（D71）**：所有 Redis Lua 脚本统一以 `.lua` 文件平铺在项目根目录 `lua/`
  （库存、限流、锁、购物车角标、签到、抽奖、布隆过滤器、短信校验），由 `itsmygo-common`
  打包到 classpath `lua/`，组件经 `common.util.RedisScriptUtils#load(fileName, resultType)` 加载；
  类内只保留 `static final RedisScript` 引用，不再写内联文本块，也不进 `common.constants`。
- **历史包路径**：如 `service.<domain>`、`common/<domain>`、`pojo.dto` 等已移除，需要时看 git 历史与
  decisions D65–D71。

**依赖规则**：

- **外部系统一律在边界后**：agent 走 `AgentGateway`，MinIO 走 `StorageService`，JWT 走
  `TokenIssuer`；换实现不改业务层。
- **域间按接口交互**：例如订单需要售后状态时调 `AfterSaleService`，客服需要订单时走内部
  `/internal/agent/orders/query`，不直接 join 对方的表；原端口倒置接口保留，不要绕过。
- **新代码放对位置**：按技术层放——controller 只做接入；业务规则进 `service.impl`（实现接口）或
  `service.support`（无接口组件）；共享 DTO / VO / 实体 / 枚举放 `itsmygo-model` 的对应包；跨模块公共设施
  放 `itsmygo-common`；配置属性放 app 的 `properties`；**不要按业务域新建子包**。
- **常量统一放 `common.constants`（D66）**：业务值常量（状态字符串、Redis key 前缀 / TTL、分页上限、
  表头、正则等）按领域放进 `itsmygo-common` 的 `com.tsuk1.itsmygo.common.constants.XxxConstants`，
  不在实体 / 服务里另建 `static final`；`SecureRandom`、gRPC `Metadata.Key`、
  可变注册表等运行时对象留在原类，不进常量类；Redis Lua 脚本统一放项目根目录 `lua/`（D71）。
- **测试全部位于 `itsmygo-app/src/test`**：集成测试统一放 `com.tsuk1.itsmygo.integration`（含 `ApiTestBase`），
  单元测试放与被测类相同的包名（例如 `runner`、`agent.support`、`cache`、`mq`、`task`、`service.impl`、
  `service.support`、`util`、`common.*`）。

### 3.3 核心领域模型与状态机

#### 3.3.1 商品、SKU 与库存

- **商品是列表聚合，SKU 是交易真相**：`products.price / stock / sales` 是冗余汇总，只服务列表页
  分页与「¥x 起」；价格、库存、销量的最终值在 `product_skus`。下单、扣库存、退款回补一律以
  SKU 为单位。
- **SKU 组合键**：`spec_value_ids` 是升序、逗号分隔的规格值 id，空串代表默认 SKU；
  唯一键 `(product_id, spec_value_ids)` 保证同一商品不会出现重复组合。
- **库存两层防线**：Redis Lua 预扣挡流量，MySQL `WHERE stock >= ?` 条件更新是最终裁决；
  Redis 键丢失从 `product_skus` 重载，不产生超卖（D4）。
- **生命周期**：上架 / 下架 → 下架 ≥180 天自动归档（可恢复）→ 归档 ≥30 天且无订单 / 售后 /
  评价 / 问答 / 收藏 / 足迹引用才物理清理；图片暂不删除（D27、D30）。

#### 3.3.2 交易：购物车 → 订单 → 支付

**购物车**：同一用户同一 SKU 只占一行，重复加购累加数量；`selected` 只影响结算勾选，
不影响库存。下单成功后按 `cartItemIds` 清理本次购买的行。

**订单状态机**（合法流转集中在 `OrderStatus`，服务层用 CAS 条件更新，不散落判断）：

```
CREATING ──补账成功──> PENDING_PAYMENT ──支付──> PAID ──发货──> SHIPPED ──确认收货──> COMPLETED
    │                       │                      │              │
    │                       └──取消──> CANCELLED    └──退款/售后──> REFUNDING / AFTER_SALE
    └──补账失败/超时──> CREATE_FAILED（终态）                         │
                                                          REFUNDED / 恢复原状态
```

- **按店拆单**：一次结算按 `merchant_id` 生成多张订单，每张订单独立履约、独立售后。
- **快照**：订单保存收货人 / 电话 / 地址，订单项保存商品名、图片、规格、单价；商品改价、
  用户改地址都不能改变历史订单（D8）。
- **金额口径**：`original_amount` 优惠前总额，`discount_amount` 优惠额，`total_amount` 实付，
  `refunded_amount` 累计已退；部分退款按项等比分摊，尾差归最后一次（D17）。
- **约束**：只有 `PENDING_PAYMENT` 可取消；已支付订单不允许取消，退款统一走售后（D28）；
  `CREATING` 期间不可支付、不可取消。

**支付**：模拟支付只改状态并写 `payments`；`order_id` 唯一键保证一单最多一条成功支付流水，
状态机与唯一键双保险。

#### 3.3.3 售后

**模型**（V31）：

| 表 | 关键字段 | 说明 |
|---|---|---|
| `after_sales` | `after_sale_no`（唯一）、`order_id`、`merchant_id`、`user_id`、`type`、`status`、原因、凭证、`apply_amount`、`refund_amount`、退货单号、`review_deadline`、各时间戳 | 一次售后诉求的完整生命周期 |
| `after_sale_items` | `after_sale_id`、`order_item_id`、商品 / 规格 / 单价快照、`quantity`、`refund_amount` | 支持按项、按数量部分退款 |
| `after_sale_reasons` | `code`（唯一）、`label`、`sort`、`status` | 平台维护的原因字典 |

**状态机**：

```
PENDING_REVIEW ──同意(REFUND_ONLY)──────────> REFUNDED
      │   └──同意(RETURN_REFUND)──> WAITING_RETURN ──买家填单号──> RETURN_SHIPPED
      │                                                              │
      │                                                     商家确认收货 → REFUNDED
      ├──驳回（必填理由）──> REJECTED（可再次申请）
      └──买家撤销──> CANCELLED
```

**金额口径**：项金额 = 订单项单价 × 退款数量；优惠按订单**等比分摊**
（`项小计 × totalAmount / originalAmount`），尾差归最后一次退款；**券只在订单全部退完时退回**，
部分退款不退券；无运费字段（D17）。

**订单状态联动**：申请售后时订单切到 `AFTER_SALE` 并用 `status_before_refund` 记录原状态；
售后单全部结束（退款 / 驳回 / 撤销）后恢复原状态，整单退完进入 `REFUNDED`（D59）。

**超时处理**：`AfterSaleScanJob`（`@Scheduled` + Redis 锁）——商家 48h 未审核自动同意；
退货寄出 7 天未确认自动收货并退款；参数可配，不引入 MQ（D18）。

#### 3.3.4 营销资产：优惠券、活动、抽奖、签到

- **优惠券**：模板 `coupons` 与用户券 `user_coupons` 分离；用户券在领取时快照名称、门槛、
  减免 / 折扣率与有效期。类型支持满减（AMOUNT）与折扣（RATE）；来源区分领券中心（CLAIM）
  与抽奖（LOTTERY），唯一键 `(user_id, coupon_id, source, source_id)` 允许两种来源各持一张。
  一张订单最多用一张券（`used_order_id` 唯一），券只在整单退完时退回（D45、D49）。
- **活动与抽奖**：`activities` 是活动主表，抽奖是 `type = LOTTERY`；奖项按 `weight` 加权，
  Redis Set 承担实时奖池与 `SPOP` 原子领奖，MySQL 抽奖记录与唯一键是最终事实；实物奖品生成
  独立领取单 `lottery_prize_claims`，不塞进订单（D38–D47）。
- **签到**：`checkin_records` 是事实源，Redis Bitmap 按「用户 + 月」记录每日签到；
  能量按工作日 10 / 周末 20 累加，宝箱按全局档位发券或额外抽奖次数（D48–D51）。
  所有 Redis 结构都可从 MySQL 重建。

#### 3.3.5 客服动作与通知

- **客服对话**：浏览器 ↔ Java 走 SSE，Java ↔ agent 走 gRPC；agent 只生成回复与动作草稿，
  不直接写业务库。
- **动作状态机**：`agent_actions` 保存服务端执行快照（`payload_json`），状态为
  `PENDING_CONFIRM → EXECUTING → SUCCEEDED / FAILED / CANCELLED / EXPIRED`；
  确认接口只收 `action_no`，用户看到什么就执行什么（D14）。
- **订单关注**：复用 `agent_actions`，类型 `ORDER_WATCH`、等待状态 `PENDING`；
  订单状态提交后经进程内事件触发投递，CAS `PENDING → EXECUTING` 防重，7 天过期，
  扫描任务兜底漏发（D57）。
- **站内通知**：`notifications` 以 `(user_id, biz_key)` 唯一键做事件幂等；订单、售后、催办、
  回访等事件统一写通知，前端铃铛轮询读取（D34、D56）。三条业务红线见 §6。

### 3.4 关键业务链路

#### 3.4.1 下单与支付

```
浏览器 → POST /api/orders（带提交令牌）
  ── 同步段（一个事务）──
  → Security：JWT → AuthIdentityResolver 推导 role / merchantId
  → OrderService：校验令牌 → 校验商品 / SKU / 店铺 / 券 → 按 store 分组拆单
      → StockService：Redis Lua 预扣（挡流量）
      → 写 orders（status=CREATING，金额 / 收货快照）+ order_items（快照）
  → 事务提交后发 MQ「订单已创建」事件
  → 返回 CheckoutView（订单状态「创建中」）

  ── 异步段（MQ 消费，一个事务）──
  → CAS CREATING → PENDING_PAYMENT 抢到订单
  → DB：UPDATE product_skus SET stock = stock - ? WHERE stock >= ?
  → DB：优惠券条件占用、清空本次购物车行、商品汇总更新
  → 提交后为每张订单发延迟消息（默认 30 分钟超时关单）
  → 任一步失败：回滚 + 回补 Redis / 券 + 订单置 CREATE_FAILED（写原因）
```

- **提交令牌**：进入结算页领取，`DEL` 原子消费；并发连点只有一次成功（D6）。
- **读己所写**：同步段先落占位订单，订单立即可查；前端轮询到 `PENDING_PAYMENT` 才可支付。
- **失败兜底**：`CREATING` 超时扫描重投（最多 3 次），仍失败转 `CREATE_FAILED`；
  `async=false` 时同步执行同一套补账逻辑，供测试与无 MQ 环境使用。
- **超时关单**：延迟队列到期后 `cancelIfExpired` 按状态 + `NOW()` 幂等取消；
  MQ 不可用时数据库扫描兜底（D11）。
- **支付**：只允许 `PENDING_PAYMENT` 支付；写支付流水后订单转 `PAID`，进入履约。

#### 3.4.2 售后申请与退款

1. 顾客对已支付 / 已发货 / 已完成的订单按项申请售后，服务层对订单行 `SELECT ... FOR UPDATE`，
   计算申请金额并把订单切到 `AFTER_SALE`；
2. 商家或平台 CAS 审核：同意（仅退款直接退款；退货退款进入 `WAITING_RETURN`）或驳回；
3. 买家填退货单号 → 商家确认收货 → 执行退款、累计 `orders.refunded_amount`、按需退券；
4. 售后单结束，若订单没有其他进行中的售后，恢复申请前状态；整单退完进入 `REFUNDED`；
5. 超时由 `AfterSaleScanJob` 自动处理；所有补偿（库存 / 券 / 支付流水）复用同一套按订单项的
   方法，旧整单退款接口与新售后单并存（D16、D20）。

#### 3.4.3 客服问答与动作确认

```
浏览器 → POST /api/agent/converse（SSE）
  → Java：校验登录 → 签发工具票据 → gRPC Converse(authorization, x-user-id, x-agent-tool-ticket)
  → agent：输入护栏 → 主 agent 编排 subagent → 必要时回调 /internal/agent/**
  → Java：事件流（start / trace / delta / usage / final / error）逐条转 SSE
  → 前端：渲染执行流 / 正文 / 商品卡；动作卡按 sessionId 从 Java 拉取
```

- **动作**：agent 只 `prepare` → Java 落 `agent_actions` → 用户确认 → Java 用服务端快照执行
  → 内部事件（`order-confirmed` / `urge-*-confirmed`）→ agent 写一条 assistant 消息。
- **关注**：催办成功或用户明确要求「有进展告诉我」→ Java 落关注单 → 订单状态提交后投递
  `order-watch-fired` → agent 按订单快照模板写回原会话。
- **流式生命周期**：对话流归前端应用级 store，路由切换 / 面板卸载不中断回答；会话更新经
  `GET /api/agent/events` 推送信号，不推消息内容（D55、D61）。

#### 3.4.4 通知与主动回访

- 订单支付、售后退款、催办等事件写 `notifications`；顾客 / 商家 / 管理员铃铛按可见性轮询，
  未读延迟 ≤30 秒（D24、D34）。
- 关注单触发时，Java 先校验会话归属，再经 gRPC 内部事件让 agent 写回访消息；随后发
  `AGENT_FOLLOWUP` 通知并链接到原会话。
- 前端：铃铛 / 角标 30 秒轮询（回前台立即刷新），会话历史 10 秒轮询，另有
  `session-updated` SSE 作为实时信号；通知 `link` 直接带业务主键或会话 id。

#### 3.4.5 管理端报表导出

四类只读聚合报表：销售汇总（按日）、商品销售（按商品 / SKU）、商户经营汇总（仅平台）、
售后汇总（按日 / 店铺）。两端共用一套能力：

```
GET /api/admin/reports/{type}          → 预览（表头 + 前 200 行）
GET /api/admin/reports/{type}/export   → CSV / XLSX 同步下载
GET /api/merchant/reports/{type}       → 商家端同上，merchantId 取自登录态
```

- **策略**：四类报表各实现一个 `ReportProvider`，service 统一做日期校验、5000 行上限、
  权限与格式分派；控制器只接收参数与写文件。
- **口径**：成交按支付时间、退款按售后单退款完成时间；旧整单退款与售后单退款不重复计算。
- **不缓存**：管理端低频只读，统计必须反映最新交易；V47 只补查询索引（D52）。
- **同步导出**：单次最多 5000 行，直接写响应流，不落盘、不建任务表；超过上限需改异步任务。

### 3.5 横切机制

#### 3.5.1 认证、授权与数据范围

```
JWT(userId) → AuthIdentityResolver（按库实时推导，60 秒缓存）
  → ROLE_CUSTOMER / ROLE_MERCHANT / ROLE_ADMIN_<SUBROLE>
  → ADMIN 额外加载权限码（RBAC：roles / permissions / role_permissions）
  → SecurityContext.authorities = ROLE_* + 权限码
  → ① SecurityConfig URL 前缀粗筛
  → ② @EnableMethodSecurity + @PreAuthorize 细粒度
  → ③ 服务层数据范围：ADMIN=ALL；MERCHANT=本店；CUSTOMER=本人
```

- **JWT 只带 userId**：角色、商户归属、禁用状态按库实时推导；角色变更立即生效，旧 token
  不会继续持有已撤销的权限（D10）。
- **越权一律 404**：不泄露资源是否存在；前端按「不存在」处理。
- **RBAC 只约束 ADMIN**：商家 / 顾客仍用 `users.role` 作为用户类型；`RBAC_ENABLED` 默认关闭，
  关闭时管理员全通；P2.1（邀请时选子角色）确认不做（D26、D33）。
- **前端只负责体验**：权限码用于菜单 / 按钮显隐，后端方法级校验才是可信边界。

#### 3.5.2 缓存、库存与幂等

- **缓存三防**：商品 ID 布隆过滤器挡穿透；热点 key 过期用互斥锁防击穿；TTL 加随机抖动防雪崩
  （D5）。缓存一律 Cache-Aside，写库后删缓存而不是更新缓存。
- **库存两层**：Redis Lua 预扣 + MySQL 条件更新；Redis 只做预判，数据库条件更新是最终真相；
  失败补偿只回补已存在的键，避免凭空造库存（D4）。
- **幂等**：下单令牌防重复提交；订单状态 CAS 防重复流转；支付 `order_id` 唯一；通知
  `(user_id, biz_key)` 唯一；抽奖 `(activity, user, day, no)` 唯一；售后项 `(after_sale_id,
  order_item_id)` 唯一。
- **降级**：缓存 / 角标故障降级查库；限流与表单消费 fail-open；库存依赖 Redis，Redis 不可用时
  下单失败（宁可不可用，不可超卖）。key 目录与 TTL 见 §3.6.2。

#### 3.5.3 异步消息、定时任务与事件

**两条 RabbitMQ 拓扑**：

| 用途 | 关键元素 | 语义 |
|---|---|---|
| 超时关单 | delay queue（队列级 TTL）→ 死信到 work queue | 到期 `cancelIfExpired`，按状态 + `NOW()` 幂等；发送失败由扫描兜底 |
| 下单补账 | `order-created` 事件（只传 `orderIds` / `cartItemIds`） | 至少一次消费；CAS 抢订单后扣库存 / 占券 / 清购物车；失败收尾后不重投 |

**定时扫描**（`@Scheduled` + Redis 锁）：

| 任务 | 作用 | 默认节奏 |
|---|---|---|
| `OrderTimeoutScanJob` | 超时未支付订单取消 | 5 分钟 |
| `OrderCreationScanJob` | `CREATING` 超时重投补账 | 60 秒，超时 120 秒，最多 3 次 |
| `AfterSaleScanJob` | 48h 未审核自动同意、7 天未确认收货自动退款 | 5 分钟 |
| `AgentOrderWatchScanJob` | 关注单漏发 / 过期兜底 | 60 秒 |
| `ProductCleanupJob` | 商品归档 / 无引用清理 | 默认关闭 + dry-run |

**进程内事件**：`OrderStatusChangedEvent`（订单关注）、`CartChangedEvent`（角标失效）是
Spring 事务事件，`AFTER_COMMIT` 触发；单实例可用，多实例需换 MQ / outbox（§7）。
MQ 拓扑与消息体细节见 §3.6.3，开关见 §3.5.6。

#### 3.5.4 限流、审计与可观测性

- **限流**：注解式 `@RateLimit` + Redis 固定窗口；登录、下单、发码等场景按 IP / 用户限流；
  统一入口、可一键关闭止血，Redis 故障 fail-open（D7）。
- **审计**：管理端高风险操作走 `@AdminAudit` → `admin_audit_logs`，可查询、可追责；
  应用日志只用于排障，两者字段与保留策略不同。
- **日志**：SLF4J + Logback；dev 控制台 UTF-8，prod 输出 JSON 文件（按天 + 100MB 滚动，
  保留 14 天）；`traceId` 由 `RequestIdFilter` 注入 MDC 并随 MQ 消息头传递。
- **当前缺口**：无集中日志、metrics、链路追踪；接入方向是 Loki / Promtail、Micrometer +
  Prometheus、OTel（§7）。

#### 3.5.5 文件与图片

- 商品图、头像、聊天图统一走 `StorageService` → MinIO；bucket 固定
  `its-my-go-product-images`，不碰 rag_helper 的 bucket。
- 数据库只存同源相对路径 `/its-my-go-product-images/...`；开发由 Vite、生产由 Nginx
  反代到 MinIO。`MINIO_PUBLIC_ENDPOINT` 必须保持 `/`，否则换 IP / 域名会裂图（D13）。
- 客服召回图走 `/rag-images/` → rag_helper 的 MinIO；展示层转换，不写回本库。
  详细约定见 §4.5。

#### 3.5.6 配置与开关

配置从根目录 `.env` 读入（不提交），键名与占位值同步维护在 `.env.example`。
主要运行开关：

| 开关 | 作用 | 默认 |
|---|---|---|
| `RBAC_ENABLED` | 管理端 RBAC 细粒度权限 | false（管理员全通） |
| `ORDER_TIMEOUT_MQ_ENABLED` | 超时关单走 RabbitMQ | true |
| `ORDER_TIMEOUT_SCAN_ENABLED` | 超时关单数据库扫描兜底 | true |
| `ORDER_CREATE_ASYNC` | 下单异步补账；false 退回同步链路 | true |
| `ORDER_CREATE_SCAN_ENABLED` | `CREATING` 超时重投 | true |
| `AFTER_SALE_SCAN_ENABLED` | 售后超时自动处理 | true |
| `PRODUCT_CLEANUP_ENABLED` / `PRODUCT_CLEANUP_DRY_RUN` | 商品归档 / 清理，默认只出报告 | false / true |
| `ITSMYGO_RATELIMIT_ENABLED` | 注解式限流总开关 | true |

三套环境（开发 / 演示 / 生产）的端口与启动方式见 [deployment.md](deployment.md)。

### 3.6 数据存储结构（MySQL / Redis / RabbitMQ）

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

#### 3.6.1 MySQL：按业务域的表结构

**通用约定**（以下各表不再重复说明）：

- 引擎 `InnoDB`、字符集 `utf8mb4`（`platform_policy` / `platform_policy_section` 显式
  `COLLATE utf8mb4_0900_ai_ci`）；**不使用外键**，引用完整性由服务层校验、唯一键和条件更新保证。
- 主键默认 `BIGINT NOT NULL AUTO_INCREMENT`；不是自增主键的表在字段表内注明。
- 金额统一 `DECIMAL(10,2)`，经纬度 `DECIMAL(10,6)`，时间统一 `DATETIME`（足迹 `viewed_at` 为毫秒精度 `DATETIME(3)`）。
- 字段表固定四列：**列 | 类型 | 可空 / 默认 | 约束与说明**。`NOT NULL / —` 表示非空且无默认值；
  `NULL / NULL` 表示可空且默认 `NULL`。唯一键（UK）、主键（PK）在约束列标出，其余索引在每张表末尾统一列出。
- **快照优先**：订单、订单项、售后项、用户券都保存下单 / 领取时的名称、价格、图片、地址、规格；
  历史数据不依赖当前商品或地址，`product_id` / `sku_id` / `order_item_id` 只用于追溯与关联查询。
- **并发兜底**：状态流转统一用条件更新 `UPDATE ... WHERE id = ? AND status = ?`，影响 0 行视为已被并发处理；
  应用层校验负责体验，唯一键负责最终正确性。
- **Flyway 只增不改**：`V1–V49` 已执行脚本不可修改，新变更追加 `V50+`；改 schema / 删列 / 跑迁移必须先确认（CLAUDE.md 边界）。

##### （1）用户、认证与 RBAC

**`users`** — 用户

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增；用户 ID |
| `username` | VARCHAR(32) | NOT NULL / — | UK `uk_username`；登录名 |
| `password` | VARCHAR(100) | NOT NULL / — | BCrypt 哈希 |
| `nickname` | VARCHAR(32) | NOT NULL / `''` | 昵称 |
| `phone` | VARCHAR(20) | NOT NULL / `''` | 手机号；无唯一索引，短信登录按最早一条匹配（D62 已知限制） |
| `avatar` | VARCHAR(255) | NOT NULL / `''` | 头像 URL |
| `status` | TINYINT | NOT NULL / `1` | `1` 正常 / `0` 禁用 |
| `role` | VARCHAR(16) | NOT NULL / `'CUSTOMER'` | `CUSTOMER` / `MERCHANT` / `ADMIN`；粗粒度用户类型，细粒度管理权限见 RBAC 表 |
| `merchant_id` | BIGINT | NULL / NULL | 所属商户；顾客与平台管理员为 `NULL` |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_username (username)`、`KEY idx_merchant (merchant_id)`、`KEY idx_user_role_status (role, status)`。

**`addresses`** — 收货地址

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `user_id` | BIGINT | NOT NULL / — | 所属用户 |
| `receiver` | VARCHAR(32) | NOT NULL / — | 收货人 |
| `phone` | VARCHAR(20) | NOT NULL / — | 联系电话 |
| `province` | VARCHAR(32) | NOT NULL / — | 省 |
| `city` | VARCHAR(32) | NOT NULL / — | 市 |
| `district` | VARCHAR(32) | NOT NULL / — | 区 / 县 |
| `detail` | VARCHAR(128) | NOT NULL / — | 详细地址 |
| `is_default` | TINYINT | NOT NULL / `0` | `1` 默认地址 / `0` 普通地址；默认唯一性由应用层保证 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`KEY idx_user_id (user_id)`。下单时地址复制为订单快照；并发创建默认地址存在间隙锁死锁风险（HANDOFF §5）。

**`roles`** — 管理端角色（RBAC1）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `code` | VARCHAR(64) | NOT NULL / — | UK `uk_roles_code`；`SUPER_ADMIN` / `OPERATOR` / `CUSTOMER_SERVICE` / `FINANCE` |
| `name` | VARCHAR(64) | NOT NULL / — | 角色名称 |
| `description` | VARCHAR(255) | NOT NULL / `''` | 角色说明 |
| `builtin` | TINYINT | NOT NULL / `1` | v1 固定角色，禁止改码 / 删除 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_roles_code (code)`。仅约束 `users.role = ADMIN` 的管理员；`RBAC_ENABLED` 默认关（D26 / D33）。

**`permissions`** — 权限点

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `code` | VARCHAR(96) | NOT NULL / — | UK `uk_permissions_code`；权限码，如 `admin:order:ship` |
| `name` | VARCHAR(64) | NOT NULL / — | 权限名称 |
| `module` | VARCHAR(32) | NOT NULL / — | 所属模块，如 `order` / `aftersale` / `merchant` |
| `type` | VARCHAR(16) | NOT NULL / — | `API` / `MENU` / `BUTTON` |
| `description` | VARCHAR(255) | NOT NULL / `''` | 权限说明 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间（无 `updated_at`） |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_permissions_code (code)`。

**`role_permissions`** — 角色与权限关联

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `role_id` | BIGINT | NOT NULL / — | 复合 PK；角色 ID |
| `permission_id` | BIGINT | NOT NULL / — | 复合 PK；权限点 ID |

索引：`PRIMARY KEY (role_id, permission_id)`、`KEY idx_role_permissions_permission (permission_id)`。无时间列。

**`admin_user_roles`** — 管理员与角色关联

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `user_id` | BIGINT | NOT NULL / — | 复合 PK；管理员用户 ID（`users.role = ADMIN`） |
| `role_id` | BIGINT | NOT NULL / — | 复合 PK；角色 ID |

索引：`PRIMARY KEY (user_id, role_id)`、`KEY idx_admin_user_roles_role (role_id)`。无时间列；V36 之前创建、没有角色行的历史管理员按 `SUPER_ADMIN` 处理。

**`admin_invitations`** — 管理员邀请

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `token_hash` | CHAR(64) | NOT NULL / — | UK `uk_admin_invitation_token`；邀请 token 的 SHA-256 十六进制 |
| `target_user_id` | BIGINT | NOT NULL / — | 被邀请的用户 ID |
| `invited_by` | BIGINT | NOT NULL / — | 发起邀请的管理员 ID |
| `approved_by` | BIGINT | NULL / NULL | 批准邀请的另一位管理员 ID |
| `status` | VARCHAR(20) | NOT NULL / `'PENDING_APPROVAL'` | 邀请状态；一次性与过期由服务层校验 |
| `expires_at` | DATETIME | NOT NULL / — | 过期时间 |
| `approved_at` | DATETIME | NULL / NULL | 批准时间 |
| `accepted_at` | DATETIME | NULL / NULL | 被邀请人接受时间 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_admin_invitation_token (token_hash)`、`KEY idx_admin_invitation_target (target_user_id, status)`、`KEY idx_admin_invitation_status (status)`。

**`admin_audit_logs`** — 管理端操作审计（只追加）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `actor_user_id` | BIGINT | NOT NULL / — | 操作人用户 ID |
| `actor_username` | VARCHAR(32) | NOT NULL / `''` | 操作人用户名快照 |
| `action` | VARCHAR(64) | NOT NULL / — | 稳定动作码，如 `ORDER_SHIP` |
| `target_type` | VARCHAR(32) | NOT NULL / `''` | 目标类型 |
| `target_id` | BIGINT | NULL / NULL | 目标 ID；无具体目标时为空 |
| `summary` | VARCHAR(255) | NOT NULL / `''` | 动作中文摘要 |
| `result` | VARCHAR(16) | NOT NULL / — | `SUCCESS` / `FAILED` |
| `error_message` | VARCHAR(512) | NOT NULL / `''` | 失败原因 |
| `ip` | VARCHAR(64) | NOT NULL / `''` | 来源 IP |
| `user_agent` | VARCHAR(512) | NOT NULL / `''` | 浏览器 UA |
| `trace_id` | VARCHAR(64) | NOT NULL / `''` | 关联运行日志 traceId |
| `detail` | TEXT | NULL / NULL | `method + URI + query`，不含请求体 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间（无 `updated_at`） |

索引：`PRIMARY KEY (id)`、`KEY idx_audit_created (created_at)`、`KEY idx_audit_action (action, created_at)`、`KEY idx_audit_actor (actor_user_id, created_at)`、`KEY idx_audit_result (result, created_at)`。

**`user_agent_preferences`** — 顾客客服偏好（买小购三开关）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `user_id` | BIGINT | NOT NULL / — | PK；平台用户 ID |
| `promotion_enabled` | TINYINT(1) | NOT NULL / `0` | 智能推广：默认关，用户主动开启 |
| `web_search_enabled` | TINYINT(1) | NOT NULL / `1` | 联网搜索：默认开 |
| `stream_enabled` | TINYINT(1) | NOT NULL / `0` | 流式输出：默认关 |
| `last_promotion_date` | DATE | NULL / NULL | 上次智能推广日期（每天最多推荐一次） |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间（无 `created_at`） |

索引：`PRIMARY KEY (user_id)`。没有行 = 未改过设置，读取时用默认值，不预建行。

##### （2）商品与目录

**`categories`** — 商品分类

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `parent_id` | BIGINT | NOT NULL / `0` | 父分类 ID，`0` 表示顶层 |
| `name` | VARCHAR(32) | NOT NULL / — | 分类名称 |
| `sort` | INT | NOT NULL / `0` | 排序值，越小越靠前 |
| `status` | TINYINT | NOT NULL / `1` | `1` 启用 / `0` 停用 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`KEY idx_parent_id (parent_id)`。分类树整体缓存在 Redis（§3.6.2）。

**`products`** — 商品

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `merchant_id` | BIGINT | NOT NULL / `1` | 所属商户；存量默认商户 `1`（平台自营） |
| `category_id` | BIGINT | NOT NULL / — | 所属分类 |
| `name` | VARCHAR(128) | NOT NULL / — | 商品名称 |
| `brand` | VARCHAR(64) | NOT NULL / `''` | 品牌；空串表示未归类 |
| `subtitle` | VARCHAR(255) | NOT NULL / `''` | 副标题 |
| `main_image` | VARCHAR(512) | NOT NULL / `''` | 主图 URL |
| `thumb_image` | VARCHAR(512) | NOT NULL / `''` | 400×400 列表缩略图；空串回落到 `main_image` |
| `price` | DECIMAL(10,2) | NOT NULL / — | 汇总值：在售 SKU 最低价；真相在 `product_skus.price` |
| `stock` | INT | NOT NULL / `0` | 汇总值：在售 SKU 库存之和；**库存真相在 `product_skus.stock`** |
| `sales` | INT | NOT NULL / `0` | 汇总值：各 SKU 销量之和 |
| `has_specs` | TINYINT | NOT NULL / `0` | `1` 多规格 / `0` 单规格；列表页据此显示「¥x 起」 |
| `detail` | TEXT | NULL / NULL | 商品详情（HTML / Markdown 正文） |
| `status` | TINYINT | NOT NULL / `0` | `1` 上架 / `0` 下架 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |
| `archived_at` | DATETIME | NULL / NULL | 自动归档时间（长期下架）；归档商品对顾客不可见，可恢复 |

索引：`PRIMARY KEY (id)`、`KEY idx_category_id (category_id)`、`KEY idx_status (status)`、`KEY idx_merchant_status (merchant_id, status, id)`、`KEY idx_products_brand_status (brand, status)`、`KEY idx_products_archive (status, archived_at, updated_at)`。`price / stock / sales` 是 SKU 的冗余汇总，只为列表分页与「¥x 起」展示，避免 join SKU 聚合（D9 / D27）。

**`product_specs`** — 规格定义

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `product_id` | BIGINT | NOT NULL / — | 所属商品 |
| `name` | VARCHAR(32) | NOT NULL / — | 规格名，如「款式」 |
| `sort` | INT | NOT NULL / `0` | 排序，小的在前 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`KEY idx_product_id (product_id)`。

**`product_spec_values`** — 规格候选值

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `spec_id` | BIGINT | NOT NULL / — | 所属规格 |
| `value` | VARCHAR(64) | NOT NULL / — | 规格值，如「云宝」 |
| `sort` | INT | NOT NULL / `0` | 排序，小的在前 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`KEY idx_spec_id (spec_id)`。规格值可改名 / 删除，所以订单侧必须快照 `spec_text`。

**`product_skus`** — 商品 SKU（价格与库存真相）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `product_id` | BIGINT | NOT NULL / — | 所属商品 |
| `spec_value_ids` | VARCHAR(255) | NOT NULL / `''` | 升序、逗号分隔的规格值 ID，如 `'11,12'`；空串 = 无规格商品的默认 SKU；写入前按数值排序去重 |
| `spec_text` | VARCHAR(255) | NOT NULL / `''` | 规格展示文本，如「款式:云宝;颜色:白」；下单时快照 |
| `price` | DECIMAL(10,2) | NOT NULL / — | 售价 |
| `stock` | INT | NOT NULL / `0` | **库存真相**；Redis 预扣失败时以此为准 |
| `sales` | INT | NOT NULL / `0` | 销量 |
| `image` | VARCHAR(512) | NOT NULL / `''` | 规格图；空则回落商品主图 |
| `thumb_image` | VARCHAR(512) | NOT NULL / `''` | 规格图缩略图；空串回落到 `image` |
| `status` | TINYINT | NOT NULL / `1` | `1` 在售 / `0` 停用 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_product_specs (product_id, spec_value_ids)`、`KEY idx_product_id (product_id)`、`KEY idx_skus_status_stock (status, stock)`。唯一键顺带保证每个商品只有一条默认 SKU（`spec_value_ids = ''`）。

**`product_price_history`** — 商品价格历史（智能推广降价信号）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `product_id` | BIGINT | NOT NULL / — | 商品 ID |
| `sku_id` | BIGINT | NULL / NULL | SKU ID；商品级记录为 `NULL`，规格级带上 |
| `price` | DECIMAL(10,2) | NOT NULL / — | 当时价格 |
| `reason` | VARCHAR(32) | NOT NULL / — | `baseline`（存量基线）/ `update`（真实改价） |
| `changed_at` | DATETIME | NOT NULL / — | 改价时间 |

索引：`PRIMARY KEY (id)`、`KEY idx_product_time (product_id, changed_at)`。无 `created_at` / `updated_at`，只追加。

**`product_questions`** — 商品提问

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `product_id` | BIGINT | NOT NULL / — | 商品 ID |
| `user_id` | BIGINT | NOT NULL / — | 提问用户 |
| `content` | VARCHAR(500) | NOT NULL / — | 提问内容 |
| `answer_count` | INT | NOT NULL / `0` | 可见回答数（冗余，回答时递增） |
| `status` | TINYINT | NOT NULL / `1` | `1` 展示 / `0` 管理端隐藏 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`KEY idx_product_status (product_id, status, id)`、`KEY idx_user (user_id)`。

**`product_answers`** — 商品回答

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `question_id` | BIGINT | NOT NULL / — | 提问 ID |
| `user_id` | BIGINT | NOT NULL / — | 回答用户（必须买过该商品） |
| `content` | VARCHAR(500) | NOT NULL / — | 回答内容 |
| `status` | TINYINT | NOT NULL / `1` | `1` 展示 / `0` 管理端隐藏 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`KEY idx_question_status (question_id, status, id)`、`KEY idx_user (user_id)`。

**`reviews`** — 商品评价

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `user_id` | BIGINT | NOT NULL / — | 评价人 |
| `order_id` | BIGINT | NOT NULL / — | 订单 ID（校验用） |
| `order_item_id` | BIGINT | NOT NULL / — | UK `uk_order_item`；订单项 ID，一个订单项只能评一次 |
| `product_id` | BIGINT | NOT NULL / — | 商品 ID |
| `merchant_id` | BIGINT | NOT NULL / `1` | 所属商户（下单时快照） |
| `sku_id` | BIGINT | NOT NULL / — | SKU ID（仅供追溯） |
| `rating` | TINYINT | NOT NULL / — | 评分 `1–5` 星 |
| `content` | VARCHAR(500) | NOT NULL / `''` | 评价内容 |
| `status` | TINYINT | NOT NULL / `1` | `1` 展示 / `0` 管理端隐藏 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_order_item (order_item_id)`、`KEY idx_product_status (product_id, status, created_at)`、`KEY idx_user (user_id)`、`KEY idx_merchant_status (merchant_id, status, created_at)`。

**`user_favorites`** — 用户收藏

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `user_id` | BIGINT | NOT NULL / — | 用户 ID |
| `product_id` | BIGINT | NOT NULL / — | 商品 ID |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 收藏时间（无 `updated_at`） |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_user_product (user_id, product_id)`、`KEY idx_user_created (user_id, created_at)`。重复收藏靠唯一键幂等。

**`user_footprints`** — 用户浏览足迹

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `user_id` | BIGINT | NOT NULL / — | 用户 ID |
| `product_id` | BIGINT | NOT NULL / — | 商品 ID（按商品去重，不区分 SKU） |
| `viewed_at` | DATETIME(3) | NOT NULL / `CURRENT_TIMESTAMP(3)` | 最近一次浏览时间（毫秒精度） |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间（无 `updated_at`） |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_user_product (user_id, product_id)`、`KEY idx_user_viewed (user_id, viewed_at, id)`。每个用户只保留最近 100 条。

##### （3）购物车、订单、支付与物流

**`cart_items`** — 购物车行

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `user_id` | BIGINT | NOT NULL / — | 所属用户 |
| `product_id` | BIGINT | NOT NULL / — | 商品 ID |
| `sku_id` | BIGINT | NOT NULL / `0` | SKU ID；同一商品不同规格各占一行 |
| `quantity` | INT | NOT NULL / — | 数量 |
| `selected` | TINYINT | NOT NULL / `1` | `1` 勾选 / `0` 未勾选 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_user_sku (user_id, sku_id)`（V10 已删除旧的 `uk_user_product`）。重复加购走数量累加，不插新行。

**`orders`** — 订单（核心聚合根）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增；订单 ID |
| `order_no` | VARCHAR(32) | NOT NULL / — | UK `uk_order_no`；对外展示的订单号（雪花 ID，19 位数字字符串） |
| `user_id` | BIGINT | NOT NULL / — | 下单用户 |
| `merchant_id` | BIGINT | NOT NULL / `1` | 所属商户（按店拆单后一单一商户） |
| `total_amount` | DECIMAL(10,2) | NOT NULL / — | 订单总额（**实付**） |
| `original_amount` | DECIMAL(10,2) | NOT NULL / `0` | 优惠前商品总额 |
| `discount_amount` | DECIMAL(10,2) | NOT NULL / `0` | 优惠金额 |
| `refunded_amount` | DECIMAL(10,2) | NOT NULL / `0` | 累计已退金额；等于 `total_amount` 表示整单退完（D17） |
| `user_coupon_id` | BIGINT | NULL / NULL | 使用的用户券 ID |
| `coupon_name` | VARCHAR(64) | NOT NULL / `''` | 券名称快照（券退回后可能复用，历史订单不 join 用户券表） |
| `status` | VARCHAR(16) | NOT NULL / — | 状态机见 `OrderStatus`：`CREATING` / `CREATE_FAILED` / `PENDING_PAYMENT` / `PAID` / `SHIPPED` / `COMPLETED` / `CANCELLED` / `REFUNDING` / `REFUNDED` / `AFTER_SALE` |
| `status_before_refund` | VARCHAR(16) | NULL / NULL | 申请退款前的状态，仅 `REFUNDING` 期间有值，供驳回时恢复 |
| `refund_reason` | VARCHAR(255) | NOT NULL / `''` | 旧整单退款原因 |
| `refund_applied_at` | DATETIME | NULL / NULL | 退款申请时间 |
| `refund_handled_at` | DATETIME | NULL / NULL | 退款处理时间（同意 / 驳回） |
| `create_error` | VARCHAR(200) | NOT NULL / `''` | 异步补账失败原因（`CREATE_FAILED` 时非空） |
| `create_attempts` | INT | NOT NULL / `0` | 扫描重投次数 |
| `tracking_no` | VARCHAR(64) | NOT NULL / `''` | 物流单号 |
| `receiver` | VARCHAR(32) | NOT NULL / — | 收货人（下单快照） |
| `phone` | VARCHAR(20) | NOT NULL / — | 联系电话（下单快照） |
| `address` | VARCHAR(255) | NOT NULL / — | 完整收货地址（下单快照，D8） |
| `paid_at` | DATETIME | NULL / NULL | 支付时间 |
| `shipped_at` | DATETIME | NULL / NULL | 发货时间 |
| `completed_at` | DATETIME | NULL / NULL | 完成时间 |
| `cancelled_at` | DATETIME | NULL / NULL | 取消时间 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_order_no (order_no)`、`KEY idx_user_id (user_id)`、`KEY idx_status (status)`、`KEY idx_merchant_status (merchant_id, status, id)`、`KEY idx_orders_merchant_paid (merchant_id, paid_at)`、`KEY idx_orders_merchant_created (merchant_id, created_at)`、`KEY idx_orders_status_created (status, created_at)`、`KEY idx_orders_paid_at (paid_at)`、`KEY idx_orders_created_at (created_at)`。所有索引都跟真实查询走（商家统计、超时 / 补账扫描、报表聚合）。

**`order_items`** — 订单项（下单快照）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `order_id` | BIGINT | NOT NULL / — | 所属订单 |
| `product_id` | BIGINT | NOT NULL / — | 商品 ID（仅供追溯，展示不 join 当前商品） |
| `sku_id` | BIGINT | NOT NULL / `0` | SKU ID（仅供追溯） |
| `product_name` | VARCHAR(128) | NOT NULL / — | 商品名快照 |
| `product_image` | VARCHAR(512) | NOT NULL / `''` | 主图快照 |
| `spec_text` | VARCHAR(255) | NOT NULL / `''` | 规格快照，如「颜色:黑色」 |
| `unit_price` | DECIMAL(10,2) | NOT NULL / — | 单价快照 |
| `quantity` | INT | NOT NULL / — | 数量 |
| `subtotal` | DECIMAL(10,2) | NOT NULL / — | 小计 = `unit_price × quantity` |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间（无 `updated_at`） |

索引：`PRIMARY KEY (id)`、`KEY idx_order_id (order_id)`。

**`payments`** — 支付流水

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `payment_no` | VARCHAR(32) | NOT NULL / — | UK `uk_payment_no`；对外展示的支付流水号（`PAY` + 雪花 ID，22 位） |
| `order_id` | BIGINT | NOT NULL / — | UK `uk_order_id`；对应订单，一单最多一条成功支付流水 |
| `order_no` | VARCHAR(32) | NOT NULL / — | 订单号冗余，排查时不用 join |
| `user_id` | BIGINT | NOT NULL / — | 付款用户 |
| `amount` | DECIMAL(10,2) | NOT NULL / — | 支付金额 |
| `method` | VARCHAR(16) | NOT NULL / — | `MOCK` / `ALIPAY` / `WECHAT` |
| `status` | VARCHAR(16) | NOT NULL / — | `SUCCESS` / `REFUNDED` |
| `paid_at` | DATETIME | NOT NULL / — | 支付时间 |
| `refunded_at` | DATETIME | NULL / NULL | 退款时间 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_payment_no (payment_no)`、`UNIQUE KEY uk_order_id (order_id)`、`KEY idx_user_id (user_id)`。`uk_order_id` 是并发重复支付的最后一道闸，业务状态机在前、唯一键兜底。

**`shipments`** — 虚拟物流运单（一单一运单）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `order_id` | BIGINT | NOT NULL / — | UK `uk_order_id`；订单 ID |
| `tracking_no` | VARCHAR(64) | NOT NULL / `''` | 快递单号 |
| `carrier` | VARCHAR(32) | NOT NULL / `''` | 虚拟快递公司 |
| `courier_name` | VARCHAR(32) | NOT NULL / `''` | 虚拟快递员 |
| `courier_phone` | VARCHAR(20) | NOT NULL / `''` | 虚拟快递员电话 |
| `origin_name` | VARCHAR(64) | NOT NULL / `''` | 虚拟发货仓 |
| `origin_lng` | DECIMAL(10,6) | NOT NULL / `0` | 发货仓经度 |
| `origin_lat` | DECIMAL(10,6) | NOT NULL / `0` | 发货仓纬度 |
| `status` | VARCHAR(32) | NOT NULL / — | `PICKED_UP` / `IN_TRANSIT` / `OUT_FOR_DELIVERY` / `DELIVERED` / `CANCELLED` |
| `shipped_at` | DATETIME | NOT NULL / — | 发货时间 |
| `eta` | DATETIME | NOT NULL / — | 预计送达 = 模拟实际送达时间 |
| `delivered_at` | DATETIME | NULL / NULL | 实际送达时间（到点写 `eta`） |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_order_id (order_id)`、`KEY idx_status_eta (status, eta)`。演示用确定性模拟，不接真实快递（D19）。

##### （4）售后

**`after_sales`** — 售后单

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `after_sale_no` | VARCHAR(32) | NOT NULL / — | UK `uk_after_sale_no`；售后单号 |
| `order_id` | BIGINT | NOT NULL / — | 订单 ID；一个订单可有多条售后（D16） |
| `order_no` | VARCHAR(32) | NOT NULL / `''` | 订单号快照 |
| `user_id` | BIGINT | NOT NULL / — | 申请顾客 |
| `merchant_id` | BIGINT | NOT NULL / — | 所属商户（审核方） |
| `type` | VARCHAR(20) | NOT NULL / — | `REFUND_ONLY` 仅退款 / `RETURN_REFUND` 退货退款 |
| `status` | VARCHAR(24) | NOT NULL / — | `PENDING_REVIEW` / `WAITING_RETURN` / `RETURN_SHIPPED` / `REFUNDED` / `REJECTED` / `CANCELLED` |
| `reason_code` | VARCHAR(32) | NOT NULL / `''` | 原因字典 code |
| `reason_text` | VARCHAR(200) | NOT NULL / `''` | 补充说明 |
| `evidence_images` | VARCHAR(1000) | NOT NULL / `''` | 凭证图片 URL 的 JSON 数组文本 |
| `apply_amount` | DECIMAL(10,2) | NOT NULL / `0` | 申请时估算退款额（优惠等比分摊） |
| `refund_amount` | DECIMAL(10,2) | NOT NULL / `0` | 实际退款额（执行时定稿，含尾差） |
| `reject_reason` | VARCHAR(255) | NOT NULL / `''` | 驳回理由 |
| `return_tracking_no` | VARCHAR(64) | NOT NULL / `''` | 买家退货单号 |
| `return_carrier` | VARCHAR(32) | NOT NULL / `''` | 买家退货快递公司 |
| `review_deadline` | DATETIME | NULL / NULL | 商家审核截止时间（超时自动同意） |
| `reviewed_at` | DATETIME | NULL / NULL | 审核时间（同意 / 驳回） |
| `shipped_back_at` | DATETIME | NULL / NULL | 买家寄回时间 |
| `received_at` | DATETIME | NULL / NULL | 商家确认收货时间 |
| `refunded_at` | DATETIME | NULL / NULL | 退款完成时间 |
| `cancelled_at` | DATETIME | NULL / NULL | 买家撤销时间 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_after_sale_no (after_sale_no)`、`KEY idx_after_sale_user (user_id, created_at)`、`KEY idx_after_sale_merchant (merchant_id, status, created_at)`、`KEY idx_after_sale_status (status, review_deadline)`、`KEY idx_after_sale_return (status, shipped_back_at)`、`KEY idx_after_sale_order (order_id)`、`KEY idx_after_sale_refunded (refunded_at)`、`KEY idx_after_sale_created (created_at)`。状态机：`PENDING_REVIEW` 同意（仅退款）→ `REFUNDED`；同意（退货退款）→ `WAITING_RETURN` → 买家填单号 → `RETURN_SHIPPED` → 商家确认收货 → `REFUNDED`；驳回 → `REJECTED`（可再次申请）；买家撤销 → `CANCELLED`。

**`after_sale_items`** — 售后单明细（支持按项 / 按数量部分退款）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `after_sale_id` | BIGINT | NOT NULL / — | 售后单 ID |
| `order_item_id` | BIGINT | NOT NULL / — | 订单项 ID |
| `product_id` | BIGINT | NOT NULL / — | 商品 ID（快照） |
| `sku_id` | BIGINT | NOT NULL / — | SKU ID |
| `product_name` | VARCHAR(128) | NOT NULL / `''` | 商品名快照 |
| `product_image` | VARCHAR(512) | NOT NULL / `''` | 图片快照 |
| `spec_text` | VARCHAR(255) | NOT NULL / `''` | 规格快照 |
| `unit_price` | DECIMAL(10,2) | NOT NULL / `0` | 单价快照 |
| `quantity` | INT | NOT NULL / — | 退款数量 |
| `refund_amount` | DECIMAL(10,2) | NOT NULL / `0` | 该项实际退款额（含分摊与尾差） |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间（无 `updated_at`） |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_after_sale_item (after_sale_id, order_item_id)`、`KEY idx_after_sale_item_order_item (order_item_id)`。唯一键防止同一订单项在同一售后单里重复计入。

**`after_sale_reasons`** — 售后原因字典（平台维护）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `code` | VARCHAR(32) | NOT NULL / — | UK `uk_after_sale_reason_code`；稳定编码 |
| `label` | VARCHAR(64) | NOT NULL / — | 展示名称 |
| `sort` | INT | NOT NULL / `0` | 排序（小的在前） |
| `status` | TINYINT | NOT NULL / `1` | `1` 启用 / `0` 停用 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_after_sale_reason_code (code)`。预置 `QUALITY` / `NOT_AS_DESCRIBED` / `DAMAGED` / `WRONG_ITEM` / `NO_LONGER_NEEDED` / `OTHER`。

##### （5）优惠券

**`coupons`** — 优惠券模板

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `merchant_id` | BIGINT | NULL / NULL | 所属商户；`NULL` = 平台券 |
| `name` | VARCHAR(64) | NOT NULL / — | 券名称 |
| `discount_type` | VARCHAR(16) | NOT NULL / `'AMOUNT'` | `AMOUNT` 满减 / `RATE` 折扣 |
| `threshold_amount` | DECIMAL(10,2) | NOT NULL / `0` | 满多少可用 |
| `discount_amount` | DECIMAL(10,2) | NOT NULL / — | 满减金额（`AMOUNT` 时生效） |
| `discount_rate` | DECIMAL(4,2) | NULL / NULL | 折扣率，如 `0.70` 表示 7 折；仅 `RATE` 有效 |
| `total_count` | INT | NOT NULL / — | 发放总量 |
| `claimed_count` | INT | NOT NULL / `0` | 已领取数 |
| `valid_from` | DATETIME | NOT NULL / — | 可领取 / 可使用开始时间 |
| `valid_to` | DATETIME | NOT NULL / — | 可领取 / 可使用结束时间 |
| `status` | TINYINT | NOT NULL / `1` | `1` 可领 / `0` 停用 |
| `visible` | TINYINT | NOT NULL / `1` | `1` 领券中心展示 / `0` 内部券（签到宝箱专用，D51） |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`KEY idx_status_valid (status, valid_to)`、`KEY idx_merchant_status (merchant_id, status)`。

**`user_coupons`** — 用户优惠券（领取时快照）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `user_id` | BIGINT | NOT NULL / — | 用户 ID |
| `coupon_id` | BIGINT | NOT NULL / — | 券模板 ID |
| `merchant_id` | BIGINT | NULL / NULL | 领取时的商户快照；`NULL` = 平台券 |
| `source` | VARCHAR(16) | NOT NULL / `'CLAIM'` | `CLAIM` 领券中心 / `LOTTERY` 抽奖 |
| `source_id` | BIGINT | NOT NULL / `0` | 来源业务 ID；抽奖为抽奖记录 ID |
| `coupon_name` | VARCHAR(64) | NOT NULL / — | 领取时的券名称快照 |
| `discount_type` | VARCHAR(16) | NOT NULL / `'AMOUNT'` | 领取时的类型快照 |
| `threshold_amount` | DECIMAL(10,2) | NOT NULL / — | 领取时的门槛快照 |
| `discount_amount` | DECIMAL(10,2) | NOT NULL / — | 领取时的减免快照 |
| `discount_rate` | DECIMAL(4,2) | NULL / NULL | 领取时的折扣率快照 |
| `valid_from` | DATETIME | NOT NULL / — | 领取时的有效期开始快照 |
| `valid_to` | DATETIME | NOT NULL / — | 领取时的有效期结束快照 |
| `status` | VARCHAR(16) | NOT NULL / `'UNUSED'` | `UNUSED` / `USED` / `EXPIRED` |
| `used_order_id` | BIGINT | NULL / NULL | 使用它的订单 ID |
| `used_at` | DATETIME | NULL / NULL | 使用时间 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_user_coupon_source (user_id, coupon_id, source, source_id)`、`UNIQUE KEY uk_used_order (used_order_id)`、`KEY idx_user_status (user_id, status, valid_to)`、`KEY idx_user_merchant (user_id, merchant_id, status)`。`uk_user_coupon_source` 允许领券中心与抽奖各持一张（D45）；`uk_used_order` 保证一张订单最多用一张券（MySQL 唯一索引允许多个 `NULL`）。

##### （6）客服、智能体动作与通知

**`conversations`** — 顾客与商家会话（一店一客一会话）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `customer_user_id` | BIGINT | NOT NULL / — | 顾客用户 ID |
| `merchant_id` | BIGINT | NOT NULL / — | 店铺 ID |
| `last_message_id` | BIGINT | NULL / NULL | 最后一条消息 ID；空会话为 `NULL` |
| `last_message_preview` | VARCHAR(200) | NOT NULL / `''` | 会话列表预览 |
| `last_message_at` | DATETIME | NULL / NULL | 最后消息时间，列表排序用 |
| `customer_unread` | INT | NOT NULL / `0` | 顾客未读数 |
| `merchant_unread` | INT | NOT NULL / `0` | 商家未读数 |
| `customer_last_read_message_id` | BIGINT | NOT NULL / `0` | 顾客已读指针，只前进 |
| `merchant_last_read_message_id` | BIGINT | NOT NULL / `0` | 商家已读指针，只前进 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_customer_merchant (customer_user_id, merchant_id)`、`KEY idx_customer_activity (customer_user_id, last_message_at)`、`KEY idx_merchant_activity (merchant_id, last_message_at)`。未读与已读指针避免每次 count 消息表。

**`messages`** — 聊天消息（只追加）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `conversation_id` | BIGINT | NOT NULL / — | 会话 ID |
| `sender_user_id` | BIGINT | NOT NULL / — | 发送者用户 ID；`AGENT` / `SYSTEM` 消息记发起顾客 |
| `sender_type` | VARCHAR(16) | NOT NULL / — | `CUSTOMER` / `MERCHANT` / `AGENT` / `SYSTEM` |
| `content_type` | VARCHAR(16) | NOT NULL / — | `TEXT` / `IMAGE` / `PRODUCT` / `ORDER` / `ORDER_CONFIRM` |
| `content` | VARCHAR(2000) | NOT NULL / `''` | 文本、图片 URL 或卡片标题快照 |
| `card_data` | TEXT | NULL / NULL | 商品 / 订单卡片 JSON 快照；非卡片为 `NULL` |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间（无 `updated_at`） |

索引：`PRIMARY KEY (id)`、`KEY idx_conversation (conversation_id, id)`。卡片内容冻结快照，不回查商品 / 订单当前值。

**`agent_sessions`** — 买小购会话归属

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `user_id` | BIGINT | NOT NULL / — | 平台用户 ID |
| `session_id` | VARCHAR(64) | NOT NULL / — | UK `uk_session_id`；买小购会话 ID（UUID） |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `last_active_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 最近活跃时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_session_id (session_id)`、`KEY idx_user (user_id)`。删除会话时一并清理（D54）；agent 侧消息存 Mongo，不在本库。

**`agent_actions`** — 客服智能体动作 / 待确认快照

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `action_no` | VARCHAR(32) | NOT NULL / — | UK `uk_action_no`；对外动作号 |
| `user_id` | BIGINT | NOT NULL / — | 发起用户 |
| `session_id` | VARCHAR(64) | NOT NULL / `''` | 客服会话 ID |
| `target_id` | BIGINT | NULL / NULL | 关联业务对象（如订单 ID） |
| `type` | VARCHAR(32) | NOT NULL / — | `CREATE_ORDER` / `APPLY_REFUND` / `URGE_SHIPMENT` / `URGE_REFUND` / `ORDER_WATCH` |
| `status` | VARCHAR(32) | NOT NULL / — | 动作状态机：`PENDING_CONFIRM` / `EXECUTING` / `SUCCEEDED` / `FAILED` / `CANCELLED` / `EXPIRED`；`ORDER_WATCH` 另有 `PENDING`（等待订单事件） |
| `payload_json` | TEXT | NOT NULL / — | 服务端执行快照（浏览器与模型均不可改） |
| `summary_json` | TEXT | NOT NULL / — | 确认卡片展示快照 |
| `result_json` | TEXT | NULL / NULL | 执行结果 JSON |
| `error_message` | VARCHAR(255) | NOT NULL / `''` | 失败原因 |
| `expires_at` | DATETIME | NOT NULL / — | 确认截止时间 |
| `confirmed_at` | DATETIME | NULL / NULL | 用户确认时间 |
| `executed_at` | DATETIME | NULL / NULL | 执行完成时间 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_action_no (action_no)`、`KEY idx_user_status (user_id, status)`、`KEY idx_target (user_id, type, target_id, status)`、`KEY idx_session (session_id, id)`。确认接口只收 `action_no`，只按 `payload_json` 执行（D57）；`URGE_SHIPMENT` / `URGE_REFUND` 已改为免确认直接通知商家，旧待确认草稿由 V49 作废。

**`notifications`** — 站内通知

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `user_id` | BIGINT | NOT NULL / — | 接收人 `users.id` |
| `type` | VARCHAR(40) | NOT NULL / — | `ORDER_PAID` / `AFTER_SALE_APPLIED` / `AFTER_SALE_RESULT` / `MERCHANT_APPLY` / `AGENT_EVAL_DONE` 等 |
| `title` | VARCHAR(120) | NOT NULL / — | 标题 |
| `content` | VARCHAR(500) | NOT NULL / `''` | 正文 |
| `link` | VARCHAR(255) | NOT NULL / `''` | 点击跳转的前端路由 |
| `biz_key` | VARCHAR(120) | NULL / NULL | 业务幂等键（同一接收人 + 键只插一次） |
| `read_at` | DATETIME | NULL / NULL | 已读时间 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间（无 `updated_at`） |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_notification_user_biz (user_id, biz_key)`、`KEY idx_notification_user_read (user_id, read_at, created_at)`。

##### （7）活动、抽奖与签到

**`activities`** — 平台活动主表（V40 建为 `lottery_activities`，V42 改名）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `type` | VARCHAR(32) | NOT NULL / `'LOTTERY'` | 活动类型；抽奖是第一种类型 |
| `name` | VARCHAR(100) | NOT NULL / — | 活动名称 |
| `description` | VARCHAR(255) | NOT NULL / `''` | 活动卡片副标题 |
| `primary_color` | VARCHAR(16) | NOT NULL / `'#e8638f'` | 活动主色调 |
| `cover_image` | VARCHAR(255) | NOT NULL / `''` | 活动封面图 URL |
| `status` | TINYINT | NOT NULL / `1` | `1` 进行中 / `2` 已结束 |
| `start_at` | DATETIME | NOT NULL / — | 开始时间 |
| `end_at` | DATETIME | NULL / NULL | 结束时间；`NULL` 表示无限期（D47） |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`KEY idx_status_end (status, end_at)`、`KEY idx_type_start (type, start_at)`。

**`lottery_prizes`** — 抽奖奖项

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `activity_id` | BIGINT | NOT NULL / — | 所属活动 |
| `name` | VARCHAR(100) | NOT NULL / — | 奖项名称 |
| `image` | VARCHAR(255) | NOT NULL / `''` | 奖品实物图 URL；空串用优惠券图标兜底 |
| `level` | INT | NOT NULL / `1` | 奖项等级（仅展示） |
| `weight` | INT | NOT NULL / `1` | 中奖权重，越大越容易中（D40） |
| `prize_type` | VARCHAR(16) | NOT NULL / `'PHYSICAL'` | `COUPON` 优惠券 / `PHYSICAL` 实物 |
| `coupon_id` | BIGINT | NULL / NULL | 券类奖品关联的券模板 ID |
| `stock` | INT | NOT NULL / — | **初始**库存；实时剩余以 Redis 奖池 `SCARD` 为准（D38） |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`KEY idx_activity (activity_id)`。

**`lottery_draw_records`** — 抽奖记录（每次一条，含谢谢参与）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `activity_id` | BIGINT | NOT NULL / — | 活动 ID |
| `user_id` | BIGINT | NOT NULL / — | 用户 ID |
| `draw_date` | DATE | NOT NULL / — | 抽奖日期（每人每天一次） |
| `draw_no` | INT | NOT NULL / `1` | 当天第几次抽奖，`1` 为基础机会（V46） |
| `prize_id` | BIGINT | NULL / NULL | 奖项 ID；`NULL` 表示谢谢参与 |
| `prize_code` | VARCHAR(64) | NULL / NULL | UK `uk_prize_code`；奖券码 `LOT-{prizeId}-{seq}`；谢谢参与为 `NULL` |
| `result` | VARCHAR(16) | NOT NULL / — | `WIN` / `THANKS` |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间（无 `updated_at`） |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_activity_user_day_no (activity_id, user_id, draw_date, draw_no)`、`UNIQUE KEY uk_prize_code (prize_code)`、`KEY idx_activity_prize (activity_id, prize_id)`。资格唯一键是并发资格判断的最终兜底（D42 / D50）；`uk_prize_code` 防重复发奖。

**`lottery_prize_claims`** — 实物奖品领取单

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `draw_record_id` | BIGINT | NOT NULL / — | UK `uk_draw_record`；中奖记录 ID |
| `activity_id` | BIGINT | NOT NULL / — | 活动 ID |
| `prize_id` | BIGINT | NOT NULL / — | 奖项 ID |
| `user_id` | BIGINT | NOT NULL / — | 中奖用户 |
| `status` | VARCHAR(24) | NOT NULL / `'PENDING_ADDRESS'` | `PENDING_ADDRESS` 待填地址 / `PENDING_SHIPMENT` 待发货 / `SHIPPED` 已发货 |
| `receiver_name` | VARCHAR(32) | NOT NULL / `''` | 收货人快照 |
| `receiver_phone` | VARCHAR(20) | NOT NULL / `''` | 收货电话快照 |
| `receiver_address` | VARCHAR(255) | NOT NULL / `''` | 完整收货地址快照 |
| `tracking_no` | VARCHAR(64) | NOT NULL / `''` | 快递单号 |
| `shipped_at` | DATETIME | NULL / NULL | 发货时间 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_draw_record (draw_record_id)`、`KEY idx_activity_status (activity_id, status)`、`KEY idx_user (user_id)`。实物奖品独立领取单，不塞进 `orders`（D44）。

**`user_lottery_chances`** — 用户额外抽奖次数余额

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `user_id` | BIGINT | NOT NULL / — | PK；用户 ID |
| `balance` | INT | NOT NULL / `0` | 剩余额外抽奖次数 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间（无 `created_at`） |

索引：`PRIMARY KEY (user_id)`。扣减用条件更新 `balance >= 1` 防超发（D50）。

**`checkin_records`** — 签到记录（签到事实源）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `user_id` | BIGINT | NOT NULL / — | 用户 ID |
| `sign_date` | DATE | NOT NULL / — | 签到日期 |
| `energy` | INT | NOT NULL / — | 当次签到获得的能量（工作日 10 / 周末 20） |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间（无 `updated_at`） |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_user_date (user_id, sign_date)`。Redis 签到 Bitmap 丢失时从这里重建（D48）。

**`checkin_chests`** — 签到宝箱配置

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `level` | INT | NOT NULL / — | UK `uk_level`；宝箱档位 `1–5` |
| `energy_threshold` | INT | NOT NULL / — | 解锁所需本月能量 |
| `enabled` | TINYINT | NOT NULL / `1` | `1` 启用 / `0` 停用 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_level (level)`。默认 5 档门槛：50 / 100 / 150 / 200 / 300。

**`checkin_chest_rewards`** — 签到宝箱奖励配置

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `chest_id` | BIGINT | NOT NULL / — | 宝箱配置 ID |
| `reward_type` | VARCHAR(32) | NOT NULL / — | `COUPON` 优惠券 / `LOTTERY_CHANCE` 抽奖机会 |
| `coupon_id` | BIGINT | NULL / NULL | `reward_type = COUPON` 时的券模板 ID |
| `amount` | INT | NOT NULL / `1` | 券张数或抽奖次数 |

索引：`PRIMARY KEY (id)`、`KEY idx_chest (chest_id)`。无时间列。

**`checkin_chest_claims`** — 签到宝箱领取记录

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `user_id` | BIGINT | NOT NULL / — | 用户 ID |
| `claim_month` | CHAR(7) | NOT NULL / — | 所属月份 `yyyy-MM` |
| `chest_id` | BIGINT | NOT NULL / — | 宝箱配置 ID |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间（无 `updated_at`） |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_user_month_chest (user_id, claim_month, chest_id)`、`KEY idx_user_month (user_id, claim_month)`。唯一键防重复领取（D51）。

##### （8）商家与平台内容

**`merchants`** — 商户 / 店铺

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增；`1` = 平台自营默认商户 |
| `name` | VARCHAR(64) | NOT NULL / — | UK `uk_name`；店铺名 |
| `logo` | VARCHAR(512) | NOT NULL / `''` | 店铺 Logo URL |
| `description` | VARCHAR(500) | NOT NULL / `''` | 店铺简介 |
| `contact_name` | VARCHAR(32) | NOT NULL / — | 联系人 |
| `contact_phone` | VARCHAR(20) | NOT NULL / — | 联系电话 |
| `ship_province` | VARCHAR(32) | NOT NULL / `''` | 发货地址-省 |
| `ship_city` | VARCHAR(32) | NOT NULL / `''` | 发货地址-市 |
| `ship_district` | VARCHAR(32) | NOT NULL / `''` | 发货地址-区县 |
| `ship_address` | VARCHAR(128) | NOT NULL / `''` | 发货地址-详细 |
| `ship_lng` | DECIMAL(10,6) | NULL / NULL | 发货地经度；未设置时回退虚拟转运中心 |
| `ship_lat` | DECIMAL(10,6) | NULL / NULL | 发货地纬度 |
| `status` | VARCHAR(16) | NOT NULL / `'PENDING'` | `PENDING` / `ACTIVE` / `REJECTED` / `DISABLED` |
| `owner_user_id` | BIGINT | NULL / NULL | UK `uk_owner`；店主用户；默认商户为 `NULL` |
| `reject_reason` | VARCHAR(255) | NOT NULL / `''` | 驳回原因 |
| `created_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP` | 创建时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_name (name)`、`UNIQUE KEY uk_owner (owner_user_id)`、`KEY idx_status (status)`。默认商户 `1` 只能由平台管理员管理，不允许审核、禁用或转让。

**`platform_policy`** — 平台政策正文（MySQL 为事实源）

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `policy_key` | VARCHAR(64) | NOT NULL / — | UK `uk_platform_policy_key`；政策短标识，如 `terms` / `privacy` / `refund` / `merchant` |
| `title` | VARCHAR(255) | NOT NULL / — | 标题 |
| `category` | VARCHAR(64) | NOT NULL / — | 分类 |
| `version` | VARCHAR(32) | NOT NULL / `'1.0'` | 版本号 |
| `status` | VARCHAR(16) | NOT NULL / `'ACTIVE'` | 状态 |
| `content_md` | MEDIUMTEXT | NOT NULL / — | 完整 Markdown 原文 |
| `effective_at` | DATETIME | NULL / NULL | 生效时间 |
| `updated_at` | DATETIME | NOT NULL / `CURRENT_TIMESTAMP ON UPDATE` | 更新时间（无 `created_at`） |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_platform_policy_key (policy_key)`。字符集排序规则 `utf8mb4_0900_ai_ci`；Milvus 只做章节语义召回。

**`platform_policy_section`** — 平台政策章节

| 列 | 类型 | 可空 / 默认 | 约束与说明 |
|---|---|---|---|
| `id` | BIGINT | NOT NULL / — | PK，自增 |
| `policy_id` | BIGINT | NOT NULL / — | 所属政策 ID |
| `section_no` | INT | NOT NULL / — | 章节序号 |
| `heading` | VARCHAR(255) | NOT NULL / — | 章节标题 |
| `content` | TEXT | NOT NULL / — | 章节正文 |

索引：`PRIMARY KEY (id)`、`UNIQUE KEY uk_platform_policy_section (policy_id, section_no)`、`KEY idx_platform_policy_section_policy (policy_id)`。无时间列；字符集排序规则 `utf8mb4_0900_ai_ci`。

**跨域约束补充**：

- 关键唯一键清单：`uk_order_no`、`payments.uk_order_id`、`uk_user_coupon_source`、`uk_activity_user_day_no`、
  `uk_prize_code`、`uk_notification_user_biz`、`uk_user_sku`、`uk_after_sale_no`、`uk_after_sale_item`、
  `uk_order_item`、`uk_draw_record` —— 应用层校验负责体验，唯一键负责最终正确性。
- 商品物理清理前检查订单 / 售后 / 评价 / 问答 / 收藏 / 足迹等引用（D30）；有引用只能下架或归档。

#### 3.6.2 Redis：key 目录、值结构与失效策略

**通用约定**：

- 客户端为 `StringRedisTemplate`，所有值按 UTF-8 字符串存储；下文的 Hash 是 field / value 均为字符串的字典，
  Bitmap 是对 String 值做 `SETBIT` / `GETBIT`，Set 成员全部存字符串。
- 连接共用实例：开发环境 db0，测试环境 db1（`SPRING_DATA_REDIS_DATABASE=1`）；key 统一以 `its-my-go:` 开头，
  与同实例的其他项目隔离。**所有 key 必须带 TTL**（实例策略 `--volatile-lru`）。
- 缓存一律 Cache-Aside（app.cache 业务组件 → `common.cache.RedisCacheHelper`）：读未命中时抢 `{key}:loading` 锁（`common.lock.RedisLock`，5 秒），
  锁内双重检查后回源，写回 `SET key JSON EX ttl` 并加 **±20% TTL 抖动**；未抢到锁的线程自旋 10 次 × 50ms，
  仍等不到则本次直接回源；坏 JSON 删除后当未命中处理；更新数据库后调用 `evict` **删除缓存而不是更新缓存**。
- 分布式锁 `RedisLock` 的值结构固定：Hash，`field = "{实例UUID}:{线程ID}"`，`value = 重入次数`（整数）；
  `ACQUIRE` Lua 对不存在的 key `HSET field 1 + PEXPIRE ttlMs`，同持有者 `HINCRBY +1 + PEXPIRE`，否则失败；
  `RELEASE` Lua `HINCRBY -1`，减到 `≤ 0` 才 `DEL`。可重入、无看门狗，TTL 必须远大于一次业务耗时。
- 多步写入一律用 Lua 把「写值 + 设过期」放进一次执行（库存预扣、角标重建、限流 `INCR + EXPIRE`、
  签到 `SETBIT + EXPIRE`、奖池 / 名单 `SADD + EXPIRE`、锁的 `HSET + PEXPIRE`）。

**（1）缓存与基础数据**

| Key 模式 | 类型与值结构 | TTL | 读写、失效与降级 |
|---|---|---|---|
| `its-my-go:product:{id}` | String（JSON：`Product` 实体，含装配字段 `specs[]`、`skus[]`）。示例：`{"id":101,"merchantId":1,"categoryId":3,"name":"奔图 P2500","brand":"奔图","subtitle":"","mainImage":"/its-my-go-product-images/products/101.png","thumbImage":"...","price":999.00,"stock":28,"sales":12,"hasSpecs":1,"detail":"...","status":1,"archivedAt":null,"createdAt":"2026-12-01T10:00:00","updatedAt":"2026-12-01T10:00:00","specs":[{"id":11,"productId":101,"name":"颜色","sort":0,"values":[{"id":21,"specId":11,"value":"白","sort":0}]}],"skus":[{"id":201,"productId":101,"specValueIds":"21","specText":"颜色:白","price":999.00,"stock":28,"sales":12,"image":"","thumbImage":"","status":1}]}`。缓存中的 `stock` 会滞后，读路径用库存 key 的实时值覆盖返回副本，不回写缓存（示例只列主要字段，实际为完整 `Product` 及其 `specs[]` / `skus[]` 的 Jackson 序列化，嵌套对象同样带 `createdAt` / `updatedAt`） | 10 分钟 ±20% | 商品详情 Cache-Aside；编辑 / 上架 / 下架 / 删除后 `evict`。缓存故障直接回源，不影响正确性；未命中前会先过布隆过滤器 |
| `its-my-go:category:tree` | String（JSON：`CategoryNode[]` 数组，节点含 `children` 递归）。示例：`[{"id":1,"parentId":0,"name":"办公设备","sort":10,"status":1,"children":[{"id":3,"parentId":1,"name":"打印机","sort":1,"status":1,"children":[]}]}]` | 30 分钟 ±20% | 启用分类的整棵树；增删改分类后 `evict`，TTL 兜底 |
| `its-my-go:bloom:product` | Bitmap：`2^20` 位（128 KiB），对商品 ID 做 6 个 MurmurHash3 哈希定位；值为位图本身，非 JSON。`mayContain(id)` 读 6 个 `GETBIT`，全为 1 才「可能存在」 | 7 天，每次 `add` 通过 Lua 同时 `SETBIT` 并 `EXPIRE` 续期 | 商品 ID 布隆过滤器，防缓存穿透；启动时从 MySQL 预热；每天 04:17 全量重建：先写临时 key `its-my-go:bloom:product:rebuilding`，完成后 `RENAME` 原子切换，避免重建窗口把全部商品判为不存在；新建商品立即 `add` |
| `its-my-go:auth:user:{userId}` | String（JSON：`AuthSnapshot`）。示例：`{"userId":1001,"username":"alice","status":1,"role":"CUSTOMER","merchantId":null,"merchantName":"","merchantStatus":""}`。字段类型：`userId:long`、`username:string`、`status:int`（1 正常 / 0 禁用）、`role:string`（CUSTOMER / MERCHANT / ADMIN）、`merchantId:long\|null`、`merchantName:string`、`merchantStatus:string` | 60 秒 ±20% | 每请求的授权快照；用户禁用 / 角色变更 / 商户审核或禁用后主动 `evict`，60 秒是兜底（D10）。用户不存在时不写负缓存；`MERCHANT` 且店铺非 `ACTIVE` 时降级为 `CUSTOMER` |
| `its-my-go:rbac:perm:{adminUserId}` | String（CSV：权限码列表）。示例：`"admin:dashboard:view,admin:order:view"`；无权限时为 `""` | 60 秒 | 管理员权限码集合；权限变更后 `evict` |
| `its-my-go:rbac:roles:{adminUserId}` | String（CSV：角色码列表）。示例：`"SUPER_ADMIN"`；无角色时 `""` | 60 秒 | 管理员角色码；权限变更后 `evict` |
| `its-my-go:rbac:all-permissions` | String（CSV：全量权限码）。示例：`"admin:dashboard:view,admin:order:view,..."` | 5 分钟 | RBAC 关闭时管理员视为拥有全部权限码，从该 key 取；低频读 |

**（2）库存、购物车与下单**

| Key 模式 | 类型与值结构 | TTL | 读写、失效与降级 |
|---|---|---|---|
| `its-my-go:stock:sku:{skuId}` | String（十进制整数，当前可售库存）。示例：`"28"` | 30 分钟 ±5 分钟抖动 | Redis 预扣后的实时库存；未命中时经 `:loading` 锁从 `product_skus.stock` 懒加载并回写。预扣用 Lua：`GET` 判断存在且 `>= qty` 后 `DECRBY`，返回余量，键不存在或库存不足返回 `-1`；释放时先 `hasKey` 确认键存在，再 `INCRBY` 并刷新 TTL（不凭空造键）；改库存时 `reload` 写 DB 当前值。DB 条件更新才是最终真相，键丢失只影响预判，不产生超卖；坏值删除重建 |
| `its-my-go:stock:sku:{skuId}:loading` | Hash（锁，结构见通用约定） | 5 秒 | 库存回源互斥锁，防热点 key 过期时缓存击穿 |
| `its-my-go:cart:count:{userId}` | Hash，field / value 均为字符串：`count` = 所有行数量之和；`builtAt` = 重建毫秒时间戳；`sku:{skuId}` = 该 SKU 数量。示例：`HSET its-my-go:cart:count:1001 count 3 builtAt 1765840000000 sku:201 2 sku:202 1` | 5 分钟 ±20%（可配 `itsmygo.cart-count.ttl`） | 顶栏购物车角标，只服务高频轮询；加购 / 改数量 / 删除 / 下单补账只 `DEL` key 不更新；读命中不续期（避免活跃用户永远看到旧值）；未命中抢 `:loading` 锁（5 秒）后用一个 Lua `DEL + HSET(...) + EXPIRE` 整体重建；Redis 故障降级直查 MySQL（D37 / D53） |
| `its-my-go:cart:count:{userId}:loading` | Hash（锁） | 5 秒 | 角标重建互斥锁 |
| `its-my-go:order-token:{userId}:{token}` | String，固定写 `"1"`；`token` 为 32 位无横线 UUID（前端从结算页领取） | 10 分钟 | 下单一次性令牌；`DEL` 原子消费，两个并发请求只有一个返回 1；业务失败时 `restore` 重新 `SET "1"` + 10 分钟，让用户可修正后重试 |

**（3）身份票据、一次性凭证与用户画像**

| Key 模式 | 类型与值结构 | TTL | 读写、失效与降级 |
|---|---|---|---|
| `its-my-go:chat:ticket:{ticket}` | String（用户 ID）。示例：`"1001"` | 60 秒 | SSE 连接票据；`GETDEL` 一次性消费，避免 JWT 进 URL（D12） |
| `its-my-go:agent:tool-ticket:{ticket}` | String（`userId` 与 `sessionId` 用竖线拼接）。示例：`1001\|9f3c2a7e-...` | 10 分钟 | gRPC 工具票据；一轮内可多次回调，随轮次过期（D14）；`resolve` 按分隔符解析 |
| `its-my-go:agent:action-token:{actionNo}` | String（下单令牌，32 位无横线 UUID）。示例：`"8f14e45fceea167a5a36dedd4bea2543"` | 600 秒（`itsmygo.agent.actions.expiry-seconds` 可配） | 智能体下单动作确认时 `GETDEL` 一次性消费，取出后交给订单服务当作下单令牌；草稿过期后即使被确认也拿不到令牌 |
| `its-my-go:agent:form:{userId}:{formId}` | String，固定写 `"1"` | 660 秒 | 会话内表单一次性提交；`SETNX` 原子占位，成功才允许提交；Redis 故障降级放行（返回可提交） |
| `its-my-go:agent:profile:{userId}` | String（JSON：`UserProfileView`）。示例：`{"coldStart":false,"orderCount":3,"paidAmount":128.50,"avgOrderAmount":42.83,"lastOrderAt":"2026-12-01","topCategories":[{"categoryId":3,"name":"打印机","count":2,"amount":99.00}],"topBrands":[{"name":"奔图","count":2}],"priceBand":{"min":9.90,"avg":42.83,"max":99.00},"recentViews":[],"favoriteCategories":[],"avgRating":4.5}` | 30 分钟 | 客服导购用的规则统计用户画像（只含聚合事实，不含订单号 / 地址 / 聊天原文）；读写 Redis 异常时回退实时计算，不阻断请求；`coldStart=true` 时调用方回退通用推荐 |
| `its-my-go:auth:sms-code:{phone}` | String（6 位数字验证码）。示例：`"384920"` | 2 分钟 | 短信验证码；校验用 Lua 原子「比对 + 删除」，通过后同时删 `sms-fail`；错误时 `INCR` 失败计数并刷新 TTL，累计 5 次作废验证码（D62） |
| `its-my-go:auth:sms-cooldown:{phone}` | String，固定写 `"1"` | 60 秒 | 同号发送冷却；`SETNX` 成功才发送新码，新码发送时删除 `sms-fail` |
| `its-my-go:auth:sms-fail:{phone}` | String（十进制计数）。示例：`"2"` | 2 分钟（每次失败刷新） | 验证码错误次数；超过 5 次验证码作废 |

**（4）限流与并发锁**

| Key 模式 | 类型与值结构 | TTL | 读写、失效与降级 |
|---|---|---|---|
| `its-my-go:rate:{scene}:{identity}` | String（十进制计数，首次 `INCR` 为 `"1"`）。`scene` 为 `@RateLimit.scene()`（如 `register` / `upload` / `after-sale-apply` / `after-sale-evidence` / `agent-converse` / `agent-action`）；`identity` 为 `u{userId}` 或 `ip{ip}`。示例：`its-my-go:rate:agent-converse:u1001` 值 `"3"` | 窗口长度（由 `@RateLimit.windowSeconds` 指定，如 60 秒） | 固定窗口限流：Lua 一次执行 `INCR`、首次 `EXPIRE windowSeconds`、`count > limit` 返回拒绝；窗口边界可能放行接近 2 倍配额（D7）；Redis 异常 **fail-open**（放行）；拿不到身份时不限流 |
| `its-my-go:after-sale:scan-lock`、`its-my-go:order-timeout:scan-lock`、`its-my-go:order-create:scan-lock`、`its-my-go:product-cleanup:scan-lock` | Hash（锁）；field 为持有者、value 为 1 | 默认 240 秒（`scan-lock-ttl-seconds` 可配） | 各扫描任务互斥，保证单实例内只有一个执行者；抢不到锁直接跳过本轮 |
| `its-my-go:agent:watch-scan-lock` | Hash（锁） | 55 秒 | 订单关注扫描任务互斥（`AgentOrderWatchScanJob`） |
| `its-my-go:agent:watch:{actionNo}` | Hash（锁） | 30 秒 | 订单关注事件投递防重；关注单本身在 MySQL，锁过期后扫描会重试 |
| `its-my-go:agent:urge-prepare:{type}:{userId}:{orderId}` | Hash（锁）；`type` 为 `URGE_SHIPMENT` / `URGE_REFUND` | 30 秒 | 催办动作 prepare 防并发重复建单 |
| `its-my-go:agent:urge-send:{actionNo}`、`its-my-go:agent:urge-refund-send:{actionNo}` | Hash（锁） | 30 秒 | 催发货 / 催退款发送锁，保证一个动作只通知商家一次 |
| `its-my-go:product:{id}:loading`、`its-my-go:category:tree:loading`、`its-my-go:cart:count:{userId}:loading`、`its-my-go:stock:sku:{skuId}:loading` | Hash（锁） | 5 秒 | 各类 Cache-Aside 回源互斥锁，防缓存击穿 |

**（5）活动、抽奖与签到**

| Key 模式 | 类型与值结构 | TTL | 读写、失效与降级 |
|---|---|---|---|
| `its-my-go:lottery:participants:{activityId}:{yyyyMMdd}` | Set，成员为用户 ID 字符串。示例：`SADD its-my-go:lottery:participants:5:20261216 1001 1002` | 2 天（`PARTICIPANT_TTL_SECONDS`） | 当天已抽奖用户；按天分 key，跨天自动失效（D42）；写入用 `SADD + EXPIRE` Lua；Redis 资格集合丢失时由 MySQL `uk_activity_user_day_no` 兜底 |
| `its-my-go:lottery:prize-pool:{activityId}:{prizeId}` | Set，成员为奖券码字符串，格式 `LOT-{prizeId}-{seq}`。示例：`"LOT-12-1"`、`"LOT-12-2"` | 活动 `end_at + 1 天`（至少 60 秒）；无限期活动 365 天 | 实时奖池；抽奖用 `SPOP` 原子领奖不超发；MySQL 写入失败时 `SADD + EXPIRE` 把奖券放回（D38 / D46 / D47）；Redis 丢失后按 MySQL 已发出的 `prize_code` 排除已发码再重建 |
| `its-my-go:lottery:winners:{activityId}` | Set，成员为中奖用户 ID 字符串。示例：`SADD its-my-go:lottery:winners:5 1001` | 同活动奖池 | 中奖名单缓存，MySQL 是权威，丢了可重建 |
| `its-my-go:lottery:initialized:{activityId}:{prizeId}` | String，固定写 `"1"` | 同活动奖池 | 标记奖池已灌入；过期后按 MySQL 已发奖券排除重建 |
| `its-my-go:lottery:init-lock:{activityId}` | Hash（锁） | 10 秒 | 同一活动奖池只灌一次；抢不到锁的请求等待初始化标记出现 |
| `its-my-go:checkin:{yyyyMM}:{userId}` | Bitmap：当月第 `d` 天映射到 bit `d - 1`（bit 0 = 1 日，bit 30 = 31 日），值为位图本身；读取 Lua 从 `GETBIT 0..days-1` 拼出 `"0101..."` | 到次月 8 日 00:00（至少 60 秒） | 当月签到位图；写入统一走 `SETBIT + EXPIRE` Lua；MySQL `checkin_records` 是事实源，key 不存在或写入失败时按当月记录重建（D48） |

**Redis 降级与取舍**：

- 限流、表单消费等保护性组件在 Redis 故障时 fail-open；缓存与角标故障降级查库；
  用户画像读写失败回退实时计算；库存预扣依赖 Redis，Redis 不可用时下单失败 ——
  宁可不可用，不可超卖。
- 商品详情缓存里的库存有意不随下单失效（否则高频下单会把缓存打穿），读路径用库存 key 的实时值覆盖后再返回；
  商品 / 分类 TTL 加 ±20% 抖动，库存加 ±5 分钟抖动，避免同批 key 集体过期（D5）。

#### 3.6.3 RabbitMQ：拓扑、消息结构与可靠性

本项目自有容器 `its-my-go-rabbitmq`（端口 5672 / 15672，账号来自 `.env` 的
`RABBITMQ_USERNAME` / `RABBITMQ_PASSWORD`）；只有两条拓扑，均为 **Direct Exchange**（durable=true、
autoDelete=false）+ **durable Queue**，默认交换机不参与业务。

**拓扑**

| 用途 | Exchange | Queue | Routing key | 队列参数 / 死信 |
|---|---|---|---|---|
| 超时关单（延迟） | `its-my-go-order-timeout-exchange`（direct, durable） | `its-my-go-order-timeout-delay-queue`（durable） | `order-timeout-delay` | 队列级 `x-message-ttl = order-timeout.minutes`（默认 30 分钟，上限 3 天，单位毫秒）；`x-dead-letter-exchange` 指向同一 exchange，`x-dead-letter-routing-key = order-timeout-work` |
| 超时关单（消费） | 同上 | `its-my-go-order-timeout-work-queue`（durable） | `order-timeout-work` | 无 TTL / 无死信；消费者按 `orderId` 幂等取消（D11） |
| 下单异步补账 | `its-my-go-order-created-exchange`（direct, durable） | `its-my-go-order-created-queue`（durable） | `order-created` | 无 TTL / 无死信（D21 / D22） |

**消息结构**

超时关单消息（发送到 `order-timeout-delay`，TTL 到期后由 broker 死信转发到 `order-timeout-work`）：

| 部分 | 结构 / 示例 | 说明 |
|---|---|---|
| Body | 纯文本 UTF-8 十进制订单 ID。示例：`"847"` | 只传订单 ID；消费端反序列化为 `long`，解析失败直接忽略并 ack |
| Properties | `messageId = orderNo`。示例：`"IM20261216103000123456"` | 便于日志与排查关联订单 |
| Headers | `X-Trace-Id: traceId`（发送时有 MDC traceId 才写） | 消费端校验为空时生成 `mq-{uuid}` 放入 MDC |

订单已创建事件消息（发送到 `order-created`）：

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `orderIds` | `long[]`（JSON 数组） | 是 | 本次待补账的订单 ID 列表（一次结算按商户拆出的多张订单）；为空时消费端直接忽略 |
| `cartItemIds` | `long[]`（JSON 数组） | 否 | 需清理的购物车行 ID 列表；缺失或 `null` 按空数组处理 |

| 部分 | 结构 / 示例 | 说明 |
|---|---|---|
| Body | JSON。示例：`{"orderIds":[846,847],"cartItemIds":[12,13]}` | 由 `tools.jackson.databind.ObjectMapper` 序列化 `OrderCreatedEvent` record |
| Properties | `messageId = "order-created-" + orderIds`（如 `order-created-[846, 847]`）；Spring AMQP 默认 `content_type = application/json` | 便于排查；不保证一次幂等，幂等靠 DB |
| Headers | `X-Trace-Id: traceId`（发送时有 MDC traceId 才写） | 消费端缺失时生成 `mq-{uuid}` |

**消费语义**

| 消息 | 消费入口 | 幂等与失败处理 |
|---|---|---|
| 超时关单 | `OrderTimeoutConsumer.onMessage` | 调 `orderService.cancelIfExpired(orderId, minutes)`：按订单状态 + `NOW()` 判断是否到期望到达时间；已支付 / 已取消 / 未到期都正常 ack； DB 等临时故障抛 `AmqpRejectAndDontRequeueException`（reject 不重投），交给 `OrderTimeoutScanJob` 扫描兜底 |
| 订单创建 | `OrderCreatedConsumer.onMessage` | 调 `settlementService.settle(orderIds, cartItemIds)`：先 CAS `CREATING → PENDING_PAYMENT` 抢到订单，再扣 DB 库存 / 占券 / 清购物车行；重复消费在 CAS 处被挡掉。补账异常先调用 `failCreation` 做失败收尾（`CREATE_FAILED` + 回补 Redis / 券），再 reject 不重投，避免无限重投；收尾也失败时交扫描兜底。事件只传引用，不传需要信任的业务数值 |

**可靠性设计**

- **发送侧**：超时关单发送失败只记日志，`OrderTimeoutScanJob`（默认每 5 分钟、Redis 锁 `its-my-go:order-timeout:scan-lock`）
  兜底；下单补账消息在同步事务提交后发送（`TransactionCallbacks.afterCommit`），发送失败不阻断下单，
  `OrderCreationScanJob`（默认每 60 秒、`CREATING` 超时 120 秒、最多重投 3 次、
  Redis 锁 `its-my-go:order-create:scan-lock`）兜底。
- **消费侧**：无手动 ack 配置时 Spring AMQP 默认 AUTO ack；业务失败或临时异常均 reject 不重投，交给扫描；
  解析失败的消息直接忽略 ack。
- **不追求严格一次**：至少一次投递 + 数据库状态幂等；失败最坏延迟 = 扫描间隔。
- **队列级 TTL**：所有延迟消息超时时间一致，先进先过期，不会出现「长 TTL 消息堵住短 TTL 消息」
  的队头阻塞；代价是修改 `order-timeout.minutes` 需要重建队列（HANDOFF §5）。
- **开关**：`itsmygo.order-timeout.mq-enabled`（`ORDER_TIMEOUT_MQ_ENABLED=false` 关闭超时 MQ）、
  `itsmygo.order-create.async`（`ORDER_CREATE_ASYNC=false` 退回同步补账）；测试与无 MQ 环境两个都关，
  扫描与同步路径仍可工作。
- **进程内事件不走 MQ**：`OrderStatusChangedEvent`（订单关注）、`CartChangedEvent`（角标失效）
  是 Spring 事务事件，单实例可用；多实例要换 MQ / outbox（§7 已知限制）。

### 3.7 前端架构

**技术栈**：Vue 3 + Vite + TypeScript + Element Plus + Pinia + Vue Router（history 模式）。

| 目录 | 职责 |
|---|---|
| `api/` | 按业务域拆分的类型化请求模块；`http.ts` 统一 token、401 清登录态、错误提示与静默轮询 |
| `stores/` | `user`（登录态）、`permission`（权限码 / 菜单）、`badge`（顶栏角标）、`chat`（顾客—商家会话）、`agentChat`（AI 对话流，应用级） |
| `router/` | 顾客 / 商家 / 管理端三套布局；`requiresAuth` / `requiresMerchant` / `requiresAdmin` 守卫 |
| `views/` | 顾客页面（商品、购物车、结算、订单、售后、活动）、商家端、管理端、报表、平台规则 |
| `components/` | 通用弹窗、图片上传、通知铃铛、物流面板、售后申请、地址表单、聊天 / 抽奖 / 签到组件 |
| `directives/` | `v-permission` 按权限码显隐按钮 / 菜单（仅体验，后端仍校验） |
| `test/` | Vitest 纯逻辑测试（HTTP 拦截、状态标签、权限指令、登录与结算结果） |

**数据流**：页面 → `api/*` → `http.ts` → 同源 `/api`（开发 Vite 代理，生产 Nginx 反代）。
登录 token 存 localStorage，401 统一清登录态并回登录页；后台轮询使用 silent 请求，
失败不弹 toast，错误提示 4 秒内按文案去重。

**实时与轮询**：

| 场景 | 方式 |
|---|---|
| AI 客服对话 | `POST /api/agent/converse` 的 SSE 流；流生命周期归 `agentChat` store，切页面不中断（D55） |
| 会话「有更新」 | `GET /api/agent/events` SSE，只推 `session-updated` 信号（D61） |
| 顾客—商家聊天 | 60 秒一次性票据换 SSE（`/api/chat/stream`），断线重连 |
| 顶栏角标 / 通知 | 30 秒轮询，回前台立即刷新；通知列表 10 秒轮询 |
| AI 会话历史 | 会话打开且非流式时 10 秒轮询，SSE 信号到达时立即刷新 |

**权限与路由**：路由 `meta` 做第一层拦截（未登录跳登录、非管理员 / 非商家回首页）；
菜单和按钮用权限码过滤；所有写操作仍由后端 `@PreAuthorize` 与服务层归属校验兜底。

**构建与测试**：Vite 构建产物由 Nginx 托管；开发用 `npm run dev`，类型检查
`npm run type-check`，单元测试 `npm run test`。页面级 E2E 未做，回归依赖手工走查（§7）。

### 3.8 演进边界

- **模块依赖只沿 DAG**：新增业务代码放在对应领域模块，`app` 只做接入与装配；跨模块读取走
  service 契约，方向相反时在调用方定义端口、由下游模块实现，不允许反向 Maven 依赖（D63）。
- **单实例假设**：SSE 在线注册表、布隆预热、订单 / 售后 / 关注扫描都按单实例实现；
  扩容前需要 Redis Pub/Sub、分布式锁或 MQ。
- **可靠投递边界**：下单补账与超时关单是「至少一次 + 数据库幂等 + 扫描兜底」，不是严格一次；
  进程内事件（订单关注、角标失效）在多实例下会漏发。
- **历史与决策分开**：本节只描述当前结构，不记录「什么时候加了什么」；里程碑与踩坑在
  [HANDOFF.md](../HANDOFF.md)，取舍理由在 [decisions.md](decisions.md)，已知限制在 §7。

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

### 4.6 售后接口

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

### 4.7 下单接口

`POST /api/orders` 返回 `CheckoutView`，订单初始状态为 `CREATING`（`statusLabel`「创建中」）；
前端轮询订单详情直到 `PENDING_PAYMENT`（可支付）或 `CREATE_FAILED`（提示原因）。
`async=false` 时同步补账，返回时订单已是 `PENDING_PAYMENT`。

| 接口 | 行为 |
|---|---|
| `POST /api/orders` | 同步段落占位订单 + 明细；异步补账；`async=false` 退化为同步建单 |
| `GET /api/orders/{id}` / 列表 | 返回 `CREATING` / `CREATE_FAILED` 状态与中文名；`createError` 随订单返回 |
| `POST /api/orders/{id}/pay` | 仅 `PENDING_PAYMENT` 可支付；`CREATING` 返回业务错误「订单创建中，请稍后」 |
| `POST /api/orders/{id}/cancel` | 仅 `PENDING_PAYMENT` 可取消；`CREATING` 与已支付订单不可取消（D28） |
| MQ 事件 | 内部契约，不对外暴露；rag_helper 无需改动 |

---

## 5. 关键设计取舍汇总

| 决策 | 取舍 | 代价 / 边界 |
|---|---|---|
| 单体 + 多模块 Maven | 编译期强制大领域单向依赖；一个进程、一个库，调试与事务边界不变 | 共享 model 暴露全部 pojo；模块边界仍靠评审防绕过；不能水平扩容，多实例问题延后（D63） |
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

**决策记录（D1–D71）已于 2026-12-13 抽离到 [docs/decisions.md](decisions.md)**：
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
| 单实例 | SSE 在线状态、布隆预热、订单扫描都按单实例写 | 扩容前需 Redis Pub/Sub 或粘性会话；多实例还须为每个实例配置不同的雪花节点号（D64） |
| 连接池默认 10 | 压测前必须调大 | 只在压测时用启动参数覆盖 |
| CI 无 MinIO | 4 条依赖 MinIO 的用例被跳过 | 已知缺口，非遗漏（`SKIP_MINIO_TESTS`） |
| 前端仅纯逻辑测试 | 页面/交互回归仍依赖手工走查 | T5 已覆盖状态 tag、权限指令、登录态；页面级 Playwright smoke 未做 |
| 生产（演示）无 HTTPS / 备份 / 监控 | 内网演示可接受，不可当真实运营环境 | 缺口表见 deployment.md |
| 无集中日志 / 指标 / 链路追踪 | dev 看控制台或 `.dev-logs/`；prod 仅 `logs/its-my-go.log` JSON 文件（未采集），无 metrics / tracing | 演示可接受；接入方向见 §3.5.4 |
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

