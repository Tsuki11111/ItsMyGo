# 实现说明 · 一次买够（ItsMyGo）

> **读者**：想知道「这些代码具体是怎么跑的」的人（包括下一个接手项目的会话）
> **性质**：**实现层**文档 —— 一条请求怎么流转、每个机制怎么落地、为什么这么写
>
> 三者分工：**README** 讲「是什么」（技术栈 / 架构 / 部署）、
> **HANDOFF** 讲「到哪了」（进度 / 下一步 / 踩过的坑）、
> **本文**讲「怎么做到的」（实现细节）。
> **文档分层**：需求与范围看 [requirements.md](requirements.md)、选型与架构看
> [architecture.md](architecture.md)、**状态 / 坑 / 操作**看 [HANDOFF.md](../HANDOFF.md)、
> 接口清单看 [api.md](api.md)。本文只讲**实现**。
>
> ⚠️ **本文是代码的镜像：只要实现变了（新增机制、换了做法、改了关键取舍），就要同步更新本文。**
> 过期的实现文档比没有更糟 —— 它会让人按旧做法去改新代码。
> **章节顺序约定**：新增小节按编号插入 §3 对应位置，**不要追加到文件末尾**
> （否则会落到 §7 之后，破坏编号顺序）。

---

## 1. 一条请求的完整旅程

以「顾客带 token 查询商品列表」为例：

```
GET /api/products?keyword=HAK          Authorization: Bearer <JWT>
   │
   ├─ JwtAuthenticationFilter          ① 取 token → 验签 → 解析出 CurrentUser
   │                                      → 构造 Authentication 放进 SecurityContext
   │
   ├─ Spring Security 授权              ② 查 SecurityConfig 里的路径规则
   │                                      （GET /api/products/** 是 permitAll，放行）
   │
   ├─ DispatcherServlet → ProductController
   │                                   ③ 接参数（@RequestParam），调 Service，包 Result
   │
   ├─ ProductServiceImpl               ④ 业务规则：拼查询条件、分页归一化
   │
   ├─ ProductMapper (BaseMapper)       ⑤ MyBatis-Plus 由实体 + Wrapper 生成 SQL
   │
   └─ MySQL                            ⑥ 返回；往回逐层包装成 Result<T> → JSON
```

出错时（业务异常 / 参数校验失败 / 未捕获异常）在 ③④ 之间抛出，
由 `GlobalExceptionHandler` 统一转成 `Result`，**Controller 里不用写 try-catch**。

---

## 2. 横切机制

### 2.1 统一响应体 `Result<T>`

`common/Result.java` —— 所有接口返回同一个形状：

```json
{ "code": 200, "message": "成功", "data": { ... } }
```

四个静态工厂：`ok()` / `ok(data)` / `fail(ResultCode)` / `fail(int, String)`。
`ResultCode` 是枚举，**code 与 HTTP 语义对齐**（200 / 400 / 401 / 403 / 404 / 500），
前端拿到 code 就能判断，不用维护第二套错误码表。

### 2.2 全局异常处理 `GlobalExceptionHandler`

`@RestControllerAdvice`，三类异常三种处理：

| 异常 | 处理 | 为什么 |
|---|---|---|
| `BizException` | 用异常自带的 code/message 返回，**只打 warn 不打堆栈** | 可预期的失败（库存不足、越权），堆栈是噪音 |
| `MethodArgumentNotValidException` | 取**第一条**字段错误当提示 | `@Valid` 校验失败，一次只提示一个更清楚 |
| 其他 `Exception` | 打 error 全堆栈，对外只回「服务器内部错误」 | 不把内部细节泄给调用方 |

`BizException` 带 `code` 字段，所以业务失败也能用非 400 的码（例如越权用 404）。

### 2.3 认证与鉴权全链路

**无状态**：`SessionCreationPolicy.STATELESS`，不存 session，全靠 JWT。

**注册**（`AuthServiceImpl.register`）：
1. 密码 `BCryptPasswordEncoder.encode()` 后落库（**绝不明文**）
2. 插入失败捕获 `DuplicateKeyException` → 说明用户名被占

> 关键点：靠数据库 `uk_username` 唯一索引兜底，**不是「先 select 再 insert」**——
> 后者两个请求同时来会双双通过检查，然后一个插入失败。

**登录**（`login`）：查库 → `passwordEncoder.matches()` → 签发 JWT。
用户不存在与密码错误返回**同一句提示**，不泄露「这个账号是否注册过」。

**密码策略**：注册与改密的新密码必须 **8–64 位，且同时包含字母和数字**
（`RegisterRequest` / `ChangePasswordRequest` 的 `@Pattern`）。登录不重新校验强度，
兼容历史账号；演示账号 `123456` 仍可登录。

**JWT 内容**（`JwtService`）：subject = userId，claim = username + role，
HS256 签名，有效期取 `itsmygo.jwt.expire-minutes`。

**每个后续请求**（`JwtAuthenticationFilter`，继承 `OncePerRequestFilter`）：

```
Authorization: Bearer xxx
   → jwtService.parse()           验签 + 验有效期，失败抛 JwtException
   → 成功：new UsernamePasswordAuthenticationToken(
              new CurrentUser(id, username, role),
              null,
              List.of(new SimpleGrantedAuthority("ROLE_" + role)))   ← 注意这个前缀
   → 放进 SecurityContextHolder
```

> 两个容易踩的点：
> 1. 解析失败**不在这里抛错**，只 `clearContext()` —— 让请求继续走到 Security 的
>    entry point，由它统一返回 401 JSON（否则会走 Servlet 容器的错误页）
> 2. authority 必须是 `ROLE_` 前缀，因为 `SecurityConfig` 里用的是 `hasRole("ADMIN")`

**路径权限**（`SecurityConfig`）按从宽到严排列，**顺序不能乱**：

```java
.requestMatchers("/api/health", "/api/auth/register", "/api/auth/login").permitAll()
.requestMatchers(HttpMethod.GET, "/api/products/**", "/api/categories/**").permitAll()
.requestMatchers("/api/admin/**").hasRole("ADMIN")
.anyRequest().authenticated()
```

401 与 403 也是统一响应：`authenticationEntryPoint` 返回未登录，
`accessDeniedHandler` 返回权限不足，都手写 JSON（`writeError` 方法）。

**取当前用户**：Controller 参数上写 `@AuthenticationPrincipal CurrentUser user`，
直接用 `user.id()`，**不要**自己去读 `SecurityContextHolder`。

### 2.4 数据库迁移（Flyway）

`itsmygo-app/src/main/resources/db/migration/V{n}__{name}.sql`，启动时自动执行，当前已到 **v49**。

**规矩：只增不改。** 已执行过的脚本改内容，Flyway 校验不过会启动失败。
要改表结构就加新脚本（如 V3 给 users 加 role 就是 ALTER）。

Flyway 自己建的 `flyway_schema_history` 表是迁移记录，**不要动**。

### 2.5 容器化部署（Dockerfile / Compose）

**后端镜像**（根 `Dockerfile`）：`maven:3.9.9-eclipse-temurin-17` 里先复制根与 3 个子模块（common / model / app）的
`pom.xml`、`src` 及 `docs/policies`，再 `mvn -DskipTests package`；产物取
`itsmygo-app/target/*.jar` 拷进 `eclipse-temurin:17-jre`；启动参数
`-XX:MaxRAMPercentage=75`。`.dockerignore` 排除 `target`、`.env`、前端 `node_modules`。

**前端镜像**（`frontend/Dockerfile`）：Node 22 `npm ci && npm run build`，
产物交给 `nginx:1.27-alpine`。**构建上下文是仓库根，不是 `frontend/`** —— PolicyView
用 `?raw` 直接导入 `docs/policies/*.md`，两个目录必须保持仓库里的相对位置；
Dockerfile 把前端工程放到 `/app/frontend`、政策文本放到 `/app/docs/policies`。
`frontend/nginx.conf` 负责六件事：`/api/` 反代 `http://backend:8080`；
`/its-my-go-product-images/` 反代 `http://minio:9000`（商品图同源）；
`/rag-images/` 反代 `http://host.docker.internal:9000`（客服召回图同源）；
`proxy_buffering off` 保证 SSE 实时；`client_max_body_size 210m` 放行知识库 PDF；
**`index.html` 不缓存、`/assets/` 长缓存** —— 否则发版后浏览器继续用旧 bundle，
改了样式用户也看不到。SPA 路由用 `try_files ... /index.html`。

**Compose 拓扑**（根 `docker-compose.yml`）：MySQL / Redis / MinIO / RabbitMQ /
backend / frontend 六服务 + `seed` profile。容器、卷、网络统一 `its-my-go-*`；
中间件都带 healthcheck，backend `depends_on ... service_healthy`；
frontend 依赖 backend。seed 用 MySQL 客户端镜像依次导入 `sql/seed-data.sql` 与
`sql/seed-product-details.sql`（商品详情文案按商品名 UPDATE，因为 reset 后自增 id 会变），
**客户端必须带 `--default-character-set=utf8mb4`**（否则中文按 latin1 入库变乱码）。

**两套地址必须分开**：

| 配置 | 谁用 | Compose 值 |
|---|---|---|
| `itsmygo.minio.endpoint` | 后端 SDK 上传/读取 | `http://minio:9000` |
| `itsmygo.minio.public-endpoint` | 浏览器 `<img src>` | `/`（同源相对路径，默认） |

`StorageServiceImpl` 构造时注入两者，对象 key 用 endpoint 操作，返回 URL 一律用
`public-endpoint` 拼。否则容器部署时浏览器会拿到 `http://minio:9000/...` —— 域名不可解析。

**public-endpoint 默认是 `/`**：数据库只存 `/its-my-go-product-images/...` 相对路径，
浏览器请求同源路径，由前端 Nginx（生产）或 Vite（开发）反代到 MinIO。
**不要把它配成绝对地址** —— 2026-11-05 前存的是 `http://<宿主机>:9000/...`，
VM 的 DHCP 换 IP 后订单快照、头像、SKU 图全部指向不存在的主机，历史数据无法加载。
相对路径同时避免混合内容（HTTPS 页面加载 HTTP 图片）。

**环境变量来源**：Compose 的 `environment` 覆盖 `env_file: .env`。本地调试用的
`AGENT_GRPC_TARGET=127.0.0.1:8003` 不能直接进容器，因此 Compose 读的是
`RAG_AGENT_GRPC_TARGET` / `RAG_AGENT_IMPORT_URL` / `RAG_AGENT_EVAL_URL`
（默认服务别名 `rag-agent:8003` / `http://rag-import:8001` / `http://rag-chat:8002`）。
`.env` 里的 `AGENT_GRPC_KEY` 仍然直接传入，联合部署脚本用 shell 环境变量保证两边一致。

**共享网络与联合部署**：backend 在 `its-my-go-net` 上增加别名 `its-my-go-backend`；
rag_helper 的覆盖文件 `docker-compose.itsmygo.yml` 把三个 agent 服务接入同一网络，
分别提供 `rag-agent` / `rag-chat` / `rag-import` 别名，并把 agent 回调 Java 的地址
改成 `http://its-my-go-backend:8080`。网络声明为 `external: true`，所以必须先起
ItsMyGo（`rag_helper/deploy.sh joint` 已处理顺序与共享密钥）。

**前端构建期变量**：`VITE_TMAP_KEY` 被 Vite 写死进静态文件，Docker 构建 context
只有 `frontend/`，拿不到仓库根 `.env`；由 Compose build args → `ARG` → `ENV` 传入。

**脚本**：根目录 `deploy.sh` / `deploy.ps1` 是唯一入口。首次执行会从 `.env.example`
生成 `.env`，补齐随机密码（JWT / DB / RabbitMQ / MinIO）并生成 `admin` 初始密码；
然后 `docker compose up -d --build`，等后端 `/api/health`，商品表为空时导入演示数据。
`up --no-seed` 跳过演示数据；`down` / `logs` / `status` / `seed` / `reset` 分别对应
停服、日志、状态、重新导入和清空数据卷。联合部署由 `rag_helper/deploy.sh joint` 负责
（见其 implementation §9）。

### 2.6 领域常量（`common.constants`，D66）

所有**值常量**统一收口到 `itsmygo-common` 的 `com.tsuk1.itsmygo.common.constants` 包，按领域拆 24 个
`XxxConstants`（`CommonConstants` / `OrderConstants` / `ProductConstants` …），全部是 `public static final`，
构造器私有。原散落在实体（`ChatMessage.SENDER_*` / `Merchant.PLATFORM_MERCHANT_ID`）、服务内的
`MAX_PAGE_SIZE` / Redis key 前缀 / TTL / 表头等都已迁入；`AfterSaleConstants` 整类搬入（含
`nullToEmpty` / `nz` 小工具，`isRefundable` 归入 `OrderConstants`）。

**不迁入常量类的东西**（留在原类作为运行时对象 / 状态）：

- `SecureRandom`
- Redis Lua 脚本统一外置在项目根目录 `lua/`（D71，由 common 打包、`RedisScriptUtils` 加载），不在常量类，也不写在类内
- gRPC `Metadata.Key`（`AgentGrpcClient`）
- 可变的 `PlatformPolicyParser.META` 注册表、`Logger`
- 依赖私有嵌套 record 的 `ShipmentServiceImpl.COURIERS` / `ORIGINS`

新增常量时放进对应领域常量类；跨领域通用的（分页上限、日期格式、缓存加载锁等待参数）放 `CommonConstants`。

---

## 3. 业务模块实现要点

### 3.1 账号（`AuthServiceImpl`）

已在 §2.3 讲完注册/登录。补充：注册出来的用户 role 固定为 `RoleConstants.CUSTOMER`，
**管理员不开放自助注册**（只能直接改数据库），否则任何人都能把自己提权成管理员。

**用户中心的三件事**（`UserServiceImpl` + `UserController`，`/api/user/*`）：

- `GET/PUT /api/user/profile`：昵称与手机号。只更新传进来的字段（`updateById`），
  不要把查出来的整条 User 再写回去 —— 会覆盖并发改过的其它字段。
  头像**不在这个 DTO 里**：它只能来自上传接口，否则用户能提交任意 URL
- `PUT /api/user/password`：先 `passwordEncoder.matches` 校验旧密码，**失败返回 400 而不是 401** ——
  401 会触发前端拦截器自动登出，用户只是输错一次旧密码不该被踢出去。新旧相同也拒绝
- `POST /api/user/avatar`：`StorageService.uploadAvatar`（对象放 MinIO 的 `avatars/`，
  和商品图的 `products/` 分开），按用户限流 10/分钟，单独限 2MB

`LoginResponse` 里也带上了 `avatar`，这样重新登录后头像不会丢。
改密码**不会吊销 token**（JWT 无状态），由前端改完后主动 `logout()`。

### 3.2 收货地址（`AddressServiceImpl`）—— 越权校验的样板

**越权校验只有一出口**（`requireOwned`）：

```java
private Address requireOwned(Long userId, Long id) {
    Address address = addressMapper.selectById(id);
    if (address == null || !userId.equals(address.getUserId())) {
        throw new BizException(ResultCode.NOT_FOUND, "地址不存在");
    }
    return address;
}
```

**为什么是 404 而不是 403**：403 等于告诉调用方「这条数据存在，只是不属于你」——
把别人数据的 id 空间暴露了。404 则一律当「不存在」，什么也不透露。

增删改全部先过这个方法；列表查询则直接在 SQL 里 `eq(userId)`。

**默认地址唯一**：设置某条为默认时，先 `clearDefault(userId)` 把该用户其他地址清零，
两步包在 `@Transactional` 里。

**手机号校验**：按大陆口径 `^1[3-9]\d{9}$`（1 开头、第二位 3-9、共 11 位），
和淘宝/京东一致，**只收手机号、不接座机**。前端 `el-form` 用同一条正则即时提示，
后端 `@Pattern` 作最终防线 —— 前端校验只是体验，真正拦住脏数据的是后端。
个人资料里的手机号是**选填**，空串放行（正则里带 `^$` 分支）。

### 3.3 分类（`CategoryServiceImpl`）—— 树形结构怎么组装

`tree()` **一次查全表，再在内存里递归组树**：

```java
List<Category> all = categoryMapper.selectList(...);
Map<Long, List<Category>> byParent = all.stream()
        .collect(Collectors.groupingBy(Category::getParentId));   // 按父 ID 分组
return buildNodes(TOP_LEVEL, byParent);                            // 从 0 递归下去
```

> **不按层递归查库**（那会有 N+1 次查询）。分类表很小，全查一次内存分组最快。
> 真实电商里分类也就几百条，这个做法一直够用。

**删除前两道校验**：下面还有子分类 → 拒绝；下面还挂着商品 → 拒绝。
另外 `update()` 里挡了「把自己设成自己的父分类」。

**顾客端 vs 管理端**：同一个 `tree(boolean onlyEnabled)`，
顾客端传 `true`（只出 status=1），管理端传 `false`（全出）。

### 3.4 商品（`ProductServiceImpl`）

**分页**用 MyBatis-Plus 的 `Page`，但**必须先在 `MyBatisPlusConfig` 注册
`PaginationInnerInterceptor`**，否则既不拼 LIMIT 也不查总数（total 恒为 0）。

**查询条件**全用 Lambda Wrapper，三个条件的开关靠第一个布尔参数：

```java
.eq(onlyOnSale, Product::getStatus, ON_SALE)          // 顾客端才加 status=1
.eq(categoryId != null, Product::getCategoryId, categoryId)
.and(hasText(keyword), w -> w.like(Product::getName, keyword)
                              .or().like(Product::getSubtitle, keyword))
```

**关键词搜索目前用 LIKE**（`%kw%`）—— 数据量小够用，不需要配 ngram 分词。
上万条以后再换 FULLTEXT 或搜索引擎，代码里已留注释。

**上架/下架的双重效果**：顾客端列表里看不到（`status=1` 过滤），
**详情也返回 404**（`detailForCustomer` 里判断），管理端则全都能看。

**分页参数归一化**：页码最小 1，每页条数夹在 1–100，防止 `size=999999` 打穿数据库。

### 3.5 对象存储（`StorageServiceImpl`）

**复用本机共用的 MinIO 实例**，靠 bucket 隔离（`its-my-go-product-images`）。

上传流程：

```
MultipartFile
  → 扩展名白名单校验（jpg/jpeg/png/gif/webp）——防止传 .sh/.jsp 之类
  → ensureBucket()：懒初始化，bucket 不存在就建 + 配公开只读策略
  → objectName = prefix + UUID + "." + 扩展名    ← UUID 防重名/防路径穿越
  → minioClient.putObject(...)
  → 返回 {public-endpoint}/its-my-go-product-images/{prefix}xxx.png
```

> URL 的 host 来自 `itsmygo.minio.public-endpoint`，不是后端连接用的 endpoint。
> 默认它是 `/`，所以返回的是同源相对路径 `/its-my-go-product-images/...`：
> 生产由前端 Nginx 的 `location /its-my-go-product-images/` 反代到 `minio:9000`，
> 开发由 Vite 的 `proxy` 反代。数据库里也只存这个相对路径 —— 换 IP / 换域名不影响历史图片。

按用途分三个前缀：商品图 `products/`（5MB multipart 上限）、头像 `avatars/`（2MB）、
店铺 Logo `merchants/`（2MB）。店铺 Logo 有两个入口：商家后台走
`POST /api/merchant/files/upload`；**入驻申请人还没有 MERCHANT 角色**，走
`POST /api/merchant-apply/logo`（仅要求登录，按用户限流）。

**商品图缩略图**（V28）：商品列表卡片用 400×400 缩略图，详情页仍用原图。
- 上传商品图时（`uploadProductImage`）立刻生成一版，存到 `products/thumbs/<原相对路径>.jpg`
  （原图 `products/seed/1722.jpg` → 缩略图 `products/thumbs/seed/1722.jpg`），
  中心裁切 + JPEG 质量 0.82；对象名由原图决定，重复调用不会串图。
- 商品创建/更新、SKU 整组保存时，只要图片变了或 `thumb_image` 为空，就再 ensure 一次；
  已存在（`statObject` 命中）直接复用，不重复处理。
- 读取用 `ImageIO`，WebP 靠 TwelveMonkeys 的 `imageio-webp` 插件；**生成失败只记日志、
  返回空串**，前端回落到原图，缩略图不能阻断商品保存。
- `products.thumb_image` / `product_skus.thumb_image` 存结果；
  `POST /api/admin/products/backfill-thumbnails` 给存量数据补生成。
- 只剩本系统 MinIO 里 `products/` 开头的 URL 会被处理，外链直接跳过（不做任意外链下载）。

**桶策略设为公开只读**（`s3:GetObject` 允许 `*`），这样商品图 URL 能直接放进 `<img src>`
被浏览器加载，不用每次生成预签名 URL。

**懒初始化而不是 `@PostConstruct`**：MinIO 没起来时应用照样能启动，
只有真正上传时才报错 —— 否则整个应用会被一个非核心依赖拖死。

**幂等**：`bucketReady` 标志 + 双重检查，避免每次上传都去查一次 bucket 是否存在。

### 3.6 购物车（`CartServiceImpl`）

**加购用一条原子 SQL**，而不是「先查再插/改」：

```sql
INSERT INTO cart_items (user_id, product_id, sku_id, quantity, selected)
VALUES (?, ?, ?, ?, 1)
ON DUPLICATE KEY UPDATE quantity = quantity + #{quantity}
```

> 靠 `uk_user_sku (user_id, sku_id)` 唯一索引 + `ON DUPLICATE KEY UPDATE` 一次搞定
> 「不存在就插、已存在就累加」。换成「先 select 判断再 insert/update」，
> 两个请求同时加购同一规格会双双查到「不存在」、双双插入，其中一个必然撞唯一索引报错。
>
> 唯一键从「用户 + 商品」换成「用户 + SKU」之后，**同一件商品的不同规格可以各占一行** ——
> 这正是多规格购物车和单规格时代最大的区别（见 §3.12）。

**视图组装**（`buildView`）：购物车行只存 `product_id`，展示需要商品名/图/价/库存 ——
所以**按 productId 批量查一次商品、再按 skuId 批量查一次 SKU，然后内存拼装**，
不做逐行查库（N+1），也不做 join
（join 了还得处理重复列名）。

**商品被删除时**不隐藏这一行，而是显示「商品已删除」让用户自己删 —— 静默消失比看得见的异常更让人困惑。

**总价只算「已勾选 且 可购买」的项**，且用 `BigDecimal` 累加。

**角标计数缓存**（`GET /api/cart/count`，app 的 `cache.CartCountCache`）：

顶栏 30 秒轮询是购物车最热的读路径，但它只需要一个数字。所以单独开一条缓存：

```
its-my-go:cart:count:{userId}   Hash, TTL 5 分钟 ±20%
  count      -> 所有行 quantity 之和
  builtAt    -> 重建时间（毫秒，排查用）
  sku:{id}   -> 该规格在购物车里的数量
```

- 读：`HGET count` 命中即返回；未命中按用户用 `RedisLock` 抢锁回源
  （`SELECT sku_id, quantity`），再用 Lua 把 `DEL + HSET + EXPIRE` 原子重建——
  避免并发读到半成品，也避免崩溃留下不带 TTL 的 key。
- **读命中不续期**：轮询 30 秒一次，如果读也续期，活跃用户的缓存永远不过期，
  角标会一直停在第一次的值；过期后由下一轮轮询回源。
- 写：加购 / 改数量 / 删除在写库成功后发 `CartChangedEvent`，下单补账删除购物车行后
  同样发事件；统一由 `CartBadgeEvictListener` 的
  `@TransactionalEventListener(AFTER_COMMIT, fallbackExecution = true)` 删 key。
  有事务的写路径在提交后删，无事务的写路径立即删；提交前读到的旧缓存对应旧库状态，
  不存在「缓存比库新」的窗口。
- 降级：Redis 异常一律记日志并直查数据库，购物车不能因为缓存挂掉而不可用。
- 商品归档清理删除购物车行时不做跨用户精确驱逐，角标最多旧 5 分钟；
  购物车页本身实时查库，不受影响。
- **不缓存购物车明细与订单**：它们用户私有、频繁变动，且下单链路必须读实时数据。

**顶栏角标聚合**（`GET /api/badges`，`BadgeServiceImpl`）：

登录后前端 30 秒轮询这个聚合请求，一次返回购物车数量（上面的缓存）、
消息未读（`ChatService.unread`，会话物化列汇总）与可领券数量（领券中心列表派生）。
消息未读另由 `badge` store 每 10 秒调轻量接口 `/api/chat/unread-count` 补一轮——
聊天页之外没有 SSE，10 秒轮询让新消息在顶栏的延迟可接受；页面
`visibilitychange` 变可见或窗口重新获得焦点时立即刷新一次，不等定时器。
只聚合「读」，不统一「计算」：三个计数语义不同，接口只做拼装，不跨模块查表。
**角标只用于计数，不设计任何过期 / 自动清零**：未读数只随新消息与已读动作变化。
未登录时前端只刷新可领券数量（领券中心匿名可看）；各域自己的接口保留给明细页。

### 3.7 订单与状态机（`OrderServiceImpl` 门面 + `OrderStateService` + `OrderStatus`）

**类结构（2026-12-10 拆分）**：`OrderServiceImpl` 只做门面转发，对外接口 `OrderService` 不变；
实现按职责在同包拆分：`OrderTokenService`（提交令牌）、`OrderCreationService`（拆单 / 算钱 /
预扣 / 占位单）、`OrderQueryService`（三端查询 + 视图组装 + 归属校验）、`OrderPaymentService`、
`OrderRefundService`、`OrderCancelService`、`OrderShipService`、`OrderStateService`
（状态机 + 库存 / 券回滚）、`OrderNoGenerator`（订单号 / 支付号）。

**状态机集中在一个枚举里**（`OrderStatus.canTransitionTo`），不允许散落到各个 Service 里 `if`：

```
待支付 ──支付──> 待发货 ──发货──> 待收货 ──确认收货──> 已完成
   │                 │
   └──取消──> 已取消  └──取消──> 已取消        待收货之后不能取消，已完成/已取消是终态
```

**展示文案**：`PAID` 显示「待发货」，`SHIPPED` 显示「待收货」；枚举名、数据库存储值和
接口 `status` 不变，老订单无需迁移。顾客端订单 Tab 按 `PAID` / `SHIPPED` 拆成
「待发货」「待收货」。

所有状态变更都走同一个 `OrderStateService.transition(order, target, stampSetter)`：先问状态机准不准，
不准就抛「订单当前是「待支付」，不能变成「待收货」」，然后才改状态和时间戳。
**非法流转在这一处被挡住**，而不是在每个接口里各写一遍校验。

**两种下单来源：购物车结算 / 立即购买**

- `CreateOrderRequest.items` **为空** → 从购物车**勾选项**下单，下单后删掉这些行
- `items` **传了** → 就是「立即购买」，**完全不碰购物车**

两种来源在 Service 里先归一到同一个内部结构，之后走同一条路：

```java
private record OrderLine(Long productId, int quantity) { }

boolean fromCart = request.items() == null || request.items().isEmpty();
List<OrderLine> lines = fromCart ? selectedCartLines(userId) : buyNowLines(request.items());
...
// 只有购物车结算才清空勾选行 —— 「立即购买」从头到尾没碰过购物车
if (fromCart) { cartItemMapper.delete(...); }
```

**最后那个 `if` 就是两种来源唯一的实质差异**，也是「立即购买」的语义所在：
用户没让我加购物车，我就不能动它。库存扣减、快照、令牌那些全都共用。

**订单快照**（`order_items` 的 `product_name` / `product_image` / `spec_text` / `unit_price`）：

```java
item.setProductName(product.getName());     // 下单那一刻的名字
item.setUnitPrice(sku.getPrice());          // 下单那一刻**那一款**的价格
item.setSpecText(sku.getSpecText());        // 「颜色:黑色;版本:静音版」
```

`product_image` 优先取该 SKU 的图，没有 SKU 图才用商品主图。历史订单可能没有图片快照
（下单时商品无图，或演示数据重置后商品被删），读取订单时 `fillMissingProductImages()`
**只对空值**用当前 SKU / 商品图兜底，已有快照保持不动；商品已删除则保持空，前端用
首字渐变占位。**价格、名称等其他快照字段不做任何兜底。**

`product_id` / `sku_id` 只是留个追溯线索，**展示订单时绝不能 join 商品表取当前值** ——
否则商品一改价，所有历史订单的金额跟着变，对账就废了。

`spec_text` 同样是快照、而且**必须**是快照：规格值会改名、会被删掉，
历史订单得原样显示当时买的是哪一款。`SkuOrderTest` 里有一条专门盯这个 ——
下单后把「白色」改名叫「珍珠白」，订单里读出来仍是「白色」。

收货信息同理：`orders.receiver / phone / address` 也是下单时的快照，
用户事后改地址或删地址都不影响历史订单。

**订单号 / 支付流水号**：雪花 ID（D64），由 `OrderNoGenerator` 封装 MyBatis-Plus `Sequence`
本机生成 —— 41 位毫秒时间戳 + 5 位 `datacenterId` + 5 位 `workerId` + 12 位毫秒内序列。
订单号为 19 位数字字符串，支付流水号为 `PAY` + 雪花 ID；`workerId` / `datacenterId` 从
`itsmygo.snowflake.worker-id` / `datacenter-id` 读取（`.env` 的 `SNOWFLAKE_WORKER_ID` /
`SNOWFLAKE_DATACENTER_ID`，取值 0–31，默认 0，多实例必须各不相同）。`Sequence.nextId()`
带同步锁，单实例 4096 ID/ms；时钟回拨 ≤5ms 时等待后重试，>5ms 直接抛异常拒绝生成；
数据库 `uk_order_no` / `uk_payment_no` 唯一索引保留兜底。测试见 `OrderNoGeneratorTest`
（格式、16 线程并发唯一、小回拨重试、大回拨抛错）。

### 3.7.1 状态流转必须是原子的（M4 补）

原先的 `transition` 是**两步**：`selectById` 读出来 → 判断 `canTransitionTo` → `updateById` 写回。
**两步之间有窗口**，并发请求会双双读到同一个旧状态、双双通过检查。

M3 时后果不明显（只是状态被写两遍，结果一样）。M4 加上支付流水后它变成了**真资损**：

| 场景 | 没有原子性会怎样 |
|---|---|
| 并发支付 | 生成**多条支付流水**（被 `payments.uk_order_id` 唯一索引兜住了） |
| **并发取消** | 执行**多次 `restoreStock`** → **库存凭空多出来**（没有任何唯一索引兜得住） |

改成条件更新，把「判断」和「修改」合成一条 SQL（跟库存扣减 §3.8 同一套路）：

```sql
UPDATE orders SET status = #{target} WHERE id = #{id} AND status = #{expected}
```

影响行数为 0 就说明状态已被别人改过，直接拒。

**变异验证**（去掉条件更新后跑测试）证实了这件事：

```
concurrentCancelRestoresStockOnlyOnce  ✗ 期望 1 个成功，实际 5 个全成功 → 库存回滚 5 次
concurrentPayOnlySucceedsOnce          ✓ 仍通过（被唯一索引兜住）
```

**教训**：测并发要挑**没有唯一索引兜底**的场景，否则测试会被兜底机制掩盖成"通过"。

### 3.7.2 支付流水与退款（M4）

**支付**：`pay()` 除了转状态，还往 `payments` 写一条流水（支付方式、流水号、金额、时间）。
`uk_order_id` 是数据库层兜底 —— 一个订单不可能有两条成功支付记录。

**退款**走完整的状态流转，**不是直接改状态**：

```
待发货 / 待收货 / 已完成 ──申请──> 退款中 ──同意──> 已退款（终态）
                                    │
                                    └──驳回──> 回到申请前的状态
```

三个实现要点：

1. **申请时记下 `status_before_refund`** —— 驳回要回到原状态，不记就回不去了
2. **审核期间库存不动** —— 万一被驳回呢。只有**同意**时才 `restoreStock`
3. **同意退款时同步把支付流水置为 `REFUNDED`** —— 那才是退款真正的凭据

**退款记录（V24）**：申请时记录原因（≤200 字，`RefundRequest`；顾客端强制填写，
后端允许为空以兼容智能体代申请与老客户端），同时写入 `refund_reason` 与
`refund_applied_at`；同意 / 驳回时写 `refund_handled_at`。
被驳回后再次申请会**清空上次的处理时间**。`refund_reason` 默认空串，
迁移时把存量 `REFUNDING / REFUNDED` 订单的 `refund_applied_at` 从 `updated_at` 回填，
`refund_handled_at` 只回填已退款订单。
`status_before_refund` 和 `refund_handled_at` 的「清空」都必须用
`LambdaUpdateWrapper.set(..., null)` —— `updateById` 会忽略 null 字段，
看起来执行成功、实际没清掉。

**超时取消**（`cancelExpired`）：批量取消超过 N 分钟未支付的订单并回滚库存。
管理端仍保留手动触发入口；M17 起另外挂了两条自动链路：
**RabbitMQ 延迟消息准时关单 + 数据库定时扫描兜底**，见 §3.26。

⚠️ **时间基准必须用数据库的 `NOW()`**：

```java
.apply("created_at < DATE_SUB(NOW(), INTERVAL {0} MINUTE)", window)
```

**不能拿 JVM 的 `LocalDateTime.now()` 去比** —— 本机 MySQL 容器原本跑在 UTC、应用跑在 UTC+8，
两者差 8 小时，结果是**刚下的订单被当成「已经超时 8 小时」立刻取消**。
（这个 bug 是 `freshOrderIsNotCancelledByExpiryJob` 抓出来的。）

**时区已经统一了**（见 HANDOFF §5.14）：容器用 `SET PERSIST time_zone='+08:00'` 改成了 +08:00。
但**这条规矩仍然成立** —— 拿应用时间去比数据库时间，等于默认两边时区一致，
这个假设迟早会破。让比较的两边都来自同一个时钟源最稳。

**防重复提交（一次性提交令牌）**

用户连点两次「下单」会生成两笔订单、扣两次库存 —— 这是实打实的资损。
前端禁用按钮不够（网络重试、直接调接口都绕得过去），要靠服务端。

```
① 进结算页：GET /api/orders/token  →  Redis 存 its-my-go:order-token:{userId}:{token}，TTL 10 分钟
② 提交订单：POST /api/orders 带上 token
③ 服务端：DEL 这个 key  →  返回 1 = 首次放行；返回 0 = 重复提交，拒
```

**关键在 `DEL` 是原子的**：两个并发请求同时删同一个 key，Redis 单线程处理，
只有一个返回 1 —— 所以**不需要额外加锁**就保证了「只有一个请求能往下走」。
（对比「先 GET 判断存在再 DEL」，那中间有竞态窗口。）

三个细节：

1. **令牌 key 里带 userId** —— 别人的令牌用不了（有独立测试守着）
2. **令牌消费放在业务逻辑之前** —— 重复提交在第一时间被挡，一个字节的业务都不会执行
3. **业务失败要把令牌还回去** —— `consumeToken` 之后套 `try/catch`，
   失败时 `restoreToken`；否则用户遇到「库存不足」改完数量再提交，令牌已经没了。
   注意区分：**「重复提交」不归还，「业务失败」才归还**

令牌必须带 TTL：既满足共用 Redis 的硬约束，也让没人用的令牌自然消失。

### 3.8 库存扣减（`StockServiceImpl` + `ProductSkuMapper.deductStock`）—— 本项目最值钱的一段

**要防的问题**：两个人同时买最后一件，不能都下单成功。

**粒度是 SKU，不是商品** —— 同一件商品的黑色和白色各算各的库存。
商品上的 `stock` 只是各 SKU 的汇总，不参与任何判定（见 §3.12）。

**两层防线**：

**第一层 · Redis 预扣** —— 原子 Lua 脚本（GET + 比较 + DECRBY 三步必须原子，分开写就有窗口；脚本文件：`lua/stock_reserve.lua`）：

```lua
local stock = redis.call('GET', KEYS[1])
if not stock then return -1 end
if tonumber(stock) < tonumber(ARGV[1]) then return -1 end
return redis.call('DECRBY', KEYS[1], ARGV[1])
```

作用是**把绝大多数并发请求挡在数据库之外**。键是 `its-my-go:stock:sku:{skuId}`，
**必须带 TTL**（30 分钟 ± 5 分钟抖动）——共用 Redis 是 volatile-lru，
不带 TTL 的键在内存打满时写失败。

**加载用互斥锁，防缓存击穿**：

```
                    库存键刚过期（TTL 到点）
                             ↓
   请求 1..N 同时发现 isLoaded() = false
                             ↓
        抢 RedisLock 加载锁（its-my-go:stock:sku:{id}:loading，TTL 5 秒）
              ↓                          ↓
        抢到的 1 个                   没抢到的 N-1 个
        双重检查 → 查库 → 写回          自旋等待（50ms × 最多 10 轮）
        finally 里放锁                  → 等不到就放弃，按库存不足处理
                             ↓
                  数据库总共只被查了 1 次
```

**为什么必须有这把锁**：裸 SETNX 只能保证**写入**唯一，**挡不住重复查询** ——
键一过期，N 个并发会一起 `selectById`，而「不让请求打到数据库」恰恰是这层缓存存在的意义。
这就是缓存击穿。

细节：① 抢锁统一走 `common.lock.RedisLock.tryLock(key, ttl)` —— 内部一条
`SET key token NX EX ttl`，**别拆成 SETNX + EXPIRE**（两步之间崩掉就是死锁）；
② 锁**必须带 TTL**；③ 拿到锁后**必须双重检查**，
因为抢锁期间上一个持锁者可能已经写好了；④ 放锁统一走 `Handle.unlock()`，在 `finally` 里调用，
用 Lua 比对 token 后删除，**只删自己的锁**（TTL 到期后别人抢到的新锁不会被误删）；
⑤ 没抢到的线程**绝不能也去查库**，只能等。

> **统一锁（2026-12-09；2026-12-10 改为可重入）**：全项目十余处手写的「`setIfAbsent` 抢 + `delete` 放」
> 都收敛到 `common.lock.RedisLock`：锁用 Hash 存「持有者 → 重入次数」（持有者 = JVM 实例 id + 线程 id），
> 同一线程重复 `tryLock` 累加计数并刷新 TTL，每次 `tryLock` 对应一次 `Handle.unlock()`，
> 计数归零才真正删除；释放走 Lua 按持有者比对，不会误删别人的锁。
> Redis 异常在抢锁时直接抛出，由调用方决定跳过还是降级。
> 一次性消费的幂等键（表单 `AgentFormGuard`、短信冷却、推广去重）**不是锁**，仍直接用 SETNX。

**实测对比**（`StockCacheBreakdownTest`，20 并发 + 故意 200ms 慢查询）：

| | 数据库被查询次数 |
|---|---|
| 有互斥锁 | **1** |
| 去掉互斥锁（临时改代码跑过一次） | **20** ← 这就是击穿 |

键不存在时从数据库加载，用互斥锁避免并发加载互相覆盖。

**第二层 · 数据库条件更新** —— **这才是防超卖的最终真相**：

```sql
UPDATE product_skus
SET stock = stock - #{quantity}, sales = sales + #{quantity}
WHERE id = #{skuId} AND status = 1 AND stock >= #{quantity}
```

`WHERE stock >= ?` 让「判断」和「扣减」在同一条 SQL 里完成，InnoDB 行锁保证原子，
**返回 0 就代表库存不足**。用 `stock = stock - ?` 而不是「先查出来再写回」——
后者并发下会互相覆盖，是经典的丢更新。

**为什么两层都要**：Redis 那层不追求与数据库强一致（键会过期、可能偏乐观/偏保守），
它只负责削峰；**正确性完全由数据库条件更新裁决**。第一层过了第二层没过，照样按库存不足处理。

**Redis 不在事务里，失败要手动回补**：

```java
Map<Long, Integer> reserved = new LinkedHashMap<>();
try {
    for (OrderLine line : lines) {
        ProductSku sku = skus.get(line.skuId());
        if (!stockService.tryReserve(sku.getId(), qty)) throw ...;       // 第一层
        reserved.merge(sku.getId(), qty, Integer::sum);
        if (skuMapper.deductStock(sku.getId(), qty) == 0) throw ...;     // 第二层
        productMapper.applyDeducted(sku.getProductId(), qty);            // 商品汇总，只为显示
    }
    // …建订单、清购物车
} catch (RuntimeException e) {
    reserved.forEach(stockService::release);   // 数据库由 @Transactional 回滚，Redis 得手动补
    throw e;
}
```

**取消订单会回滚库存**（`restoreStock`）：SKU 行 `stock + n`、`sales - n`，Redis 同步 `INCRBY`，
商品汇总用 `applyRestored` 拉回去。回补时只补**已存在**的键 ——
键过期后再 `INCRBY` 会凭空造出一个错误的库存值。

⚠️ 回补用的是订单项里那个 **`skuId`**（`item.getSkuId()`）。传成 `productId` 的话
数字看着也会动、测试也可能"过"，但补的是别人的库存 —— `SkuOrderTest` 里那条
「另一款纹丝不动」的断言就是专门盯这个的。

### 3.9 缓存防护另两项：穿透与雪崩

§3.8 讲的是**击穿**（热 key 过期 → 并发回源）。另外两件容易混为一谈的事：

| | 触发条件 | 本项目的对策 |
|---|---|---|
| **击穿** | 热 key **过期**，并发同时回源 | 加载加互斥锁（§3.8） |
| **穿透** | 查**压根不存在**的数据，缓存永不命中 | 布隆过滤器（本节） |
| **雪崩** | **大量 key 同时过期** | TTL 加随机抖动（本节） |

#### 穿透 → 布隆过滤器（`ProductBloomFilter`）

查一个不存在的商品 ID，库存缓存里当然没有它，于是每次都打到数据库 —— Redis 完全不起作用。
恶意刷接口时这就成了打库的利器。

**用 Redis bitmap 自己实现**（而不是 Guava 的本地布隆过滤器）：本地版在**多实例部署下各存一份**，
商品上下架无法同步，重启还会丢；放 Redis 里天然是分布式共享的。

```
BIT_SIZE = 2^20 位（128 KB）·  HASH_COUNT = 6 个 hash 函数
add          → 6 个 bit 全置 1
mightContain → 6 个 bit 全为 1 才返回 true
```

**特性**：说「不存在」**一定准**，说「存在」**有小概率误判**（假阳性）。
所以它只能用来**挡掉确定不存在的请求**，命中了的仍要正常查库：

```java
if (!bloomFilter.mightContain(id)) {
    throw new BizException(ResultCode.NOT_FOUND, "商品不存在或已下架");   // 一次库都不查
}
Product product = productMapper.selectById(id);                        // 命中的照常查
```

**两个必须做的维护点**：
1. **新商品创建时增量加入**（`ProductServiceImpl.create` 里 `bloomFilter.add`），
   否则刚上架的商品自己的详情页会被判成「不存在」
2. **应用启动时预热**（实现 `ApplicationRunner`）—— 重启后 Redis 里的位图可能已过期，
   过滤器若是空的会**把所有请求都判为不存在**，比没有过滤器还糟

6 个 bit 的读写各用一条 Lua 脚本一次往返完成，不是 6 次网络调用。

#### 雪崩 → TTL 随机抖动

库存键的 TTL 原本固定 30 分钟。若一批商品是同时被加载的，它们的键就会在**同一秒集体过期**，
那一瞬间所有请求一起回源 —— 和击穿的现象一样，只是成因是「同时过期」而非「单个热 key」。

```java
private Duration stockTtl() {
    long jitter = ThreadLocalRandom.current()
            .nextLong(-300, 301);              // ±5 分钟
    return STOCK_TTL_BASE.plusSeconds(jitter);
}
```

**凡是给一批 key 设 TTL，就该带抖动** —— 这条在实现里比记在文档里重要。

### 3.10 Cache-Aside：商品详情与分类树（`ProductCache` / `CategoryTreeCache` → `RedisCacheHelper`）

前面三节讲的是「缓存怎么不出事」，这节讲**缓存本身怎么用**。业务缓存统一封装在 app 的 `cache` 包
（`ProductCache` / `CategoryTreeCache` / `AuthIdentityCache` 等负责业务 key、TTL 与失效），底层复用
`common.cache.RedisCacheHelper`（只做与业务无关的 Cache-Aside）；通用锁在 `common.lock.RedisLock`。

**只有两处该缓存**，其余查询照旧直查数据库：

| 接口 | 缓存？ | 理由 |
|---|---|---|
| `GET /api/products/{id}` | ✅ `its-my-go:product:{id}`，TTL 10 分钟 | 热点、读多写少、所有人看到的一样 |
| `GET /api/categories` | ✅ `its-my-go:category:tree`，TTL 30 分钟 | 极热点、极少变动 |
| `GET /api/products`（列表/搜索） | ❌ | 关键词 × 分类 × 分页的组合太多，key 会爆炸 |
| `GET /api/cart/count` | ✅ `its-my-go:cart:count:{userId}`，TTL 5 分钟 | 30 秒轮询最热；只影响顶栏数字，最长旧 5 分钟（D37） |
| 购物车明细 / 订单 | ❌ | 用户私有 + 频繁变动，且下单必须读实时数据 |
| `GET /api/auth/me` | ❌ | 根本不查库 |

**读**（`getOrLoad`）：命中直接返回；未命中时**用互斥锁保护回源**（复用 §3.8 那套），
再写回缓存。写回时 TTL 带 ±20% 抖动。

**写**（`evict`）—— 这里是**双写一致性**真正登场的地方：

```java
productMapper.updateById(product);                       // ① 先更新数据库
productCache.evict(id);                                  // ② 再删缓存
```

**为什么是「删」不是「更新」**：并发更新两个请求时，「写缓存的顺序」可能和
「写库的顺序」相反，更新缓存会留下永久脏数据；删掉则下次读自然加载最新。
**删失败**也不要紧 —— TTL 是最终兜底，最多脏一个 TTL 周期。

**分类树为什么用数组接缓存**：`Class<T>` 传不了泛型（`List<CategoryNode>`），
用 `CategoryNode[].class` 绕开，出来再 `List.of` 包一层。

**管理端那份分类树不缓存** —— 管理员操作本来就少，缓存只会让「改完看不到自己改的」
变成困惑。

### 3.11 接口限流（`common.ratelimit`，切面在 app 的 `aspect` 包）

**用法**：在 Controller 方法上标注解，`com.tsuk1.itsmygo.aspect.RateLimitAspect` 拦截。

```java
@RateLimit(scene = "register", limit = 5, windowSeconds = 60, byIp = true)
@RateLimit(scene = "order",    limit = 10, windowSeconds = 60, byUser = true)
```

| 接口 | 粒度 | 配额 | 防什么 |
|---|---|---|---|
| 注册 | IP | 5/分钟 | 批量注册 |
| 登录 | IP | 10/分钟 | **密码暴力破解** |
| 下单 | 用户 | 10/分钟 | 脚本刷单（与提交令牌双重保险） |
| 上传 | 用户 | 20/分钟 | 刷存储 |

**算法：固定窗口计数 + Lua 原子**。INCR、首次设 TTL、判断三步必须在一条脚本里（脚本文件：`lua/rate_limit.lua`）：

```lua
local count = redis.call('INCR', KEYS[1])
if count == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end
if count > tonumber(ARGV[2]) then return 0 end
return 1
```

分开写的话，「INCR 之后、EXPIRE 之前」进程挂掉会留下**永不过期的计数键**，
那个场景的配额就永远卡死了。

**窗口边界**会放行到接近 2 倍配额（第 59 秒打满、第 61 秒又能打满）。对「防刷防爆破」
完全可以接受；要精确得用滑动窗口（ZSET 记时间戳），代价是每个请求都要存一个成员。

**Redis 挂了怎么办 → fail-open（放行）**。限流是保护措施，不该因为它自己抖了一下
就把整个站点拒之门外。

**刻意不读 `X-Forwarded-For`**：那个头客户端可以随便伪造，信它等于给攻击者
无限换 IP 绕过限流的机会。本项目单体直连、前面没有可信代理，用 `remoteAddr` 就够。
将来真上了 Nginx，得改成只信任来自已知代理的 XFF。

**总开关** `itsmygo.ratelimit.enabled`（默认 true）—— 生产出事故时可以一键关掉止血。

#### 四个必须知道的坑（当天全踩了一遍）

**① 库存拆成独立接口，详情里的 `stock` 也不受缓存影响**

一开始详情缓存里的 `stock` 会滞后（下单不失效它，否则高频下单会把缓存打穿）。
最终方案是**把库存从「缓存的字段」里拿出去**：

- 新增 `GET /api/products/{id}/stock` → 实时库存
- **数据来源是 §3.8 那个库存计数器**（`its-my-go:stock:sku:{skuId}`），它本来就在被实时维护
  （下单 DECRBY、取消 INCRBY），**读它一次库都不用查**
- 详情接口里也把 `stock` 换成计数器的值 —— 从缓存反序列化出来的对象是新实例，
  改它不会污染缓存

**代价是引入了一个新的同步点**：`ProductServiceImpl.update` 里改完库存必须
`stockService.reload(id)`，否则管理员补了货顾客仍看到旧数字。**这个 bug 是测试抓出来的。**

**② 布隆过滤器只覆盖「走 create 接口」创建的商品**

`ProductServiceImpl.create` 会 `bloomFilter.add`，但**直接写库的商品**（数据迁移、
手工 SQL、导入脚本）不在过滤器里，会被**永久判为「不存在」**。三层补救：

- `ProductBloomFilter.rebuild()`：按主键游标分批全量重建
- `POST /api/admin/products/rebuild-bloom`：手工插库后调一次
- `@Scheduled` 每天凌晨 4:17 自动重建一次兜底

**重建必须「建到临时 key 再 RENAME 切换」**，绝不能「先删再建」——
先删的话重建完成前过滤器是空的，那一小段时间里**所有商品都被判为不存在**，比不重建还糟。

```java
redisTemplate.rename(tempKey, KEY);   // 原子切换
```

⚠️ 多实例部署时 `@Scheduled` 会在每个实例上各跑一遍，届时要么加分布式锁、
要么只在指定实例执行。目前是单体，无所谓。

**③ 缓存不参与数据库事务回滚**

`@Transactional` 的测试里，数据库会回滚但**缓存不会** —— 测试 A 写进缓存的分类树
在回滚后仍然存在，测试 B 就会读到「数据库里根本没有」的数据。
生产环境同理：**回滚了事务，别忘了缓存里可能还留着那份数据。**

**④ 限流计数同样跨用例累积，而且基类没被所有测试继承**

限流计数存在 Redis 里，也是全局状态：所有测试都来自同一个 IP，
注册配额 5 次/分钟，跑几个用例就撞墙了。

排查时绕了很久，最后发现真正的原因是：**`AuthControllerTest` 和 `AddressControllerTest`
是 M1 时期写的，压根没继承 `ApiTestBase`**（基类是 M2 才引入的），
所以基类的清理逻辑对它们从来没生效过。

**解法**：把「清限流计数」放进 `customerToken(text)` / `adminToken(text)`
这些**真正会打认证接口的 helper** 里，而不是只依赖 `@BeforeEach` ——
每次要打接口前都清一次，比依赖生命周期回调的时机可靠得多。

> 试过但**没用**的方案：`@ActiveProfiles` + `application-test.yml`、
> `@TestPropertySource` 标在抽象父类上 —— 后者实际表现是**上下文缓存没按预期区分**，
> 同一个类里既有 `开关=true` 又有 `开关=false`。抽象父类上的测试注解不要指望它可靠。

---

### 3.12 商品规格与 SKU

价格和库存的**真相在 SKU 上**，不在商品上。这是本项目里最「重」的一次结构调整 ——
它牵动了所有按 `productId` 建立的东西（库存计数器、详情缓存、购物车唯一键、订单快照）。

**三张表**：

| 表 | 存什么 |
|---|---|
| `product_specs` | 规格定义，如「颜色」 |
| `product_spec_values` | 规格值，如「黑色」 |
| `product_skus` | 规格组合，**每行有独立的价格、库存、图片** |

**`spec_value_ids` 是这套东西的地基**：升序、逗号分隔的规格值 id（如 `"11,12"`），
落成 `UNIQUE KEY uk_product_specs (product_id, spec_value_ids)`。
为什么不用关联表 —— 关联表表达不了「一个 SKU 的规格值集合唯一」，
而组合的唯一性恰恰是这里最需要守住的东西。空串是合法值：它表示无规格商品的
**默认 SKU**，唯一键顺带保证每个商品只有一条。

⚠️ 写入前必须按**数值**排序再去重 —— `"10" < "2"` 是字符串比较的经典坑，
排错了就匹配不上，表现为「前端选了规格但价格不联动」。

**`products.price` / `stock` / `sales` 退化成汇总值**：价格取在售 SKU 的最低价、
库存与销量求和，另加一列 `has_specs` 供列表页显示「¥19.8 起」。
不删它们是为了**列表页分页零改动** —— 否则每次列表查询都要 join SKU 做聚合，配分页会很重。
汇总只在两处更新：管理端保存 SKU 时全量重算（`recalcFromSkus`）、
下单与取消时增量更新（`applyDeducted` / `applyRestored`，用 `GREATEST` 容忍漂移）。
**汇总不参与任何判定** —— 防超卖永远看 SKU 那行的条件更新。

**`products.brand` 是品牌专区的筛选依据**（V27）：品牌不是一个独立表，就是商品上的
`VARCHAR(64)` 列，`idx_products_brand_status(brand, status)` 支撑「按品牌 + 上架状态」查询。
之所以不建 `brands` 表：当前品牌没有额外属性（logo 由后端按品牌名映射对象，
并按 `MINIO_PUBLIC_ENDPOINT` 拼成完整 URL），建表只会多一次 join。分类（多级、可管理）
和品牌（单值、基本不变）的建模诉求不同。
`GET /api/products/brands` 只聚合顾客端可见的商品（上架 + 店铺 ACTIVE），
按数量降序返回；`GET /api/products?brand=xxx` 用**精确匹配**，不再依赖商品名里出现品牌词
（比如 `GC251DNS` 的手册注明是 Lenovo，归到「联想」；`RS-12` 归到「RS PRO」）。

**保存走整组覆盖**（`PUT /api/admin/products/{id}/skus`）：规格值一改，SKU 组合的集合就变了
（加一组「颜色」直接翻倍），逐个 CRUD 表达不了；商户在后台也是一次填完一整张表再提交。

**最容易出事的地方是「库存要保住」**：商户改个价格、给规格值改个名，
不能把 SKU 删了重建 —— 那样库存和销量全归零。做法是**按规范化后的 `spec_value_ids`
匹配到原来那行**，命中就原地更新，只改价格/图片/文本，**绝不动 stock**。

新建的规格值在提交时还没有 id，而 SKU 又要引用它 —— 约定是**用负数当临时 id**，
服务端插入后建立映射把引用一并改写（见 `SkuSaveRequest` 的类注释）。

**已有 SKU 的库存单独走一个接口**（`PUT /api/admin/products/{productId}/skus/{skuId}/stock`）：
整组保存**故意不碰已有行的库存**，否则商户改个价格就把库存冲掉；补货、盘库必须显式调它。
请求带 `expectedStock`（表单打开时看到的库存），服务端用
`UPDATE ... WHERE stock = ?` 做**条件更新** —— 期间被下单/取消改过就返回
400「库存已变化，请刷新后重试」，而不是硬覆盖把并发扣减冲掉（丢更新）。
成功后同样要刷三处：SKU 行、`recalcFromSkus`、`reload(skuId)`，并失效详情缓存。

**每个商品都必须有 SKU**：管理端 `create` 会自动建一条默认 SKU，
`V9__product_sku.sql` 也给存量商品回填过。少了它，详情页会显示总库存 0、
下单永远报「库存不足」—— 看着像库存 bug，其实是数据没铺开。

**缓存与三处库存口径**：详情缓存里存的是 Product（带 SKU 列表），
读出来时把每个 SKU 的库存换成 Redis 里的实时值。SKU 一旦变动，**三个地方要一起刷**：
SKU 行（写库）、商品汇总（`recalcFromSkus`）、Redis 计数器（`reload` / `drop`）——
漏掉任何一个，顾客看到的都是改动前的数字。

### 3.13 收藏与浏览足迹

两张表都是「用户-商品」关系，靠唯一键做幂等：

| 表 | 唯一键 | 语义 |
|---|---|---|
| `user_favorites` | `(user_id, product_id)` | 收藏；重复收藏用 `INSERT IGNORE` 静默忽略 |
| `user_footprints` | `(user_id, product_id)` | 足迹；重复浏览只把 `viewed_at` 更新到当前 |

**列表都是两条 SQL**：先分页查关系表，再按 productId 批量查商品，内存里拼成视图。
不 join、也不按行 N+1。商品下架后记录保留并显示「已下架」；商品被删则显示「商品已不存在」。

**足迹只保留最近 100 条**：`INSERT ... ON DUPLICATE KEY UPDATE viewed_at = NOW(3)` 之后，
只有 `count > 110` 才触发清理（避免每次浏览都全扫该用户的行）。清理 SQL 必须用
**双层派生表**：

```sql
DELETE FROM user_footprints
WHERE user_id = ? AND id NOT IN (
  SELECT id FROM (
    SELECT id FROM user_footprints WHERE user_id = ?
    ORDER BY viewed_at DESC, id DESC LIMIT 100
  ) keep_rows
)
```

原因：MySQL 8 的 `IN (SELECT ... LIMIT)` 报 1235，同表 DELETE 的直接子查询报 1093。
`viewed_at` 用 `DATETIME(3)`，排序再加 `id DESC` 兜底。

**上报时机**：商品详情页 `fetchProduct` 成功后才 `POST /api/footprints/{id}`，
失败静默；未登录不记录。收藏状态走独立的 `GET /api/favorites/{id}/status`，
**不要塞进商品详情缓存** —— 那是用户私有数据，缓存是整个用户共享的。

越权一律按「不存在」处理：收藏/足迹接口只操作 `@AuthenticationPrincipal` 的 userId。

### 3.14 商品评价

评价挂在**订单项**上而不是「用户+商品」：同一个人买两次可以评两次，且只有已完成订单能评。

| 表 | 关键约束 |
|---|---|
| `reviews` | `UNIQUE KEY uk_order_item (order_item_id)`；`idx_product_status (product_id, status, created_at)` |

**提交校验**（`ReviewServiceImpl.create`）：订单项存在 → 订单属于本人（否则 404）→
订单状态 `COMPLETED` → 该订单项未评价。并发时唯一索引是最终防线，捕获
`DuplicateKeyException` 转 400「该商品已评价」，不能让它冒成 500。

**展示**：商品公开评价只查 `status=1`；`GET /api/products/{id}/reviews/summary`
返回 `AVG`、`COUNT` 和 5→1 星分布（SQL 聚合，没有评价时 count=0、平均分 0）。
星级评价可按 `rating=1..5` 筛选；昵称/头像按 userId 批量查用户，避免 N+1；
**不返回 userId**。

**管理端只做显示/隐藏**（`PUT /api/admin/reviews/{id}/visible`），不删除评价。
隐藏后商品详情不显示，但「我的评价」里仍能看到并标记「已隐藏」。

**订单页「已评价」标记**：`OrderItem` 有 `@TableField(exist=false) Boolean reviewed`，
`OrderQueryService` **只注入 `ReviewMapper`**（不注入 `ReviewService`，避免 Service 循环依赖），
在 `pageForCustomer` 里对已完成订单收集本页全部 itemIds、**一次** `IN` 查询后回填；
`view(order)` 同理。非已完成订单不返回该字段（`@JsonInclude(NON_NULL)`）。

### 3.14.1 商品问答：问大家（V30）

**为什么单独建表**：`reviews` 是买家评分评价，受 `order_item_id` 唯一约束且 `rating NOT NULL`；
未购买用户的提问没有订单项，也不应该影响商品平均分。因此新增：

| 表 | 用途 |
|---|---|
| `product_questions` | 商品提问：product_id / user_id / content / answer_count / status |
| `product_answers` | 商品回答：question_id / user_id / content / status |

**权限**：
- 提问：任何登录用户；`POST /api/products/{id}/questions`，5 次/60s/用户
- 回答：必须买过该商品（订单状态 `PAID` / `SHIPPED` / `COMPLETED`）；
  未购买返回 403；10 次/60s/用户
- 阅读：公开，无需登录
- 问答**不进入** `reviews`、评分汇总和评分分布

**接口**：
- `GET /api/products/{id}/questions?page&size&filter=all|unanswered|answered`
- `POST /api/products/{id}/questions`
- `GET /api/products/{id}/questions/{questionId}/answers?page&size`
- `POST /api/products/{id}/questions/{questionId}/answers`

列表按 `answer_count` 支持「待回答 / 已回答」筛选；每条提问带最多 2 条回答预览，
预览回答按 id 倒序，用户信息批量查询；回答数冗余在 `product_questions.answer_count`，
回答成功后在事务内原子递增。

**前端**：`ProductCommunity.vue` 把商品详情原来的评价区改成两个 Tab：
`商品评价`（评分概览、5→1 星分布、星级筛选、评价列表、加载更多）和
`问大家`（提问输入、待回答/已回答筛选、回答预览、回答弹窗）。
未登录用户只能阅读；未购买用户可提问，回答输入会被后端拒绝。

**本版未做**：评价/提问晒图、商家回复、点赞、举报、管理端问答审核入口；
`status` 字段已为后续隐藏/审核预留。

### 3.15 优惠券与订单抵扣

**两张表**：

| 表 | 关键点 |
|---|---|
| `coupons` | 券模板：满减金额、发放总量 / 已领数、有效期、启停 |
| `user_coupons` | 用户券：领取时**快照**名称/门槛/减免/有效期；`uk_user_coupon` 每人每券一张；`uk_used_order` 一张订单最多一张券 |

**领取是幂等的，但计数必须条件更新**：

1. 预检模板存在、启用、未领完（只用于提示）
2. `INSERT user_coupons` 快照条款；`DuplicateKeyException` → 400「该优惠券已领取」
3. `UPDATE coupons SET claimed_count = claimed_count + 1
   WHERE id = ? AND claimed_count < total_count AND 有效期内`
4. 第 3 步 0 行 → 抛 400，事务回滚第 2 步

整个方法 `@Transactional`，中间不能吞异常。`total_count` 必须 `NOT NULL`。

**我的券状态**：DB 存 `UNUSED/USED/EXPIRED`；未使用但已过期的券在
**查询 SQL 里**用 `CASE WHEN valid_to < NOW() THEN 'EXPIRED' ELSE status END`
计算展示状态，筛选也走 SQL。不用 JVM 的 `now()`（见 HANDOFF §5.14 时区教训）。

**下单抵扣**（`OrderCreationService.doCreate`）：

1. `CreateOrderRequest.couponId` 是**用户券 id**，不是模板 id
2. 校验券属于本人、`UNUSED`、`threshold_amount <= 商品总额`；别人的券一律 404
3. `discount = min(券减免, 商品总额)`；`payable = 商品总额 - discount`
4. 订单写 `original_amount` / `discount_amount` / `user_coupon_id` / `coupon_name` 快照；
   `total_amount` 继续表示**实付**
5. 订单插入后条件更新券：
   ```sql
   UPDATE user_coupons SET status='USED', used_order_id=?, used_at=NOW()
   WHERE id=? AND user_id=? AND status='UNUSED'
     AND valid_from <= NOW() AND valid_to >= NOW()
   ```
   0 行 → 抛 400，事务回滚订单与库存；Redis 预扣由 `doCreate` 的 catch 回补

**退券**：抽成 `restoreCoupon(order)`，在 `cancel`、`approveRefund`、
**`cancelExpired`（逐单循环里）** 三处调用：

```sql
UPDATE user_coupons
SET status = IF(valid_to >= NOW(), 'UNUSED', 'EXPIRED'),
    used_order_id = NULL, used_at = NULL
WHERE used_order_id = ? AND status = 'USED'
```

未过期恢复可用、已过期置 EXPIRED；`WHERE ... status='USED'` 保证幂等。
方法内部 catch 并打日志，**退券失败不阻断取消/退款** —— 订单状态不能卡住。

**历史订单只读订单快照**：展示优惠用 `orders.coupon_name` / `discount_amount`，
**不要 join `user_coupons`** —— 券退回后会被新订单复用，旧订单指向的那条记录已经变了。

**权限**：`SecurityConfig` 只精确放行 `GET /api/coupons`（领券中心匿名可看）；
不能写 `/api/coupons/**`，否则 `/api/coupons/mine` 会变成匿名可访问。
管理端模板**不提供删除**，停用即可；停用只阻止新领取，已领的券仍按快照可用。

### 3.16 多商户：店铺、归属与按店拆单

**角色与默认商户**：`CUSTOMER` / `MERCHANT` / `ADMIN`。
`merchants` 表的 **id=1「平台自营」** 承接改造前的全部存量数据，`owner_user_id = NULL`，
只能由平台管理员管理，不允许审核、禁用或转让。

**入驻流程**：顾客 `POST /api/merchant-apply` → `PENDING` → 平台 `approve` 变 `ACTIVE`
并写入 `users.role=MERCHANT` / `users.merchant_id`；驳回可改资料重新提交；
平台可禁用/启用。审核用条件更新 `WHERE status='PENDING'`，防并发重复审核。
入驻页的 Logo 用 `POST /api/merchant-apply/logo` 上传（申请人尚无商家角色，
不能复用 `/api/merchant/files/upload`）；店铺资料页则走商家上传接口。
提交成功（含驳回后重提）后前端 `router.replace('/')` 回主页，刷新仍停在主页；
审核进度可再从用户面板的「商家入驻」进入查看。

**授权以数据库为准**：`JwtAuthenticationFilter` 只从 JWT 取 userId，
再用 `AuthIdentityResolver` 查用户 + 店铺快照（60 秒 Redis 缓存，变更时 evict）。
店铺不是 `ACTIVE` 时有效角色降为 CUSTOMER，**旧 token 立即失去商家权限**。
`merchantId` 永远由服务端身份推导，请求体里的 merchantId 一律不信任。

**商品归属**：`products.merchant_id`。顾客列表/详情只展示 `merchants.status='ACTIVE'`
的商品；详情命中缓存后仍要**在缓存外再查一次店铺状态**，否则禁用店铺后旧缓存还能访问。
商家接口 `/api/merchant/products/**`（含 SKU / 库存 / 上传）逐项校验商品归属，越权 404；
平台 `/api/admin/products` 可全量查看并按店铺筛选。分类仍由平台统一维护。

**发货地址**：V23 给 `merchants` 加 `ship_*` 字段，商家 / 平台自营各自设置；
虚拟物流起点优先取商家坐标，见 §3.22。

**购物车与店铺页**：`cart_items` **不存 merchant_id**，由商品派生，避免归属漂移；
`CartItemView` 带 merchantId/merchantName/merchantActive，前端按店分组。
公开店铺 `GET /api/shops/{id}` 只返回 ACTIVE 店铺；`/shop/:id` 展示店铺商品。

**按店拆单**：`orders.merchant_id` 是订单归属；`order_items` 不冗余 merchant（一单只属于一店）。
`CreateOrderRequest.coupons` 是 `[{merchantId, userCouponId}]`：

1. 后端按 `product.merchant_id` 分组、校验商品/规格/店铺
2. **先预校验所有券再动库存**：每组最多一张、同一张券全局去重（平台券只能给一个子订单）、
   店铺券必须匹配本店、门槛按该组商品总额
3. 按 skuId 排序预扣库存，逐组插订单、条件 markUsed 券、插明细
4. 清一次购物车勾选行，返回 `CheckoutView{orders:[...]}`（一个商家一单）

**前端提交**：结算页每个店铺分组最多选一张券，`buildCouponSelections` 只把**真正选中**
的组放进 `coupons`；未选 / 清空的组不提交。⚠️ el-select `clearable` 清空时写的是
`undefined` 而不是 `null`，判断要用 `!= null`，否则序列化会丢掉 `userCouponId`，
后端 `@NotNull` 报「优惠券不能为空」（见 HANDOFF §5.46）。

**事务回补**：整个拆单在一个 `@Transactional` 里。Redis 预扣与提交令牌归还除了业务 catch，
还通过 `common/TransactionCallbacks.afterRollback` 挂事务回滚回调（内部即
`TransactionSynchronization.afterCompletion`，提交后执行的场景用同名类的 `afterCommit`）
—— 提交阶段失败也能回补；用 `AtomicBoolean` 防止业务 catch 与事务回调重复回补。每个子订单独立支付、
取消、确认收货、退款；`payments.uk_order_id` 因此不用改。

**商家订单**：`/api/merchant/orders/**` 的列表/详情/发货/退款审核全部按 token merchantId 过滤，
别家订单一律 404。平台 `/api/admin/orders` 保留全平台监管，并支持按商户筛选。
**发货权限（D25）**：管理端只为**平台自营店（merchant_id=1）**代发货；第三方店铺订单在
`AdminOrderController.ship` 处直接 403「第三方店铺订单由商家自行发货」，前端管理端订单页/
详情抽屉也只对自营店订单显示「发货」按钮。平台对第三方的退款/售后介入仍保留。
订单响应里的 `merchantName` 是批量查店铺名回填的，列表不会 N+1。

**优惠券归属**：`coupons.merchant_id` 为 NULL 是平台券，非空是店铺券；
`user_coupons` 领取时快照 merchantId。平台券可指定给任意一个子订单，店铺券只能用于本店。
领券中心展示两类券并标注店铺；店铺券只在店铺 ACTIVE 时可领。
券一旦有领取记录，归属/金额/有效期不可再改（模板名称与启停仍可改）。

**评价归属**：`reviews.merchant_id` 下单时从 `orders.merchant_id` 快照；
商家 `/api/merchant/reviews` 只看/只隐藏本店评价，平台可全量并按商户筛选。

**迁移（V16–V18）**：V16 建 `merchants` + 默认商户 + `users.merchant_id`；
V17 给 `products` / `orders` / `reviews` 加 `merchant_id`（存量回填 1）；
V18 给 `coupons` / `user_coupons` 加可空 `merchant_id`（存量券保持平台券）。
V23 给 `merchants` 加发货地址字段（详见 §3.22）。

### 3.17 在线聊天与私信留言（V19）

**会话模型**：一店 × 一客只有一条会话（`conversations.uk_customer_merchant`）。
`last_message_id IS NULL` 的空会话不进列表。消息只追加，`messages.sender_type`
为 `CUSTOMER` / `MERCHANT`；`AGENT` 用于买小购代发的平台客服消息（如催退款）。

**权限**：顾客侧任意已登录非 ADMIN（商家账号也可作为顾客联系别家店）；
商家侧 `/api/merchant/chat/**` 必须有 MERCHANT 角色。会话参与者按
`customer_user_id` / `merchant_id` 判定，跨租户一律 404；**不提供商家创建会话的接口**，
从协议层保证商家不能主动私信。管理员不能使用顾客侧聊天接口，但可以通过
`/api/admin/chat/**` 以商家身份处理**平台自营店（merchant_id=1）**的会话。

**平台自营店**：`owner_user_id` 为 NULL，商家侧消息由**全部管理员共同接收**。
`merchantRecipients` 对普通店铺返回店主，对平台自营店返回所有正常状态的管理员；
SSE 推送、已读回执、在线状态（管理员连接即视为平台自营店在线）都走这一规则。
管理员接口只能访问 merchant_id=1 的会话，普通商家会话一律 404。

**未读与已读**：会话表冗余 `customer_unread` / `merchant_unread` 和双方
`last_read_message_id`。发消息时：

1. 插入消息；
2. `last_message_*` 只在**更大消息 id** 时覆盖（防并发旧消息倒灌）；
3. 原子累加对端未读。

已读时先把指针 `GREATEST` 只前进，再 `COUNT` 重算未读 —— **不能直接置 0**，
否则和并发到达的新消息竞争会丢未读。SSE `message` 事件与已读接口返回的
`unread` 都是**该身份的全局未读总数**，前端直接用于顶栏/菜单角标。

**卡片**：发送请求只传 `productId` / `orderId`，服务端查库校验归属后生成 JSON 快照存
`messages.card_data`；商品改价、订单改状态都不影响历史消息。图片只接受本系统 MinIO
`chat/` 前缀 URL，外链直接 400。文本 trim 后非空、≤2000 字。
卡片快照由 `ChatCardProvider` 接口构建：接口在 `service` 包，实现在
`service.impl.ChatCardProviderImpl`；订单支付 / 发货流通知客服时传共享 DTO
`ChatOrderNotice`（`dto` 包），`ChatServiceImpl` 只依赖接口，订单 Mapper 不暴露给客服域。

**SSE**：

- EventSource 不能带 Authorization：`POST /api/chat/stream-ticket` 用 JWT 换
  **60 秒一次性票据**（Redis key `its-my-go:chat:ticket:{uuid}`，带 TTL）；
  `GET /api/chat/stream?ticket=` 用 `getAndDelete` 消费。SecurityConfig 只精确放行
  这一条 GET，其余 `/api/chat/**` 仍需登录。
- `ChatStreamRegistry` 是**单实例内存注册表**：按 userId 存连接，按 merchantId 统计
  在线商家；每条连接独立加锁发送，发送/心跳失败立即摘除。Redis 不缓存消息。
- 事件：`connected` / `message` / `read` / `presence`；`@Scheduled` 每 25 秒发心跳注释。
- 推送注册在 `TransactionSynchronization.afterCommit`，事务回滚不推送；推送失败不回滚消息，
  客户端重连后用 `afterId` 补齐。
- **前端连接策略（2026-11-07 根治多标签“网络异常”）**：SSE **只在聊天页可见时**由
  `ChatCenter` 挂载打开，离开聊天页或标签隐藏即断开（`chatStore.connect()/release()` +
  `visibilitychange`，断线指数退避重连））；未读角标改由 `badge` store 维护：
  每 30s 聚合轮询 `/api/badges`，另每 10s 轻量轮询 `/api/chat/unread-count`；
  `visibilitychange` 变可见 / 窗口 `focus` 时立即补刷新，避免「消息页有未读、主页角标不动」。
  **不再全局常驻 SSE**。
  原因：浏览器对同源 HTTP/1.1 只有 6 个并发连接，每个标签一条常驻 SSE 会在多开时把连接池
  占满，普通接口排队超时后提示「网络异常」。现在即使开 6+ 标签，也只有聊天页可见的那一个
  会占 SSE 连接。
- 多实例部署需要 Redis Pub/Sub 或粘性会话，本期单机，明确不做。

**入口行为**：从商品/店铺/订单页发起会话；只有**新建会话**时自动附一张卡片，
重复点「联系卖家」不会重复发。所有入口都要登录，未登录先跳
`/login?redirect=当前页`。平台自营店同样显示入口，由管理员在后台回复；
管理员自己浏览商城时不显示联系卖家按钮。

**迁移（V19）**：建 `conversations` 与 `messages`；会话表带唯一键
`uk_customer_merchant`、双方未读/已读指针；消息表索引 `(conversation_id, id)`。

### 3.18 客服智能体「买小购」接入（M6，V20）

**拓扑**：`浏览器 → Java（/api/agent/**）→ gRPC 8003 → rag_helper Agent 服务`。
浏览器只跟 Java 说话；agent 只在内网、只允许 Java 调用。
契约权威在 `rag_helper/proto/agent.proto`，本仓库的 `itsmygo-app/src/main/proto/agent.proto`
是原样镜像，**不能单方面修改**。

**Maven/protobuf**：原生 `grpc-java 1.68.2` + `protobuf 3.25.5`，用
`protobuf-maven-plugin` 在 `itsmygo-app` 模块生成 `agent.v1.*`。**Boot 4 的依赖管理会把部分 grpc 模块
拉到 1.83.1**，与 netty 1.68.2 混用会在运行时抛 `NoSuchMethodError`（表现为
`INTERNAL Panic! This is a bug!`），所以子 POM 里用 `grpc-bom` 显式锁死整套版本。

**传输**：`POST /api/agent/converse` 返回 `SseEmitter`（`text/event-stream`），
前端用 `fetch` + `ReadableStream` 消费。这里不用 EventSource：
每次 Converse 的事件流只属于本次调用，POST 又能直接带 Authorization，
不需要聊天系统那套全局 SSE 连接 + 票据。

**会话归属（双侧安全边界）**：
- **agent 侧**：`chat_message` 每条消息带 `user_id` / `tenant_id`；`chat_session`
  （`session_id` 唯一）记录会话 owner。Converse / Stop / GetHistory 先
  `ensure_session_owner`，owner 冲突返回 PERMISSION_DENIED；ListSessions、GetHistory
  都按 `x-user-id` 过滤；老消息没有 user_id 时，首次认领会补齐。
- **Java 侧**：`agent_sessions(user_id, session_id)`（V20）继续记录归属。
  新会话由 Java 生成 UUID 先落库，再调 Converse；Stop / History / 带 sessionId 的
  Converse 先校验 `session_id + user_id`，越权统一 404。
- `GET /api/agent/sessions` 调 agent 的 ListSessions（已按用户过滤），**再用 Java 归属表
  过滤一次**，双保险；前端据此展示历史会话、支持跨设备续聊。
- 历史里的执行流：`HistoryMessage` 增加 `repeated Trace trace = 5`（proto 加字段，
  向后兼容），agent 从 `chat_message.trace` 读回，Java 映射成 `traces[]`，
  前端折叠成一行、展开看全流程。

**gRPC 客户端**（`AgentGrpcClient`）：
- `NettyChannelBuilder` 明文内网，keepAlive 300s / timeout 20s / withoutCalls(false)
- 每次调用新建 metadata：`authorization: Bearer <服务端密钥>` + `x-user-id`
  （x-user-id 来自 JWT 的 `CurrentUser.id()`，不接受客户端传值）
- Converse deadline 默认 240s；Stop/GetHistory 15s；**不开启自动重试**
- 密钥来自 `.env` 的 `AGENT_GRPC_KEY`，缺失时应用照常启动、调用时返回明确错误

**SSE 事件**：`start / trace / delta / usage / final / error / done`。
`trace` 是统一执行流（`kind/agent/detail`），前端渲染成灰色小字；
`final` 带 `answer/images/webOnly`；`usage` 可能出现在 final 之后，
所以**收到 final 后继续读到 EOF**，最后补 `done{reason}` 再 complete。
每 20 秒发一次 SSE comment 心跳，SseEmitter 发送加锁。

**停止与取消**：`CancellableContext.cancel` 只能断 HTTP/2 流，Python worker
阻塞在队列上不会自动停；客户端断开 / 超时 / 用户点停止时，必须用
`run_id` 调 gRPC `Stop`（best-effort，可能返回 false）。
前端把流式生命周期放在应用级 `stores/agentChat.ts`，页面卸载 / 路由切换**不主动断流**，
只有用户点「停止」、登出 `reset()` 或关闭 / 刷新页面（浏览器断开 SSE）才会触发取消。

**线程池**：每条流独占线程（core 8 / max 32 / SynchronousQueue / AbortPolicy），
满了直接返回 429「客服繁忙」；Stop 与心跳放独立小池，避免被长流拖住。

**异步分派**：SseEmitter 完成时会走 ASYNC dispatch，SecurityConfig 必须放行
`DispatcherType.ASYNC/ERROR`，否则原始请求已鉴权、收尾时却被 403
（报错 `response is already committed`）。客户端断连时 Tomcat 渲染错误页用的是
**INCLUDE 分派**，`dispatcherTypeMatchers` 不覆盖它，还要显式
`.requestMatchers("/error").permitAll()`；否则错误页本身会被鉴权拦下，
响应已提交又无法回写 403，日志刷「Unable to handle the Spring Security Exception
because the response is already committed」。

**错误映射**：`UNAVAILABLE → AGENT_UNAVAILABLE`、`DEADLINE_EXCEEDED → AGENT_TIMEOUT`、
`UNAUTHENTICATED/PERMISSION_DENIED → AGENT_AUTH_FAILED`、
`RESOURCE_EXHAUSTED → AGENT_BUSY`、其它 → `AGENT_ERROR`。
Python 的 ErrorEvent 只给用户通用文案，原始 message 记日志。

**迁移（V20）**：建 `agent_sessions`；唯一键 `session_id`，索引 `user_id`。

### 3.19 订单查询工具回调（M7，2026-10-21）

**拓扑补了一条边**：`agent（rag_helper）→ Java /internal/agent/**`。
方向与 M6 相反，但仍然是内网、仍然不让浏览器参与：

```
浏览器 → Java（/api/agent/**）→ gRPC 8003 → agent
                                  ↑
          Java /internal/agent/orders/query ← agent 的 order-service 工具
```

**为什么是 agent 回调 Java，而不是把订单预注入请求**：下单草稿、退款申请这类
后续能力需要同步校验库存 / 地址 / 券；预注入只能给快照，给不了实时校验。
选型对比见 HANDOFF §6 的 2026-10-21 记录。

**票据（每次 Converse 一张）**：
- `AgentToolTicketStore.issue(userId, sessionId)` 写 Redis
  `its-my-go:agent:tool-ticket:{uuid}`，TTL 10 分钟（硬约束：共用 Redis 的 key 必须带 TTL）
- `AgentGrpcClient` 把它放进 gRPC metadata `x-agent-tool-ticket`；**proto 不变**
- Python 的 gRPC 层读出后经 `run_main_agent(tool_ticket=...)` 放进 ContextVar；
  order-service 工具回调 Java 时带回 `X-Agent-Ticket`
- Java 只认票据里的 userId —— **模型不参与身份**，prompt injection 也传不了别人的 id

**接口**：`POST /internal/agent/orders/query`，`SecurityConfig` 放行
`/internal/agent/**`，鉴权完全由票据承担。请求体：
`{orderNo?, status?, limit?}`；`limit` 上限 10，默认 5。
返回 `Result<List<AgentOrderView>>`，**刻意不含收货人 / 电话 / 地址**，
只给订单号、状态、店铺、金额、物流单号、时间和商品行。

**归属**：`OrderQueryService.findForAgent` 按 `orderNo + userId` 或
`userId + status` 查；别人的订单返回空列表，不泄露存在性。

**Python 工具**：`query_orders(order_no="", status="", limit=5)` 用 httpx 调 Java；
没有票据时直接返回「当前会话没有订单查询权限」，不发请求；HTTP 失败 / 401 / 业务错误
都降级成可读提示，**不抛异常**（工具抛错会打断整轮对话）。

**验证**：Java 新增 `AgentToolControllerTest` 4 条 + `AgentControllerTest`
票据下发 1 条，全量 194 条全绿；rag_helper 回归 51/51（新增「订单查询：票据与格式化」）；
浏览器实测「我的订单现在都到哪一步了」→ 执行流出现 delegate order-service →
tool query_orders → final 输出 5 笔真实订单。

### 3.20 智能下单与退款申请的动作层（M9/M10，V21）

**为什么不能直接执行**：下单、退款是有真实后果的写操作。agent 只负责
「准备草稿」，用户必须在聊天卡片里确认，Java 才按服务端快照执行。
这与 rag_helper 的三条业务红线一致（见 `rag_helper/docs/architecture.md` §6）：
LLM 不直接写业务库、风控不用 LLM、高危动作人工确认 + 审计。

**表 `agent_actions`（V21）**：`action_no`（对外 UUID）、`user_id`、`session_id`、
`target_id`（退款存订单 id）、`type`、`status`、`payload_json`（执行快照）、
`summary_json`（卡片展示）、`result_json`、`error_message`、`expires_at`、
`confirmed_at`、`executed_at`。状态机：`PENDING_CONFIRM → EXECUTING →
SUCCEEDED / FAILED`，另有 `CANCELLED` / `EXPIRED`。

**准备（agent 调内部接口）**：
- `POST /internal/agent/actions/order`：校验地址归属、商品上架、SKU 归属、库存；
  金额由 Java 计算（**智能下单暂不支持优惠券**）；签发一次性提交令牌并存入
  Redis `its-my-go:agent:action-token:{actionNo}`（TTL = 卡片有效期）；落
  PENDING_CONFIRM 快照。
- `POST /internal/agent/actions/refund`：按订单号 + userId 查订单，校验
  `OrderStatus.refundable()`；同一订单已有未过期草稿时直接返回那一张（幂等）；
  `target_id` 存订单 id。

**确认（浏览器调）**：
- `POST /api/agent/actions/{actionNo}/reprepare`：已取消/已过期的下单草稿复用原 snapshot
  重新 prepare 出新的待确认草稿；
- `PUT /api/agent/actions/{actionNo}/order-draft`：待确认下单草稿可改地址/规格/数量，
  复用 `buildOrderDraft` 重新校验与计价，只更新 payload/summary，actionNo 不变；
- `POST /api/agent/actions/{actionNo}/confirm`，只收 actionNo，**不收业务参数**。
- `startExecution` 用条件更新把 `PENDING_CONFIRM → EXECUTING`，双击只有一个成功。
- 下单：从 Redis 取走提交令牌，重建 `CreateOrderRequest`，调
  `OrderService.create`（库存 / 状态机 / 拆单全部复用现有逻辑）。
- 退款：解析快照里的 orderId，调 `OrderService.applyRefund`。
- 成功写 `result_json`；业务失败写 `FAILED + error_message`；过期直接 `EXPIRED`；
  卡在 EXECUTING 超过 5 分钟视为执行中断，标记 FAILED 让用户重来。
- **下单成功后补一条买小购回复**：Java 用 gRPC 内部事件 `order-confirmed`
  把订单摘要（订单号 / 应付金额）带给 agent，agent 写入一条 assistant 历史；
  消息**不写「当前待支付」等易变状态**，避免支付后历史消息仍显示待支付；
  前端收到确认结果后刷新历史显示「下单成功…」。通知失败只记 warn，
  **不影响订单创建**，动作卡片仍会展示订单与「去支付」入口。
- `cancel` 只能取消 PENDING_CONFIRM；`GET /api/agent/actions?sessionId=` 返回
  该会话的动作，前端刷新后靠它恢复卡片。

**前端**：`AgentActionCard.vue` 渲染订单 / 退款两类卡片；`AgentChatPanel.vue`
在 `done` 和加载历史时拉取动作列表，确认 / 取消后就地更新；`visibilitychange`
时也会重新拉一次。卡片由 Java 数据驱动，不依赖模型在回复里写什么。
订单卡「修改」会并行拉取草稿内商品的详情（`fetchProduct`），多 SKU 商品在商品名下方
渲染规格下拉（文案 + 价格 + 库存，缺货禁选）；保存时 `items[].skuId` 使用当前选中值，
服务端重新计价后卡片展示新规格与总价。
`CREATE_ORDER` 确认成功、以及催办成功 / 失败后会重新拉一次历史，
把 agent 写入的确认回复显示出来。

前端只展示**还需要用户关注**的卡片：待确认 / 执行中 / 失败；已取消、已过期、
已完成默认隐藏。唯一例外是下单成功但订单仍 `PENDING_PAYMENT` —— 保留卡片给
「去支付」入口，支付完成后再消失；退款成功则直接隐藏。

**卡片状态是活的**：`result_json` 只存执行时的快照；`GET /api/agent/actions`
在返回前按 `orders` 当前状态覆盖 `result.orders[].status / statusLabel`
（退款动作覆盖 `result.status`）。前端按状态改标题、只在 `PENDING_PAYMENT`
时显示「去支付」。用户支付 / 商家发货 / 退款后回到聊天，卡片不会停在旧状态。

**安全性质**：
- userId：agent 侧来自票据，浏览器侧来自 JWT；确认接口没有 userId 参数
- 参数：全部来自服务端快照，客户端只传 actionNo
- 数据：订单查询不含 PII；地址只返回当前用户自己的
- 频控：confirm / cancel 10 次/分钟/用户；总开关 `itsmygo.agent.actions.enabled`
- 审计：每次状态流转都落在 `agent_actions`

**测试**：`AgentActionControllerTest` 6 条（下单一次、越权、他人地址、过期、
退款、无票据），全量 200 条；rag_helper 回归 52/52；浏览器实测三张卡片渲染、
确认下单后生成新订单并出现「去支付」。

### 3.20.1 下单草稿改规格与旧草稿替换（2026-11-09）

**问题**：多规格商品首次 prepare 的卡片只显示地址与数量编辑，用户想换规格只能让 agent
重新 prepare；agent 确实会生成新草稿，但旧草稿仍是 `PENDING_CONFIRM`，聊天区按 FIFO
只显示最早一张，用户看到的是旧规格。

**前端（改规格）**：
- `AgentActionCard.startEdit()` 并行 `fetchAddresses()` 与草稿内各 `productId` 的
  `fetchProduct(id)`，结果缓存到 `productCache`；
- 商品名下方按 `sku.status === 1` 渲染 `el-select`，选项文案为
  `规格文案 · ¥价格`，`stock < 1` 禁选；只有 1 个 SKU 不渲染下拉；
- `editSkuIds` 以原 `productId-skuId` 为 key，`saveEdit()` 用选中的 skuId 重建
  `items`，仍走 `PUT /order-draft`；服务端 `buildOrderDraft` 重新校验库存/上下架并重算
  单价、小计、总价，actionNo 不变。

**后端（自动替换）**：
- `AgentActionServiceImpl.prepareOrder` 先按同用户 + 同 session 查询全部未过期
  `PENDING_CONFIRM / CREATE_ORDER` 草稿；
- 若 payload 完全一致，仍直接返回已有卡片（幂等）；
- 否则先 `casStatus(..., PENDING_CONFIRM, CANCELLED)` 作废这些旧草稿，再插入新草稿；
  方法加 `@Transactional`，`reprepareOrder` 同样加事务，避免“旧卡已取消、新卡没落库”；
- 前端 `AgentChatPanel.visibleActions` 本来就会过滤掉 `CANCELLED`，因此聊天区只剩新卡。

**测试**：`AgentActionControllerTest#canChangeDraftSkuBeforeConfirm` 验证 PUT 换 SKU
后 summary 的 skuId/规格/总价变化，确认下单按新 SKU 扣库存；
`#newOrderDraftCancelsPreviousPendingDraft` 验证新 prepare 后旧动作 DB 状态为
`CANCELLED`、列表只多出新卡（API 仍返回历史已取消动作，供卡片历史展示）。

### 3.21 AI 导购、商品搜索与商品卡（M11–M13，2026-10-21）

**拓扑**：主 agent 新增 `product-guide` 子 agent（rag_helper），与
`product-kb`（产品手册）、`order-service`（订单 / 下单 / 退款）分工：

- 想买 / 推荐 / 预算 / 用途 → `product-guide`
- 怎么用 / 参数 → `product-kb`
- 订单 / 退款 / 已选定商品下单 → `order-service`

> 注册名是 `order-service`（原 `order-query`）；rag_helper 的 Python 包为
> `order_service_agent`，工具文件为 `order_service.py`，改名不影响对接协议。

**商品目录接口**（内部，`X-Agent-Ticket`）：

- `POST /internal/agent/catalog/products`：
  `keyword / categoryId / priceMin / priceMax / sort / limit`；
  `sort = recommend`（有货优先，销量 / 评分降序）/ `sales` / `price_asc` /
  `price_desc` / `newest`
- `GET /internal/agent/catalog/all?limit=100`：语义索引全量（在售 + ACTIVE 店铺）
- `GET /internal/agent/catalog/categories`：分类树

`AgentProductView` 带 `price / totalStock / sales / rating / reviewCount /
merchantName / categoryName / skus`；评价用 `ReviewMapper.statsByProductIds`
批量回填，避免 N+1。商品量小，推荐排序在内存里做；**不做 text2sql** ——
模型只选筛选参数，不写 SQL。

**语义检索（M13）**：rag_helper 的 `semantic_index` 拉取全量商品，用既有
DashScope embedding 生成向量，内存余弦排序；缓存 TTL 300 秒。关键词结果少于 2 条
时自动语义回退；embedding 失败只走关键词，不阻断对话。量大了再迁移 Milvus /
搜索引擎。

**商品卡（M12）**：`FinalEvent.products` / `HistoryMessage.products`（proto 加字段，
向后兼容）；前端 `AgentProductCard.vue` 渲染图片 / 价格 / 库存 / 销量 / 店铺，
「查看详情」跳 `/product/{id}`，「让买小购下单」把商品名与规格带回对话。
主 agent 收尾时按最终回复里的 `/product/{id}` 或精确商品名**裁商品卡**，
避免把中间搜索的无关候选全挂上去；历史同样持久化。

**测试**：Java 202 条（新增 `AgentCatalogToolTest` 2 条）；rag_helper 回归 **56/56**
（新增导购工具、语义索引、商品卡往返、商品卡对账）；浏览器实测语义问题
「能做名片烫金的设备，预算 3000」→ 推荐 HAK 180，商品卡与历史各 1 张。

### 3.22 虚拟物流与发货地址（M7.5/M7.6，V22/V23）

**目标**：发货后生成一张虚拟运单，物流状态按时间推进；**预计送达时间 = 最终送达时间**，
到点状态必为 `DELIVERED`，`delivered_at` 写 `eta`。快递公司 / 快递员 / 运单号都是虚拟数据。

**表 `shipments`（V22）**：`order_id` 唯一、`tracking_no`、`carrier`、`courier_name`、
`courier_phone`、`origin_name/lng/lat`、`status`、`shipped_at`、`eta`、`delivered_at`。

- 发货（`OrderShipService.doShip`）后 `ShipmentService.createForOrder` 生成运单；
- 快递公司 / 快递员从固定池按 orderId 取；
- 发货仓优先用商家的发货坐标（V23）：有坐标时 `origin_name = <店铺名>发货仓`，
  没有坐标时回退固定转运中心池；
- `eta = shippedAt + itsmygo.logistics.delivery-minutes`（默认 120 分钟；
  本地演示可设 `LOGISTICS_DELIVERY_MINUTES=2` 看完整轨迹）；
- 老订单（V22 之前已发货）在首次查询物流时按 `shipped_at` 懒生成运单。

**状态推进**（读取时计算，无需定时任务）：

- 已揽收 → 运输中（25% 时长）→ 派送中（80% 时长）→ 已送达（100%）；
- 阶段用**秒**计算，避免 2 分钟演示被按分钟取整；
- `LogisticsView.progress` 0–100，给前端地图插值快递员位置；
- 退款通过后 `cancelForOrder` 把未送达的运单置为 `CANCELLED`。

**商家 / 平台发货地址（M7.6，V23）**

- `merchants` 增加 `ship_province / ship_city / ship_district / ship_address /
  ship_lng / ship_lat`；
- 商家在「商家后台 → 店铺资料 → 发货地址」设置自己的地址；平台在
  「管理后台 → 商户管理 → 发货地址」代设，**平台自营（id=1）也走同一入口**；
- 经纬度必须成对；只填地址文字也能保存，但发货仍回退虚拟转运中心；
- 公开店铺接口 `GET /api/shops/{id}` 复用 `MerchantView`，返回前把 `ship_*`
  脱敏为空 / `null`，避免把商家仓库位置公开；商家自己与平台后台可见真实值；
- `createForOrder` 读订单所属商户：有坐标 → `origin_name = <店铺名>发货仓`，
  `origin_lng/lat` 用商家坐标；无坐标 → 原固定池（杭州 / 上海 / 深圳，按 orderId 取）；
- 已有运单不回填历史起点 —— 地址只影响**之后**新生成的运单。

**接口**：`GET /api/orders/{id}/logistics`（登录 + 订单归属；未发货返回 `data:null`）；
`PUT /api/merchant/ship-address`（商家自己）；`PUT /api/admin/merchants/{id}/ship-address`
（平台代设，含平台自营）。
`LogisticsView` 含运单 / 快递员 / 状态 / eta / 进度 / 发货仓坐标 / 收货地址 / 四段 timeline。
收货地址只给订单详情页画地图，**不进入 agent 上下文**。

**agent**：`AgentOrderView` 增加 `logistics` 摘要（status / statusLabel / eta / carrier /
courierName / progress），Python order-service 工具在订单文本里输出
「物流：运输中，预计 … 送达（买够速运 / 王师傅）」。

**前端**：订单详情页新增「物流状态」区块：

- `LogisticsPanel.vue`：状态、ETA、快递员、运单号、四段时间线；
- `LogisticsMap.vue`：腾讯地图 JS API GL（`TMap.Map` / `MultiPolyline` / `MultiMarker`）
  画发货仓→收货地址的平滑曲线，按 `progress` 插值快递员位置；
  浏览器端用 `TMap.service.Geocoder` 解析收货地址，失败时按城市中心兜底；
- `utils/tencentMap.ts`：物流地图与发货地址弹窗共用的加载器 / 地理编码；
  **加载脚本必须带 `libraries=service`**，否则 `TMap.service` 不存在，
  Geocoder 会报「不可用」；
- `ShipAddressDialog.vue`：省市区级联 + 详细地址 + 「解析坐标」；
  商家资料页与管理端商户列表共用，平台自营行同样有入口；
  修改地址后未重新解析时，保存会自动清空旧坐标，避免物流起点仍指向旧地址；
- 腾讯 Key 放仓库根目录 `.env` 的 `VITE_TMAP_KEY`；Vite 通过 `envDir` 读取根目录，
  只暴露 `VITE_` 前缀；未配置时显示配置提示，时间线仍可用；
- 发货后每 30 秒刷新一次，送达 / 取消后停止轮询。

**验证**：Java 207 条全绿（新增 `OrderLogisticsControllerTest` 2 条：
平台自营地址成为物流起点、商家自设 / 清空地址与顾客越权）；
浏览器实测管理员平台自营与商家资料页两个入口：保存、回显、未定位提示、
已定位坐标展示；未改地址直接保存时坐标保留。
验证当天腾讯 Key 的 Geocoder 日报额度用尽（status 121），
因此坐标解析走的是失败提示 + 虚拟仓兜底；「有坐标」的起点分支由后端测试覆盖。

**边界**：这是**确定性模拟**，不接承运商 API；真实项目要接快递100 / 快递鸟回调，
并用承运商轨迹覆盖模拟状态。

### 3.23 催发货动作（M8，2026-10-22；2026-12-06 改为免确认）

**目标**：用户在聊天里说「帮我催一下发货」，order-service 先校验订单处于待发货
（`PAID`，已支付未发货）；Java 在 prepare 内**直接给商家写平台通知**，动作落 `SUCCEEDED`，
不再生成确认卡片，也不再触发 agent 内部事件。

- `AgentActionType.URGE_SHIPMENT`；`prepareUrgeShipment` 校验后调用 `prepareAndSend`：
  Redis 锁 `its-my-go:agent:urge-prepare:URGE_SHIPMENT:{userId}:{orderId}`（30 秒 TTL），
  防止同一订单被并发 prepare 重复发送。
- 仅 `PAID`（待发货）且 `shipped_at IS NULL` 可催；`PENDING_PAYMENT` / `SHIPPED`（待收货）/
  `COMPLETED` / `REFUNDING` / `REFUNDED` / `CANCELLED` 一律拒绝并给可读原因。
- 冷却与状态机：成功发送后 10 分钟内再次催同一单返回 400；动作插入后用
  `startAutoExecution` CAS 到 `EXECUTING`（不写 `confirmed_at`），再走
  `executeUrgeAction` 重新校验、发送、`finishExecution`；失败落 `FAILED` 并把可读原因
  返回给 agent。超过 5 分钟仍卡在 `EXECUTING` 的中断动作会在下次 prepare 时回收为 `FAILED`。
- `NotificationService.notifyMerchant` 写 `URGE_SHIPMENT` 站内通知（商家铃铛；
  平台自营店通知管理员），**不写顾客—商家会话**；link 为
  `/merchant/orders?orderId=…`，管理员 `/admin/orders?orderId=…`。
- 通知成功后自动建立 `ORDER_WATCH`（等 `SHIPPED`，M32 见 §3.27.1），
  发货时由系统主动回访；建关注失败不影响已发出的催办。
- 升级前遗留的 `PENDING_CONFIRM` 催办草稿由 V49 统一置 `CANCELLED`；旧确认 / 发送回调
  （`confirmShipment` → gRPC `urge-shipment-confirmed` → `/actions/urge-shipment/send`）
  只作为异常场景兼容入口保留，正常流程不再经过。
- 前端 `AgentChatPanel.vue` 仍只展示待确认 / 执行中的动作卡；催办不再产生
  `PENDING_CONFIRM`，成功后由 agent 回复告知用户，不在聊天区留下历史卡，也没有确认按钮。
- rag_helper：`prepare_urge_shipment` 在 Java 返回 `SUCCEEDED` 后回复
  「已直接给商家发送催发货平台通知（无需用户确认）」并附**回访提示**；主提示要求 agent
  回访时说明已做的事、站在用户角度共情安抚、交代后续（不承诺时效 / 补偿 / 做不到的跟进），
  用户明显生气 / 委屈时先取话术参考；批量催办合并成一段，不逐单重复安抚；
  催办失败（冷却中 / 状态不允许）只说明原因并安抚，不猜测商家处理动作。
  订单 / 发货类问题每轮重新查单（`OrderIntentGuardMiddleware` 兜底：模型没查单就作答会
  被作废重问一次），不得用历史消息里的订单状态回答。

**验证**：`AgentUrgeShipmentControllerTest` 2 条（prepare 立即写通知且冷却内拒绝重复、
非法状态 / 越权）；全量测试见 HANDOFF。

### 3.24 管理后台数据概览（M15，2026-10-22）

**目标**：管理后台默认落地页，把「今天该处理什么」集中展示，不再一进来就是分类树。

- `GET /api/admin/dashboard`，只读聚合，不参与业务状态流转。
- **今日成交额**：`paid_at` 在当天、状态为 `PAID / SHIPPED / COMPLETED / REFUNDING`
  的订单金额之和；已退款 / 已取消不计。今日订单按 `created_at`，今日支付按 `paid_at`。
- **待办**：待发货（`PAID`）、待退款（`REFUNDING`）、待审核商户（`PENDING`）、
  低库存 SKU（在售商品 + 在售规格，`stock <= 10`）。
- **近 7 天成交**：按 `DATE(paid_at)` 聚合金额与订单数，Java 侧补齐没有成交的日期。
- 待办列表各取最新 5 条；订单列表复用 `OrderService.pageForAdmin`，店铺名不 N+1。
- 聚合 SQL 在 `AdminDashboardMapper`；无数据库迁移。
- 前端 `/admin/dashboard` 是后台默认页，菜单第一项「数据概览」：
  指标卡、7 天 SVG 折线图（悬停显示日期 / 成交额 / 订单数）、
  待发货/待退款/待审核商户/低库存四块待办；
  点击卡片跳订单 / 商户 / 商品管理。

**验证**：`AdminDashboardControllerTest` 1 条（指标、7 天趋势、待发货/待退款、低库存）；
Java 全量 211 条；前端 `npm run build` 通过；浏览器实测 `/admin` 默认进入看板。

### 3.25 订单筛选、CSV 导出与退款记录（M16，2026-10-22）

- `GET /api/admin/orders` 增加 `keyword` 与 `dateFrom` / `dateTo`：
  - `keyword` 同时匹配**订单号 / 收货人 / 电话 / 运单号**（`LIKE %keyword%`）；
  - 日期按**下单时间**过滤，`dateFrom` / `dateTo` 是 `LocalDate`，SQL 用
    `created_at >= dateFrom 00:00` 与 `created_at < dateTo + 1 天`，含首尾两天；
  - 与 `status` / `merchantId` 可任意组合，查询与导出共用同一套条件。
- `GET /api/admin/orders/export`：同步写出 CSV，响应 `text/csv;charset=UTF-8`，
  第一行状态用中文标签。三个必踩的点：
  1. **写 UTF-8 BOM**（`writer.write(0xFEFF)`），否则 Excel 打开中文乱码；
  2. 字段按 RFC 4180 转义（含逗号 / 引号 / 换行时整体加引号，内部引号翻倍）；
  3. 最多 5000 行（`listForAdminExport` 里 `LIMIT 5000`），避免一次导出拖垮内存。
- 前端 `http.ts` 增加 `download()`：`responseType: 'blob'`，用 blob URL 创建临时 `<a>`
  触发下载（文件名由调用方给，导出固定 `orders.csv`）；`Orders.vue` 增加关键词、
  下单日期区间、查询 / 重置 / 导出 CSV。

**验证**：`OrderControllerTest` 30 条（含管理端筛选 + CSV 导出）；Java 全量 212 条全绿；
接口实测 `/api/admin/orders?keyword=...&dateFrom=...&dateTo=...` 与
`/api/admin/orders/export?...`（返回带 BOM 的 CSV）；浏览器实测筛选、导出与
退款订单详情抽屉。

### 3.26 RabbitMQ 延迟消息与超时关单（M17，2026-10-23）

**为什么用 RabbitMQ**：项目是单体，只需要一个轻量的延迟关单能力；RabbitMQ
一个容器即可（带管理台），Spring AMQP 也是 Boot 官方 starter，不需要额外的
客户端兼容层。延迟用 **TTL + 死信队列**，不依赖 delayed-message-exchange 插件。

```
下单事务提交后
  └─ OrderTimeoutPublisher (afterCommit)
       └─ RabbitTemplate ──> its-my-go-order-timeout-exchange
                                │ RK: order-timeout-delay
                                ▼
                      延迟队列（x-message-ttl = minutes*60000）
                                │ 到期后 DLX / DL RK
                                ▼
                          工作队列
                                │
                         @RabbitListener
                                ▼
                   OrderService.cancelIfExpired(orderId, minutes)
                   ├─ id + PENDING_PAYMENT + created_at < NOW()-N
                   ├─ CAS 转 CANCELLED
                   └─ restoreStock / restoreCoupon

兜底：OrderTimeoutScanJob（默认每 5 分钟）
  └─ Redis 锁 → cancelExpired(minutes)
```

要点：

- **拓扑**：DirectExchange `its-my-go-order-timeout-exchange`；延迟队列
  `its-my-go-order-timeout-delay-queue`（RK `order-timeout-delay`）；工作队列
  `its-my-go-order-timeout-work-queue`（RK `order-timeout-work`）。延迟队列参数
  `x-message-ttl`、`x-dead-letter-exchange`、`x-dead-letter-routing-key`。
- **延迟一致性**：队列级 TTL 对队列里所有消息一致，先进先过期；本项目所有订单
  共用同一个超时分钟数，因此不会出现逐消息 TTL 的队头阻塞。
- **发送时机**：`doCreate` 收集本次创建的订单，调用 `OrderTimeoutPublisher.publishAfterCommit`；
  有事务同步时挂 `afterCommit`，没有则立即发送。`RabbitMqOrderTimeoutSender`
  发到延迟队列，`messageId=orderNo`；发送异常只 warn，下单不受影响。
- **消费幂等**：`cancelIfExpired` 先用数据库 `NOW()` 查“仍未支付且已超时”，
  再走现有 `transition` CAS；已支付 / 已取消 / 未到时间 / 重复消息都正常 ack。
  查询用 `created_at <= NOW() - N 分钟` —— MQ 的 TTL 到期时刻可能正好等于阈值，
  用 `<` 会因几毫秒误差漏关。数据库等临时异常抛
  `AmqpRejectAndDontRequeueException`，不无限重投，由扫描兜底。
- **兜底扫描**：`@Scheduled(fixedDelay)` + `RedisLock` 锁
  `its-my-go:order-timeout:scan-lock`（TTL 240s，释放走 Lua 比对 token）；
  多实例只跑一个，Redis 故障时跳过本轮。测试 profile 关闭扫描。
- **开关**：`ORDER_TIMEOUT_MQ_ENABLED`、`ORDER_TIMEOUT_SCAN_ENABLED`；
  MQ 关闭时 `@ConditionalOnProperty` 不装配拓扑 / 监听器，应用照常启动。
- **队列参数变更**：修改 `ORDER_TIMEOUT_MINUTES` 后，已存在的延迟队列
  `x-message-ttl` 不会自动更新，声明会报 `PRECONDITION_FAILED`；需要先删除
  延迟队列再重启（`docker exec its-my-go-rabbitmq rabbitmqctl delete_queue
  its-my-go-order-timeout-delay-queue`）。
- **无数据库迁移**；取消动作完全复用现有库存 / 券回滚。

**验证**：新增 RabbitMQ sender 2 条、consumer 4 条、publisher 3 条、scan 3 条，
加上 `cancelIfExpired` 幂等 1 条；真实环境下单后 60 秒订单 `CANCELLED`，
日志出现 `RabbitMQ 定时关单成功`；关掉扫描、仅靠 MQ 也能关单；
管理端手动 `cancel-expired` 仍能清理存量。

### 3.27 催退款动作（M8 二期，2026-10-23；2026-12-06 改为免确认）

**范围**：只对 `REFUNDING`（退款中）订单，用户让买小购提醒商家尽快处理退款。
与催发货一致：prepare 校验通过后 Java **直接给商家写平台通知**，不再需要用户确认，
也不再以 `senderType=AGENT` 写顾客—商家会话。

```
用户「催退款，订单 X」
  → prepare_urge_refund
  → Java 校验订单归属 / 仍为 REFUNDING / 10 分钟冷却
  → NotificationService.notifyMerchant(URGE_REFUND, 标题「买家催退款」)
  → 动作 SUCCEEDED
  → agent 回复「已直接给商家发送催退款平台通知（无需用户确认）」
```

**Java**：

- `AgentActionType.URGE_REFUND`；`prepareUrgeRefund` 与催发货共用 `prepareAndSend` /
  `ensureNotCoolingDown`，差异由私有 `UrgeKind` 收拢（动作类型、锁前缀、中文名）。
- 仅 `REFUNDING`；已 `REFUNDED` 提示「商家已处理退款，无需再催」；
  未支付 / 待发货 / 待收货 / 已完成一律拒绝；成功后 10 分钟冷却；summary 带
  `refundReason/refundAppliedAt`。
- 发送前 `sendUrgeMessage` 重新查订单：`REFUNDED` 或非 `REFUNDING` 都拒绝；
  通过 `notifyMerchant` 写 `URGE_REFUND` 站内通知（平台自营店通知管理员），
  link `/merchant/orders?orderId=…` / `/admin/orders?orderId=…`；
  结果 `result` 不再包含聊天消息 `messageId`。
- 通知成功后自动建立 `ORDER_WATCH`（等 `REFUNDED`，M32 见 §3.27.1），
  退款完成时由系统主动回访并写 `AGENT_FOLLOWUP` 通知。
- 旧确认 / 发送回调（`confirmRefund` → `urge-refund-confirmed` →
  `/actions/urge-refund/send`）只作为异常场景兼容入口保留；V49 已把旧草稿统一作废。
- `AgentToolController`：`/internal/agent/actions/urge-refund`（prepare，免确认直发）与
  `/urge-refund/send`（旧确认链路），均要求 `X-Agent-Ticket`。

**agent（rag_helper）**：

- `order_actions.prepare_urge_refund` 调 Java；返回「已直接给商家发送催退款平台通知」，
  并附回访提示（说明已做的事、共情安抚、交代后续）。
- 提示词明确催办免确认、批量逐单直接通知；成功后按回访话术安抚用户；
  旧的 `refund_graph.py` 保留给历史草稿确认链路。
- 执行过程标签改为「通知商家催退款」/「批量通知商家催退款」。

**前端**：`AgentActionCard.vue` 仍保留退款卡片模板（显示退款原因 / 申请时间 / 商品件数），
但催退款不再产生 `PENDING_CONFIRM`，聊天区不会出现待确认卡；成功 / 失败由 agent 回复告知。

**验证**：`AgentUrgeRefundControllerTest` 2 条（prepare 立即写通知且冷却内拒绝重复、
非法状态 / 越权）；rag_helper `test_order_actions_checks.py` 4 条通过。

### 3.27.1 订单进展关注与主动回访（M32，2026-12-06）

**目标**：催办或用户明确要求「发货了 / 退款到账告诉我」后，订单状态真的变化时，
买小购在原会话主动回访；不新增库表，也不让 agent 轮询。

**复用 `agent_actions`**：

- 新类型 `ORDER_WATCH`，新状态 `PENDING`（等待外部订单事件，不是待用户确认）。
  行上 `target_id = 订单 id`，`session_id = 要回访的会话`，`expires_at = 7 天后`；
  `payload_json` 至少含 `{orderId, orderNo, event, attempts}`，`event` 为
  `SHIPPED`（等发货）或 `REFUNDED`（等退款完成）。
- `ORDER_WATCH` 不出现在 `GET /api/agent/actions`：`AgentActionServiceImpl.list`
  显式 `.ne(type, ORDER_WATCH)`，否则聊天区会把等待记录当成动作卡。
- 删除会话时 `AgentActionMapper.cancelPendingBySession` 同时取消该会话
  `PENDING_CONFIRM` 草稿和 `PENDING` 关注；已进入 `EXECUTING` 的关注由投递逻辑
  检查会话是否还存在，不存在就 `CANCELLED`，不会把已删除会话重新建出来。

**建立关注**：

- 催办成功后自动建：`AgentUrgeActionService.sendUrgeMessage` 在商家通知写成功后调
  `AgentOrderWatchService.createForUrge`（best-effort，建关注失败不影响已发的催办）。
  催发货关注 `SHIPPED`，催退款关注 `REFUNDED`；工具 `result.followUp` 告诉 agent
  「系统已自动关注，不要重复调 `watch_order`」。
- 显式建立：`POST /internal/agent/watches`（`X-Agent-Ticket`，body
  `{orderNo, event}`）。`AgentOrderWatchService.create` 校验订单归属、订单状态
  （发货只允许 `PAID`；退款完成只允许 `REFUNDING`）、会话归属；同一
  `user + order + event` 已有 `PENDING / EXECUTING` 时刷新会话与过期时间，
  不新增第二行。rag_helper 的 `watch_order(order_no, event="SHIPPED")` 工具
  只在用户明确要「进展通知」且本轮没催办时使用。

**事件与投递**：

- `OrderStateService.transition` 每次状态流转后发布 `OrderStatusChangedEvent`；
  售后整单退款走 `AfterSaleReviewService.executeRefund`，那里也发布同一事件。
- `AgentOrderWatchListener` 用 `@TransactionalEventListener(AFTER_COMMIT,
  fallbackExecution=true)` 监听，再丢进 `agentWatchExecutor`
  （core 1 / max 2 / 有界队列 200）：订单事务没提交不发消息，
  也不让 gRPC 长调用占住订单请求线程；队列满时关注仍 `PENDING`，由扫描兜底。
- `AgentOrderWatchService.deliver`：Redis 锁（`RedisLock`）
  `its-my-go:agent:watch:{actionNo}`（30s）→ CAS `PENDING → EXECUTING` →
  重新查订单与会话 → 拼事实 payload（订单号、商品名、物流单号、退款金额等）→
  gRPC 内部事件 `order-watch-fired` → `finishExecution`。
- rag_helper 的 `order-watch-fired` 不跑模型：`run_order_watch_fired` 按固定模板写
  assistant 历史（发货带物流单号；退款带退款金额），事实只来自 Java，模型不参与；
  `chat_message.watch_action_no` 做幂等，同一次关注重复投递只保留一条消息。
- 退款完成额外写 `AGENT_FOLLOWUP` 站内通知，link
  `/user/messages/agent?sessionId=…`；发货不重复发通知，沿用订单已有的 `ORDER_SHIPPED`。

**失败与兜底**：

- 投递失败最多重试 3 次：`handleDeliveryFailure` 把动作放回 `PENDING` 并在
  `payload_json.attempts` 记次数；超过 3 次 `FAILED`。
- `AgentOrderWatchScanJob` 每 60s 扫一次（Redis 锁，多实例只跑一个）：
  过期 → `EXPIRED`；订单不存在 / 已取消 / 已退款等目标不可达 → `CANCELLED`；
  目标已达到但漏发 → 补投；卡在 `EXECUTING` 超过 5 分钟 → 放回 `PENDING`。
  配置项 `itsmygo.agent.watch-scan-enabled` / `watch-scan-interval-ms`。

**前端**：

- `AgentChatPanel` 打开且非流式时每 10 秒调 `agent.refreshHistory` 静默拉历史，
  回前台时也刷新；不显示加载态，不覆盖正在流式的回答。
- 通知 link 带 `?sessionId=`，`ChatCenter` 把它传给 `AgentChatPanel`；
  store `init(preferredSessionId)` 优先打开该会话（必须在当前用户会话列表里）。
- `AgentActionType / Status` 类型同步新增 `ORDER_WATCH / PENDING`，但后端列表已过滤，
  前端不会渲染关注卡。

**验证**：`AgentOrderWatchTest` 6 条（建关注与去重、越权 / 非法目标、发货投递、
退款投递与通知、扫描取消、催办自动关注）；rag_helper
`test_order_actions_checks.py` / `test_order_watch_fired_graph_checks.py`。

### 3.28 日志与 traceId（2026-10-24）

**目标**：请求日志可关联、生产日志可采集，同时避免把 PII 写进日志。

- **门面 / 实现**：SLF4J + Logback；`logback-spring.xml` 控制台模式带
  `traceId / userId`，`prod` profile 额外输出 JSON 文件
  `logs/its-my-go.log`（logstash encoder，按天 + 100MB 滚动，保留 14 天）。
- **traceId**：`common/logging/RequestIdFilter`（`@Order(LOWEST_PRECEDENCE)`，
  在安全过滤器链之后）读取 `X-Trace-Id`（校验字符集），没有则生成 UUID；
  写入 MDC 和响应头，每个请求结束打一条
  `HTTP METHOD path -> status (ms)` 访问日志。登录用户从 `SecurityContext`
  取 `CurrentUser.id` 写 `userId`。
- **跨异步链路**：
  - RabbitMQ 发送端把当前 MDC `traceId` 放进消息头；
  - 消费端从消息头恢复 MDC，没有则生成 `mq-*`，处理完清理；
  - 定时扫描生成 `scan-*` traceId，便于区分定时任务日志。
- **生产级别**：`application-prod.yml` 把 root / 业务包 / MyBatis mapper 都设为
  `INFO`，避免 SQL 参数（手机号、地址）进入日志；启动用
  `SPRING_PROFILES_ACTIVE=prod`。
- **边界**：Java 单体日志已统一；agent（rag_helper）仍使用它自己的 Python 日志，
  Java 只通过 gRPC 调用，不保证跨进程 trace 串联；管理端审计日志仍未建表，
  不应拿运行日志代替审计。

**验证**：prod 启动后 `/api/health` 响应带 `X-Trace-Id`，JSON 日志包含
`traceId` 和 `application` 字段；登录后访问 `/api/addresses` 的日志带
`userId=3362`；prod 日志中没有 MyBatis SQL 明细；开发 profile 控制台日志带
`[trace=...] [user=...]`。

### 3.29 用户管理与操作审计（M18，2026-10-24）

**用户管理**：
- `GET /api/admin/users` 支持 keyword（用户名 / 昵称 / 手机号）、role、status、
  page/size；查询显式排除 `password`，映射为 `AdminUserView`。
- `POST /api/admin/users/{id}/disable|enable`：不能禁用自己；禁用活跃 ADMIN 时
  `UserMapper.selectActiveAdminIdsForUpdate()` 用 `FOR UPDATE` 锁活跃管理员，
  数量 ≤ 1 拒绝；已禁用/已启用幂等。
- 更新后立即 `AuthIdentityResolver.evict(id)`，并在事务 afterCommit 再 evict 一次；
  旧 JWT 下一次请求因 `load()` 返回 null 得 401。

**审计表（V25）**：`admin_audit_logs` 只追加，字段
`actor_user_id/actor_username/action/target_type/target_id/summary/result/
error_message/ip/user_agent/trace_id/detail/created_at`；`users` 增加
`idx_user_role_status`。`GET /api/admin/audit-logs` 只读分页筛选。

**审计切面**：
- `@AdminAudit(action, label, targetType)` 标在 Controller 写方法上；
- `AdminAuditAspect`（`itsmygo-app` 的 `com.tsuk1.itsmygo.aspect` 包）切
  `execution(public * com.tsuk1.itsmygo.controller..Admin*Controller.*(..))`，
  GET/HEAD/OPTIONS/TRACE 放行，直接经 `AdminAuditService` 落库；
  有注解用注解，无注解写方法用 `HTTP方法 + URI` 兜底；
- 成功且 `Result.code == 200` → SUCCESS；业务 code 非 200 或抛异常 → FAILED，
  异常仍原样抛出，由 GlobalExceptionHandler 处理；
- 记录 CurrentUser、IP、UA、MDC `traceId`、URI；detail 不含请求体；
- 审计写入异常只打运行日志，不影响业务；`@Valid` 失败、401/403 不进入审计。

**验证**：`AdminUserControllerTest` 4 条（列表筛选、禁用后旧 token 401、自禁用、
最后管理员保护）；`AdminAuditControllerTest` 2 条（成功/失败写审计、GET 不审计）；
浏览器实测用户页与审计页，审计记录带操作人、目标、结果、IP 与 traceId。

### 3.30 商户经营与商品运营（M19，2026-10-24）

**目标**：管理后台从「能改数据」升级为「能看经营、能快速处理」。

**商户经营**：
- V26 增加 `orders(merchant_id, paid_at)`、`orders(merchant_id, created_at)`、
  `product_skus(status, stock)` 索引。
- `AdminOperationsMapper` 提供批量商户聚合：
  近 30 天 GMV / 订单数 / 退款订单数，以及在售商品数 / 低库存 SKU 数；
  `MerchantServiceImpl.pageForAdmin` 先分页再按本页 merchantId 批量回填，避免 N+1。
  `MerchantServiceImpl` 经 `MerchantAdminQueryPort` 接口取这些聚合，
  由 `MerchantAdminQueryPortImpl`（`AdminOperationsMapper` + `OrderMapper`）实现。
- `AdminMerchantView` 增加上述统计字段；`GET /api/admin/merchants/{id}/operations`
  返回商户信息、30 天 KPI、近 7 天趋势、热销商品 Top 5、最近 5 笔订单。
- 前端商户列表增加经营列；`MerchantOperationsDrawer.vue` 展示 KPI、趋势图、
  热销商品和最近订单，并提供「查看该店商品 / 订单」入口（带 merchantId query）。

**商品运营**：
- `GET /api/admin/products` 增加 `status`（上架 / 下架）和 `lowStock` 参数；
  低库存用 `EXISTS (SELECT 1 FROM product_skus ... stock <= 10)`，不改变商品级库存语义。
- `PUT /api/admin/products/batch-status`：一次最多 100 个商品，批量设置上架状态，
  更新后清商品详情缓存；`@AdminAudit` 记录 `PRODUCT_BATCH_STATUS`。
- 前端商品页增加状态 / 低库存筛选、表格多选与批量上架 / 下架；
  行内「库存」对单 SKU 商品打开 `StockAdjustDialog`，多规格商品转到规格编辑器。
- 看板低库存卡片与低库存列表跳转 `/admin/products?lowStock=1`，商品页读取 query 后自动筛选。

**验证**：`AdminMerchantOperationsControllerTest` 1 条（列表统计 + 详情趋势）；
`ProductControllerTest` 新增低库存筛选 + 批量下架用例；全量测试通过；
浏览器实测商户经营抽屉、低库存筛选、批量栏和行内库存弹窗。

### 3.31 知识库文档导入（2026-10-25）

**边界不变**：对接契约规定「导入/管理端继续 HTTP + JSON」
（见 `rag_helper/docs/architecture.md` §4、`rag_helper/docs/requirements.md` §4），
所以不新增 gRPC RPC。浏览器只访问 Java 管理端，Java 带访问密钥把请求代理到
rag_helper 的 8001 导入服务；`AGENT_GRPC_KEY` / `AGENT_IMPORT_KEY` 只留在后端。

**后端**：
- `AdminKnowledgeController`（`/api/admin/knowledge`，ADMIN）：
  `POST /upload`（PDF/Markdown，多文件 + force）、`GET /documents`、
  `GET /tasks/{taskId}`、`DELETE /documents/{fileTitle}`（撤回）。
  上传 / 撤回带 `@AdminAudit`，上传限流 5 次/60s/用户。
- `KnowledgeImportClient` 用 Spring `RestClient` + JDK `HttpClient` **流式转发**，
  避免 200MB PDF 被整个读进内存；连接超时 5s、读超时 5min。
- 配置：`itsmygo.knowledge.import-url`（默认 `http://127.0.0.1:8001`）、
  `itsmygo.knowledge.key`（默认复用 `AGENT_GRPC_KEY`，可用 `AGENT_IMPORT_KEY` 覆盖）。
- multipart 上限从 5MB 提到 200MB（`max-request-size` 210MB）；商品图在
  `StorageServiceImpl` 里**单独保留 5MB** 上限，头像/Logo 2MB、聊天图 5MB 不变。
- 导入服务不可达 / 返回非 2xx 时转成可读的 `BizException`，管理员能在页面上看到原因。

**前端**：
- `/admin/knowledge` 页面：拖拽多选 PDF/Markdown、重复也重新导入、逐文件上传；
  每个文件单独请求（便于映射 taskId 与文件名，也避免一次撑爆请求体）。
- 上传成功后轮询 `/tasks/{taskId}`，按 PDF / MD 两条阶段表展示「已完成 / 进行中」；
  任务完成或失败后自动刷新文档列表。
- 已导入文档表格展示产品名、切片数、图谱实体数、导入时间与状态；
  撤回前二次确认，文案明确会删除 Milvus 切片、知识图谱和 MinIO 文件。
- 菜单新增「知识库」，路由 `/admin/knowledge`。

**验证**：`AdminKnowledgeControllerTest` 3 条（管理员列表/上传代理、顾客 403、
扩展名在 Java 侧被挡）；启动 8001 后实测文档列表 9 份、重复 PDF 正确查重、
中文文件名透传正常；前端构建通过。

### 3.32 管理员治理：bootstrap + 邀请 + 授权审计（2026-10-25）

**目标**：管理员不再靠手工 SQL 开通；首个管理员由部署引导，后续走「邀请 → 另一位
管理员批准 → 被邀请人接受」，每一步留痕。

**bootstrap**（`AdminBootstrapRunner`）：
- `.env` 配 `BOOTSTRAP_ADMIN_USERNAME` / `BOOTSTRAP_ADMIN_PASSWORD`；
- 只有库中**没有活跃 ADMIN** 时才创建，已有管理员绝不覆盖；
- 用户名已存在但不是 ADMIN 时拒绝自动提升（防止环境变量成为隐式提权入口）；
- 密码沿用 8–64 位、字母+数字策略。

**邀请**（V29 `admin_invitations`）：
- 管理员只能邀请 `CUSTOMER` 且状态正常的账号；
- 发起 → `PENDING_APPROVAL`；必须由**另一位**管理员批准 → `APPROVED`；
- 被邀请人登录后带 token 接受 → 角色改 `ADMIN`、状态 `ACCEPTED`；
- token 32 字节随机、只存 SHA-256，明文只在创建响应返回一次；默认 24 小时过期
  （`ADMIN_INVITE_EXPIRY_HOURS`）；
- 状态还有 `REVOKED` / `EXPIRED`；接受后旧 JWT 里的 role 仍是 CUSTOMER，
  **必须重新登录**，服务层主动清授权快照。

**接口与页面**：
- `/api/admin/invitations`：创建 / 列表 / 批准 / 撤回（ADMIN）；
- `/api/user/admin-invitation/accept`：被邀请人接受（登录即可，不要求 ADMIN）；
- `/admin/invitations`：按用户名 / 昵称 / 手机号远程搜索顾客并选中，发起、复制一次性
  链接、批准 / 撤回；
- `/admin-invite?token=...`：被邀请人接受页，成功后登出重登。

**审计**：发起 / 批准 / 撤回走 `@AdminAudit`（`ADMIN_INVITE_*`）；
接受是用户动作，服务内手动写 `ADMIN_INVITE_ACCEPT`（含 actor、目标、traceId、IP/UA）。

**验证**：`AdminBootstrapRunnerTest` 4 条（首次创建、已有管理员跳过、拒绝提升已有
CUSTOMER、拒绝弱密码）；`AdminInvitationControllerTest` 2 条（自批被拒、另一位管理员
批准、token 一次性、重新登录变 ADMIN；非顾客/不存在用户被拒）；端到端实测。

### 3.33 商户经营看板（M25，2026-10-25）

**接口**：`GET /api/merchant/stats`，merchantId **只来自登录态**，不接受客户端传参；
`MerchantStatsMapper`（`mapper` 包）的所有 SQL 都强制带 `merchant_id`，无新表。

**指标口径**：
- 今日成交 / 近 30 天 GMV：`paid_at` 在区间内且状态为
  `PAID/SHIPPED/COMPLETED/REFUNDING`，排除已退款与已取消；
- 今日订单 / 近 30 天订单：`created_at` 在区间内（含取消单）；
- 客单价：近 30 天 GMV / 已支付订单数；
- 待发货：当前 `PAID` 单数；待退款：当前 `REFUNDING` 单数；
- 在售商品：`products.status=1` 的去重商品数；低库存：在售 SKU `stock <= 10` 的数量；
- 7 天趋势按支付日聚合；热销按商品 `sales` 倒序 Top5；低库存按 SKU 库存升序前 6；
- 最近订单按订单 id 倒序 5 条，状态用 `OrderStatus.label()`。

**页面**：商家后台默认进入 `/merchant/dashboard`，菜单新增「经营概览」；
KPI 卡片、7 天趋势（复用 `TrendLineChart`）、热销商品、低库存、最近订单。

**验证**：`MerchantStatsControllerTest` 2 条（本店 GMV/订单/待办/客单价/趋势/最近订单
口径；顾客访问 403）；端到端插入商品与订单实测页面并清理测试数据；前端构建通过。

### 3.34 智能体评测管理端（2026-10-26）

**边界**：沿用 §3.31 的约定 —— 评测属于管理端行为，**不新增 gRPC RPC**。
浏览器只访问 Java 管理端；Java 带 `AGENT_GRPC_KEY`（或 `AGENT_EVAL_KEY`）把请求
代理到 rag_helper 的 8002 HTTP 评测接口。agent 仍然只在内网。

**后端**：
- `AdminAgentEvalController`（`/api/admin/agent-eval`，ADMIN）：
  `GET /cases`、`POST /cases`、`GET /results`、`GET /results/{name}`、`POST /runs`、
  `GET /jobs`、`GET /jobs/{id}`、`POST /jobs/{id}/stop`。
  `/runs` 限流 3 次/60s/用户，`/cases` 新建限流 10 次/60s/用户；启动、停止与新建
  分别写 `AGENT_EVAL_RUN` / `AGENT_EVAL_STOP` / `AGENT_EVAL_CASE_CREATE` 审计。
- `AgentEvalClient` 用 Spring `RestClient` + JDK `HttpClient` 代理；连接超时 5s、
  读超时 2min。逐条结果的 `rows` / `summary` 保留 agent 的 JSON 结构（claims/evidence
  层级较深，不在 Java 重复建模），`AgentEvalResultView` 只做外层字段映射。
  新建用例时 `goldChunks` 由前端按字符串收集、Java 转 `Long`：Milvus 主键是 18 位
  INT64，超出 JavaScript 安全整数范围。
- agent 侧把内置用例与自建用例合并读取；新建用例写入
  `output/eval/cases_custom.yaml`（Docker 命名卷），不改内置 `eval/cases.yaml`。
  id 留空自动生成 `custom_xxxxxxxx`；重复 id、非法类型、指代类缺上下文、gold 切片
  不存在都会被拒绝。
- 配置：`itsmygo.agent.eval.url`（默认 `http://127.0.0.1:8002`）、
  `itsmygo.agent.eval.key`（默认复用 `AGENT_GRPC_KEY`，可用 `AGENT_EVAL_KEY` 覆盖）。
  Compose 中 `AGENT_EVAL_URL` 默认指向联合网络别名 `http://rag-chat:8002`。
- agent 不可达 / 返回非 2xx 时转成可读 `BizException`，页面能直接显示原因。

**前端**：
- `/admin/agent-eval` 页面：用例多选 / 条数上限 / 重复次数 / 联网 / 保留现场；
  启动前二次确认费用；任务进度每 2s 轮询 Java，刷新页面后可从 `/jobs` 恢复进行中的任务。
- 「新建用例」弹窗：id（可留空自动生成）、问题、类型、文档、指代上文、来源、
  期望结局、gold_chunks（逗号分隔，按字符串传输避免大整数精度丢失）；创建成功后
  自动刷新用例并选中。
- 汇总卡片展示 Groundedness、相关性、Recall/MRR、拒答准确率、judge 成功率、成本/耗时；
  逐条表格点击打开抽屉，查看最终答案、claim 判定和证据正文；支持展开 Markdown 报告。
- 左侧历史报告列表直接读取 rag_helper `output/eval/`，可回看之前的 CLI/页面结果。
- 菜单新增「智能体评测」，路由 `/admin/agent-eval`；操作审计下拉补充三个新动作。

**验证**：VM 上通过 Java 管理端真实启动 `hak180_temperature` 并完成（groundedness 0.6，
1 条结果，claims/evidence 可从 `/results/{name}` 回读）；新建自建用例、重复 id 拒绝、
自建用例参与真实评测均验证通过；24 条内置用例、历史报告接口正常；
浏览器实测页面、新建弹窗、详情抽屉与 Markdown 报告；前端 `npm run build` 通过。
新增 `AdminAgentEvalControllerTest` 2 条（管理员列表/新建/启动/停止代理、顾客 403）；
本机 Docker 未启动，单测未执行。

---

### 3.35 售后：售后单 / 退货退款 / 部分退款（M30，2026-11-05）

**为什么独立建表**：旧退款只是订单状态的一个分支（`REFUNDING → REFUNDED`），撑不起
「部分退款 / 退货 / 多次售后 / 处理记录」；一个订单可能需要多条售后（不同商品、不同时间），
订单状态无法表达多路并发。所以新增 `after_sales` + `after_sale_items` + `after_sale_reasons`（V31）。

**状态机**（服务层唯一入口 + CAS 条件更新）：

```
PENDING_REVIEW ─同意(仅退款)──────────> REFUNDED
      │   └──同意(退货退款)──> WAITING_RETURN ─买家填单号─> RETURN_SHIPPED ─商家确认收货─> REFUNDED
      ├──驳回(必填理由)──> REJECTED（可再次申请）
      └──买家撤销──> CANCELLED
```

- 所有流转走 `AfterSaleMapper.compareAndSetStatus`（`WHERE id=? AND status=?`，入口统一为
  `AfterSaleStateService.cas`），并发重复点「同意」只有一次成功；申请时 `OrderMapper.selectByIdForUpdate` 锁订单行，
  防止同一订单项被并发超量退。

**类结构**（2026-12-10）：`AfterSaleServiceImpl` 是门面（对外接口不变），实现按职责拆到
`AfterSaleApplyService`（申请 / 撤销 / 寄回）、`AfterSaleQueryService`（三端查询 / 视图 / 归属校验）、
`AfterSaleReviewService`（商家与平台审核 / 执行退款 / 超时自动处理 / 结果通知）、
`AfterSaleReasonService`（原因字典）、`AfterSalePricingService`（金额计算）、
`AfterSaleStateService`（售后单 CAS + 订单「售后中」状态联动）。

**金额口径**（`AfterSalePricingService.plan`）：

1. 项金额 = 订单项单价 × 退款数量；
2. 优惠按订单维度**等比分摊**：比例 = `totalAmount / originalAmount`；
3. 如果这次售后把订单所有商品都退完，总额改为 `totalAmount - refundedAmount`（**尾差归最后一次**）；
4. **只有整单退完才退回优惠券**（部分退款不退券），且退券失败只记日志不阻断退款；
5. 订单新增 `refunded_amount` 累计已退；等于 `total_amount` 时订单转 `REFUNDED`、支付流水置
   `REFUNDED`；部分退款订单状态不变、继续履约。

**库存回补**：按售后项的 `skuId` 逐项 `restoreStock`（DB 条件更新）+ `stockService.release`
（Redis 计数器）+ `productMapper.applyRestored`（商品汇总），与取消/退款同一套补偿。

**超时处理**：`AfterSaleScanJob`（`@Scheduled` + Redis 锁，5 分钟一轮）：
商家 48h 未审核 → 自动同意；退货寄出 7 天未确认 → 自动确认收货并退款。
参数在 `itsmygo.after-sale.*`（`.env` 可覆盖）。不用 RabbitMQ：售后量小、规则可能频繁调，
扫描更灵活；单实例假设与订单扫描一致。

**与旧整单退款并存**：`/api/orders/{id}/refund` 与 `REFUNDING`/`REFUNDED` 状态保留
（历史数据、既有测试、AI 客服「催退款」都依赖它）；新入口（订单详情「申请售后」、我的售后）
一律走售后单。两边共用同一套补偿逻辑；旧接口后续再统一下线（技术债，见 architecture §7）。

**后端**：`AfterSaleController`（顾客：申请 / 列表 / 详情 / 撤销 / 退货单号 / 凭证上传）、
`MerchantAfterSaleController`（审核 / 驳回 / 确认收货 / 统计）、
`AdminAfterSaleController`（平台介入 + 审计）、`AdminAfterSaleReasonController`（原因字典）。
凭证图片走 `StorageService.uploadAfterSaleImage`（`aftersales/` 前缀，≤5MB，同源相对路径）。

**前端**：
- 顾客：订单详情「申请售后」弹窗（选商品与数量 / 类型 / 原因字典 / 说明 / 上传凭证）、
  我的售后列表、售后详情时间线（撤销 / 填退货单号）；订单详情显示该订单的售后记录；
- 商家：`/merchant/after-sales` 列表 + 详情抽屉（同意 / 驳回必填理由 / 确认收货），
  顶部显示待审核与待收货计数；
- 管理端：`/admin/after-sales` 列表（单号/订单号搜索、状态筛选、平台介入）+ 原因字典维护 tab。

**测试**：`AfterSaleControllerTest` 11 条 —— 原因字典、部分退款（订单仍 PAID、库存回补、
累计已退、支付流水未退）、整单退完（订单 REFUNDED + 流水 REFUNDED）、优惠等比分摊、
退货退款全链路（待退货 → 退货中 → 确认收货）、未发货不能退货退款、驳回必填理由且可重新申请、
撤销后可重新申请、同订单项超量被拒、他人不可见（404）、原因字典 CRUD 与重复编码拒绝。
验证：全量 **265 条**通过；`npm run build` 通过。（M31 后总数已到 274，见 §3.36）

> 另外顺手修了一条**既有的过时测试**：2026-11-05 图片同源化后 URL 变成相对路径，
> 但 `StorageServiceTest` 仍断言绝对 URL；已改为「断言相对路径 + 直连 MinIO 时补主机」。

---

### 3.36 下单异步补账（M31 / D1，2026-11-06）

**要解决的问题**：把下单响应路径里"可重试但耗时"的写操作移出去，同时不能出现
"读己所写消失"（订单号立即可查）。做法是**半同步占位 + 异步补账**：

```
同步段（@Transactional create）：
  校验令牌 / 地址 / 商品 / SKU / 店铺 / 券
  → Redis 预扣（只扣 Redis，不再同步扣 DB 库存）
  → INSERT orders(status=CREATING) + INSERT order_items（快照）
  → async=true：事务提交后发 MQ；async=false：同一事务内直接 settle（降级旧行为）

异步段（OrderSettlementServiceImpl.settle，一个事务）：
  ① 先 CAS CREATING → PENDING_PAYMENT（抢到才继续；防重复消费双扣）
  ② 按 SKU 汇总 DB 条件扣库存 + 商品汇总
  ③ 占用券（条件更新）
  ④ 按事件里的快照 ID 清购物车（不按"当前勾选"删，避免误删新加商品）
  ⑤ 事务提交后发超时关单延迟消息
  失败：事务回滚 → 消费端调 failCreation（CAS CREATING → CREATE_FAILED，
        回补 Redis 预扣、回滚券、写 create_error）
```

**关键顺序**：`settle` 里**先 CAS 抢订单、再扣库存**。如果先扣库存后抢单，重复消费会各扣
一次；先抢单后只有赢家扣。补账事务整体回滚时 CAS 也会撤销，不会留下"已待支付但没扣库存"。

**MQ 拓扑**：`its-my-go-order-created-exchange` → `its-my-go-order-created-queue`（direct、
durable），事件体 `{orderIds, cartItemIds}`；消费者不信任事件内容，以 DB 里 CREATING 订单为准。
发送失败只记日志，由扫描兜底。

**兜底扫描**：`OrderCreationScanJob`（`@Scheduled` + Redis 锁）找出 CREATING 超过
`creating-timeout-seconds`（默认 120s）的订单：未超过重投次数就 `create_attempts+1` 重投事件，
超过 `max-republish` 则 `failCreation`。`async=false`（测试/无 MQ）时直接 settle。

**开关**：`itsmygo.order-create.async`（默认 true）、`scan-enabled`、`creating-timeout-seconds`、
`scan-interval-ms`、`scan-lock-ttl-seconds`、`max-republish`；`.env` 里是 `ORDER_CREATE_*`。
测试 profile 用 `async=false`，因此旧用例行为不变（下单后直接待支付）。

**状态守卫**：`OrderStatus` 新增 `CREATING` / `CREATE_FAILED`（`cancellable()` 不含 CREATING，
`payable` 仍只认 PENDING_PAYMENT）；`pay()` 对 CREATING / CREATE_FAILED 给明确文案；
`cancel()` 对 CREATING 拒绝；超时关单查询仍只处理 PENDING_PAYMENT。

**前端**：结算结果页与订单详情在 CREATING 时每秒轮询到补账结束；支付按钮只在
PENDING_PAYMENT 出现；CREATE_FAILED 显示 `createError` 并提示重新下单。
结算结果页按 `ids` 逐个取订单（`Promise.allSettled`），个别订单不存在（404）时保留其余订单，
全部取不到时展示「没有找到订单」空状态，不因单个失败打断整页。

**测试**：`OrderAsyncCreationTest` 6 条（降级模式立即结算/扣库存、补账幂等、创建中不可支付 /
不可取消、失败置 CREATE_FAILED 且不可支付）；`OrderCreatedConsumerTest` 3 条（正常消费、
失败补偿后 reject、坏消息忽略）。全量 **274 条**通过。

**真实联调（2026-11-06）**：本机 RabbitMQ 上以 `async=true` 下单，响应 `CREATING` →
~1s 内 `PENDING_PAYMENT`，库存正确扣减，订单创建队列消费干净，延迟关单队列收到消息，
随后支付成功。队列 / 绑定见 HANDOFF §6 M31 条目。

> 已知边界：事件至少一次、非严格一次；无 Outbox；最坏补账延迟 = 扫描间隔；
> `async=false` 与异步是两条路径，都需要覆盖（见 architecture §7）。

### 3.37 知识缺口管理端（2026-11-06）

**目标**：把线上「答不上来」的问题（rag_helper 侧 `no_match` / 仅靠联网）变成可运营的补知识
流程：看缺口 → 生成 FAQ 草稿 → 人工核实 → 发布入库 → 标记 resolved。

**后端**：
- `AdminKnowledgeGapController`（`/api/admin/knowledge-gaps`，ADMIN）：列表、周报、生成草稿、
  状态回写、发布。草稿生成限流 5 次/60s/用户、发布 3 次/60s/用户；写操作全部 `@AdminAudit`。
- `KnowledgeGapClient`：复用 `itsmygo.knowledge.*`（8001 + `AGENT_IMPORT_KEY`），
  `RestClient` + JDK `HttpClient`，读超时 3 分钟（草稿要调模型、周报可能算 embedding）。
  非 2xx 转 `BizException`：400/409 → BAD_REQUEST、404 → NOT_FOUND、其余 INTERNAL_ERROR。
- DTO/VO 在 `dto` / `vo` 包（知识缺口相关 DTO / VO 按技术层平铺）：列表项、周报、草稿请求/响应、状态请求/响应、发布请求/响应。
  草稿与发布请求用 Bean Validation（缺口数、标题长度、状态枚举、草稿非空）。

**前端**：
- `/admin/knowledge-gaps` 页面：统计区间（7/14/30 天）与最小频次过滤、多选；
  表格列：问题 / 产品 / 频次 / 本地与联网条数 / 最近出现 / 状态；
  操作：单行或批量「生成草稿」「标记已补」「不处理」，以及「生成周报」弹层。
- 草稿弹窗：标题 + 可编辑 Markdown + 红色提示「必须人工核实」；
  「核实完毕，发布入库」后展示 taskId，并提示到「知识库」页看导入进度。
- 菜单新增「知识缺口」（路由 `/admin/knowledge-gaps`）；侧栏高亮改为**最长前缀匹配**，
  否则 `/admin/knowledge-gaps` 会被高亮成「知识库」。

**验证**：`AdminKnowledgeGapControllerTest` 4 条（管理员列表/周报/草稿/状态、
发布返回 taskId 且空 Markdown 被拒、非法参数不触达 agent、顾客 403）；
**全量测试 278 条通过**（`./mvnw test`，2026-11-06 本机 MySQL / Redis / MinIO / RabbitMQ 起来后）；
`./mvnw -q -DskipTests test-compile` 通过、前端 `npm run type-check` 与 `npm run build` 通过。
rag_helper 8001 侧已单独验证「列表 → 周报 → 草稿 → 状态 → 发布 → 导入完成」全链路。
**页面联调（2026-11-06）**：本地起依赖 + 后端 8080 + 前端 5173，用 Edge headless + CDP
真实点击 `/admin/knowledge-gaps` 完成「生成草稿 → 发布 → 知识库页确认入库」；测试数据已撤回。

### 3.38 会话内表单协议（refund_reason，2026-11-07）

**契约**：`proto/agent.proto` 从 rag_helper **原样复制**（SHA256 一致），新增
`ConverseRequest.form_result`、`FinalEvent.forms`、`HistoryMessage.forms` 与
`FormOption / FormField / FormRequest / FormResult`。Java 侧由 protobuf-maven-plugin
生成 `agent.v1.*`，**不手写镜像类**。

**后端映射**：
- `AgentEventConverter.finalEvent`：`final.forms[]` 转成 camelCase JSON
  （`formId / formType / title / description / fields / submitLabel /
  expiresInSeconds / meta`）；field 为 `name / label / type / required /
  placeholder / defaultValue / options[{value,label}]`。`meta` 是
  `map<string,string>`，前端不渲染。
- `AgentChatServiceImpl.history`：`HistoryMessage.forms` 映射成
  `AgentHistoryMessage.AgentFormRequest`，与 final 同结构；老消息为空列表。
- `AgentConverseRequest` 新增可选 `FormResult(formId, values)`；
  `AgentChatServiceImpl` 组装 gRPC 时转成 `agent.v1.FormResult`（空 formId 视为 null，
  老客户端不传不报错），经 `AgentGateway.converse` 透传。
- **不落库**：历史里的 forms 来自 agent 的 GetHistory，Java 没有表单表，也不新增迁移。

**退款原因**：
- `AgentRefundDraftRequest` 新增 `reason`（`@Size(max=200)`），
  `/internal/agent/actions/refund` 加 `@Valid`。
- `AgentActionServiceImpl.prepareRefund`：reason 写入草稿
  `payload_json.reason` 与 `summary.refundReason`（空则「未填写」）；同一订单已有
  未过期待确认草稿时复用，若本次带新 reason 则更新草稿快照（`updateRefundReason`）。
- `confirm` 的 `APPLY_REFUND` 分支：`executeRefund` 从 payload 读 reason 传给
  `OrderService.applyRefund`（最终落订单 `refund_reason`）；老草稿无 reason 时回退
  「通过买小购申请退款」。

**评审增量（2026-11-07，评审稿 §9）**：

1. **一次性消费**（app 的 `agent.support.AgentFormGuard`）：转发 `formResult` 前先
   `SETNX its-my-go:agent:form:{userId}:{formId}`，TTL 固定 **660 秒**
   （gRPC 只回 `formId/values`，拿不到 `expiresInSeconds`；按 600+60 计且不超过 1 小时）。
   只做一次原子 SETNX，不存在「先 EXISTS 再 SETNX」的窗口；返回值不是明确的 true
   一律按已提交处理。SETNX 失败 → SSE `error`（`FORM_ALREADY_SUBMITTED`），
   **不调 agent**。`AgentChatServiceImpl.stream` 里的顺序是「先校验、后消费」，
   非法提交不会白白烧掉一次性表单。`GET /api/agent/history` 的旧表单不参与消费。
   **Redis 故障降级**：捕获异常记 WARN 后放行（返回 true），不阻断对话；
   降级窗口的重复提交由 agent 侧 `form_id` 校验与业务幂等兜底。
2. **退款原因选项补全**：`AgentChatServiceImpl.fillRefundReasonOptions` 在 final 事件
   映射前补全 —— `formType=refund_reason` 且 `reason` 字段 `options` 为空时，用
   `AfterSaleService.reasons()`（启用中的售后原因）生成选项，`value`/`label` 都取中文
   展示名（回传值最终写订单 `refund_reason`，不能是 `QUALITY` 这类内部编码）。
   选项在 proto 层补，`AgentEventConverter` 保持纯映射。
3. **提交校验**：`normalizeRefundReason` 对带 `reason` 字段的 formResult 按同一份字典
   校验（去空白后必须命中展示名），非法 → SSE `FORM_INVALID`、不转发。
   表单回传只有 `formId + values`，没有 `formType`，所以按「有 reason 就校验」处理。
4. **address_edit**：`POST /internal/agent/actions/address`
   （`AgentToolController`，票据鉴权同其它 `/internal/agent/**`），body
   `{addressId, receiver, phone, province, city, district, detail}`，DTO
   `AgentAddressEditRequest` 的约束与 `AddressRequest` 一致。实现落在
   `AgentCatalogServiceImpl.updateAddress`，复用 `AddressService.update`
   （归属校验、越权 404 都在那里），返回 `AgentActionView`，其中
   `summary.address = {id, receiver, address}`（`address` 为省市区+详细地址）。
   `AddressServiceImpl.apply` 改为「`isDefault` 为 null 时保留原标记」——
   内部工具不传这个字段，不能顺带把用户的默认地址清掉。
   **无数据库迁移**，前端 `AgentFormCard.vue` 的 text 分支通用渲染 6 个字段。

**前端**：
- `api/types.ts`：`AgentFormRequest / AgentFormField / AgentFormOption /
  AgentFormResult`，并给 `AgentHistoryMessage`、`AgentFinalEvent` 加 `forms`，
  `AgentConversePayload` 加 `formResult`。
- 新组件 `components/chat/AgentFormCard.vue`：按 `type` 渲染 el-select /
  el-date-picker / el-input-number / el-input；必填校验；提交按钮把 values 交回父组件。
- `AgentChatPanel.vue`：流式 `final.forms` 进入消息状态；`GetHistory` 的 forms 标记
  `formsReadonly`，禁用输入与提交并提示「仅展示」。提交时按 formId 置灰，
  以「已提交：<标题>」作为本轮 message（Java 侧 message 必填），并带 `formResult`
  发起下一轮 Converse。
- 退款动作卡片补「退款原因」一行（`AgentRefundSummary.refundReason`）。

**验证**：`AgentEventConverterTest` 断言 final.forms 映射；`AgentControllerTest` 断言
formResult 透传（含老客户端 null）、history.forms 映射、final 选项补全、
重复提交 `FORM_ALREADY_SUBMITTED`、非法原因 `FORM_INVALID`（且不调 agent）；
`AgentFormGuardTest` 覆盖 SETNX 成功 / 已提交 / Redis 故障降级；
`AgentToolControllerTest` 覆盖 `/actions/address` 正常更新（保留默认标记）/ 越权 404 /
参数非法 400 / 无票据 401；`AgentActionControllerTest`
断言 reason 落草稿、重复提交以最新为准、确认后写入订单 `refund_reason`。
前端 `npm run build`（vue-tsc + vite）通过。

---

### 3.39 支付成功通知商家发货（2026-11-07）

**目标**：支付成功后商家能立刻知道「有新单要发」，而不是自己刷新订单列表。

**链路**（复用现有聊天通道，不新增表 / 不新增 MQ）：

1. `OrderPaymentService.pay` 在状态机转 `PAID`、写支付流水后，注册
   `TransactionSynchronization.afterCommit` 回调 —— 只有支付事务**真正提交**才通知；
   回调里 try/catch 包住，通知失败只记 WARN，**绝不影响支付结果**。
2. `ChatService.notifyOrderPaid(order)`：
   - 店铺不存在/停用、非平台店又没绑定店主 → 记日志跳过（无法通知）；
   - `insertIgnore` 顾客—店铺会话（`conversations` 唯一键保证幂等），取回会话；
   - 用 `appendMessage` 插一条 `sender_type=SYSTEM` 的文本消息：
     「订单 {orderNo} 已支付，请及时发货：{首件商品} 等 {n} 件，金额 ¥{amount}。」
   - `appendMessage` 自带：更新会话最后一条、**商家未读 +1**（顾客未读不加）、
     `afterCommit` 推 SSE（顾客与商家两侧都收到；顾客侧仅作确认）。
3. 平台自营店（merchantId=1）无店主 → `merchantRecipients()` 返回全部启用中的 ADMIN，
   管理员侧聊天红点/实时消息即可见。

**前端**：`ChatSenderType` 增加 `SYSTEM`；`MessageBubble` 用居中胶囊样式渲染系统消息、
不计入“我的消息”（`ChatWindow.mine` 排除 SYSTEM）。

**测试**：`OrderPaidNotificationTest` —— 支付后会话存在、SYSTEM 消息含订单号与
「请及时发货」、商家未读 +1、顾客未读为 0；重复支付被状态机拒绝且不会重复通知。
mutation 2/2 抓住（不调通知 / 通知不发消息）。通知用真实 SSE 推送，断连处理见 §5.43。

### 3.40 支付后商家自动发订单确认卡 + 发货前改收货地址（2026-11-07）

**需求**：支付成功后商家自动发出订单信息让顾客再次确认；只要还没发货（`PAID` / 待发货），
顾客可以改收货地址；确认与否只作提醒，不阻塞商家发货。

**后端**：

- `OrderPaymentService.pay` 事务 `afterCommit`：先 `notifyOrderPaid`（通知商家发货，§3.39），
  再 `ChatService.sendOrderConfirmRequest` —— 各自 try/catch，失败只记 WARN，不影响支付。
  订单事实用共享 DTO `ChatOrderNotice` 传入，订单卡 / 商品卡由 `ChatCardProvider`
  （`ChatCardProviderImpl` 实现）构建，不暴露订单 Mapper。
- `ChatServiceImpl.sendOrderConfirmRequest`：`insertIgnore` 顾客—店铺会话，以
  `sender_type=MERCHANT`（平台自营店取管理员兜底）插入 `contentType=ORDER_CONFIRM`
  的卡片消息（`cardData` 复用 `ChatCard.Order` 快照）；顾客未读 +1，SSE 实时推送。
- `OrderService.updateShippingAddress(userId, orderId, addressId)`：归属校验后仅允许
  `PAID`（发货后拒绝），复制所选地址快照到订单；提交后 `notifyOrderAddressChanged`
  给商家发 SYSTEM 消息「买家已修改收货地址…」。
- 接口：`POST /api/orders/{id}/address`，body `{addressId}`（`OrderAddressUpdateRequest`）。

**前端**：`ChatContentType` 增加 `ORDER_CONFIRM`；`MessageBubble` 在顾客侧渲染
「信息无误 / 修改地址」按钮（仅订单仍为 `PAID` 时显示），修改走地址选择弹窗并调用新接口，
随后发一条普通聊天消息同步；商家侧只读展示确认卡。

**测试**：`OrderPaidNotificationTest` 扩到 6 条：支付后生成确认卡（MERCHANT 发、card 含
orderId）、顾客未读 +1；发货前改地址成功且商家收到 SYSTEM 同步；`SHIPPED` 后改地址被拒；
用别人的地址被拒。mutation 3/3 抓住（不发确认卡 / 去掉状态守卫 / 改地址不通知商家）。

### 3.41 客服设置（联网/流式偏好）（2026-11-07；2026-12-05 移除智能推广开关）

**需求**：客服面板里给顾客两个开关——联网搜索 / 流式输出；设置按用户持久化，
下一轮对话生效。

**数据（V33）**：

- 新表 `user_agent_preferences`，`user_id` 直接作主键（一人一行）：
  `web_search_enabled` 默认 1、`stream_enabled` 默认 0；
  建表时还有 `promotion_enabled` / `last_promotion_date` 两列，2026-12-05 智能推广移除后
  **代码不再读写，库中列保留**（不写迁移、不丢数据）；
  `updated_at` 由 MySQL `ON UPDATE CURRENT_TIMESTAMP` 维护。
- 迁移版本是 **V33** 而不是需求里写的 V22：仓库里 V22 已被 `logistics` 占用，
  Flyway 版本号不能重复，按现有最大版本顺延。
- 读取无行时返回默认值（1/0），**不落库**；只有顾客点「保存」才写这一行。
- 保存是单条 `INSERT ... ON DUPLICATE KEY UPDATE`（`AgentPreferenceMapper.upsert`）：
  并发保存同一用户不会先查后插撞主键；也**不用 REPLACE**，避免整行删了重插。

**接口与透传**：

- `AgentPreferenceService`（接口 + impl）：`get(userId)` / `save(userId, request)`；
  `AgentController` 新增 `GET /api/agent/preferences` 与 `PUT /api/agent/preferences`。
  PUT body 两个 `@NotNull Boolean`，**全量必传**（缺字段 400），返回保存后的值。
- `AgentChatServiceImpl.converse` 在**请求线程**读取偏好（异步线程之前），
  随本轮调 `AgentGateway.converse(..., enableWebSearch, stream)`；`AgentGrpcClient` 用
  proto 生成的 builder 显式 `setEnableWebSearch(...)` / `setStream(...)`。
  默认值就是旧行为（联网开、流式关），旧客户端不传偏好时结果不变。
- proto 已与 `rag_helper/proto/agent.proto` **逐字节同步**（SHA256 一致），
  `ConverseRequest` 的 `optional bool enable_web_search = 4`、`optional bool stream = 5`
  由 protobuf 插件生成 setter；`has...` 语义只用于兼容「未设置」的旧客户端，Java 侧不区分。

**流式渲染**：

- agent 在 `stream=true` 时推 `Delta{delta}`；`AgentEventConverter` 已有 `DELTA` 分支，
  映射成 SSE `event: delta` + `data: {"delta":"…"}`，与 final/trace/usage 同一条解析路径。
- 前端 `AgentStreamEvent` 的 delta 分支是 `{ type:'delta'; delta:string }`（沿用现有事件风格，
  字段名与服务端 data 一致）；`AgentChatPanel` 收到 delta 追加到本轮助手消息，
  收到 `final` 时用 `final.answer` **整体替换**占位文本，避免 delta 累加与 final 重复。
  本轮助手占位消息在发送时就已创建，所以不需要额外新建 streaming 消息。
- 流式关闭时 agent 不推 delta，逻辑自然只等 final；前端不做额外分支。

**设置 UI**：

- `AgentChatPanel` 标题栏新增齿轮按钮（`Setting` 图标），打开 `el-dialog`；
  两个 `el-switch` 带说明文案：联网搜索「允许联网查询最新信息」、
  流式输出「流式下发最终回复（中间工具轮次文本不回放）」。
- 打开弹窗 GET 偏好，点「保存」PUT 全量覆盖，成功 `ElMessage.success('设置已保存')`
  并关闭弹窗；失败 `ElMessage.error`。弹窗 `append-to-body`，避免被聊天面板的
  `overflow: hidden` 裁切。

**测试**：`AgentControllerTest` 6 条——默认值读取、保存后读取且重复保存是覆盖、
未登录 401、缺字段 400、默认偏好透传（联网 true / 流式 false）、保存后偏好透传
（联网 false / 流式 true）。透传断言落在 `AgentGateway` 边界（mock 网关捕获两个 boolean），
没有另起 fake gRPC server 去断言 `ConverseRequest` 的 optional 字段。

### 3.42 智能推广（已移除，2026-12-05）

> 2026-12-05 按用户要求整体删除：`PromotionService` / `PromotionServiceImpl`、
> `PromotionLoginTrigger`、`PromotionAgentNotifier`、`promotionExecutor`、登录后的推广排期、
> 客服设置里的「智能推广」开关与 `promotionEnabled` 字段，以及价格历史
> （`ProductPriceHistory*`）的写入与读取。V33 的推广两列与 V34 的
> `product_price_history` 表**保留在库中**（不跑迁移、不丢数据），代码不再读写。
> 用户画像 `UserProfileService` 不受影响，继续服务导购子智能体。
>
> 以下为已删除实现的历史记录，仅供追溯，不代表当前代码。

**需求**：顾客在客服设置里打开「智能推广」后，每天最多收 1 条「可能感兴趣的商品」。
**投放位置是客服智能体会话**（AgentChatPanel 的历史），不是顾客—店铺聊天；
商品卡可点进详情，不新建通知表。

**价格历史（V34）**：

- 新表 `product_price_history`：`product_id`、可空 `sku_id`、`price`、`reason`
  （`baseline` / `update`）、`changed_at`，索引 `(product_id, changed_at)`。
- 迁移末尾 `INSERT ... SELECT` 给存量商品各补一条 `baseline`，否则「降价」永远没有历史可算。
- 记录入口只认「价格真的变了」：
  - `ProductServiceImpl.create` 商品建成后记 `baseline`（`sku_id` 为 NULL）；
  - `ProductServiceImpl.update` 比较更新前后商品价，变了记 `update`（商品级，`sku_id` NULL；
    单规格商品同步到默认 SKU 的那次不重复记）；
  - `ProductSkuServiceImpl.save` 按规格组合命中已有 SKU 时，比较该 SKU 旧价与新价，
    变了记 `update`（`sku_id` 与 `product_id` 都填）；新建 SKU 不另记，避免同一商品多条重复基线。
- 批量查窗口内最高价用 `ProductPriceHistoryMapper.selectMaxPricesSince`，避免逐商品 N+1。

**投放通道：客服智能体会话（内部事件）**：

- `common/promotion/PromotionAgentNotifier`：取该用户**最近一个 agent 会话**
  （`agent_sessions`，没有就新建并登记归属），以内部事件 `promotion-push` 调 agent
  （不跑主模型）；payload 含推广文案与**商品卡数组**（products，字段 productId/name/
  image/price/stock/sales/...），**不再往顾客—店铺聊天写消息**。
- rag_helper `_run_internal_event` 收到后把一条 assistant 消息（带 `products` 商品卡）
  写进该会话历史；前端 AgentChatPanel 打开历史即可看到、商品卡可点进详情。
- agent 不可用/写入失败时返回 false：**不标记当天已推**，留给下次触发。

**推荐打分（`PromotionService` / `PromotionServiceImpl`）**：

- 候选：`products.status=1`、`stock>0`、所属 `merchants.status='ACTIVE'`；
  排除用户最近 30 天已支付订单里买过的同一 `product_id`
  （`order_items` join `orders`，状态 `PAID/SHIPPED/COMPLETED`，按 `paid_at` 兜底 `created_at`）。
- 信号归一化到 0..1：
  - **降价 0.45**：`(窗口内最高价 - 当前商品价) / 窗口内最高价`，窗口 30 天；
    没有历史或最高价 ≤0 记 0 分；
  - **相似 0.25**：用户最近 5 笔已支付订单的商品 `categoryId` / `brand`，命中候选各加 0.5；
  - **销量 0.20**：`sales / 候选集最高 sales`；
  - **评分 0.10**：`可见评价均分 / 5`，无评价按 0（批量走 `ReviewMapper.statsByProductIds`）。
- 取总分前 **N 件**（`itsmygo.promotion.max-products`，默认 3；同分比销量）且分数 > 0；
  文案结构：**开头按最强信号换说法**（降价 ≥5% →「最近有几件价格挺合适，帮您挑出来了：」；
  有相似购买 →「按您之前买过的类型挑了几件……」；评分 ≥4.5 →「最近口碑不错的几件……」；
  其余兜底）+ **①②③** 逐条真实卖点（与前端商品卡顺序一一对应）+ 一句统一 CTA
  「点商品卡看详情，想买哪件直接回我，我帮您下单～」；**不再每行重复「要不要看看？」**。
  卖点措辞口语化（「近 30 天降了约 12%」「和您之前买过的同类」「已售 413 件」），
  百分比由降价比例四舍五入一位、销量/评分直接来自库，不编数字。
- 发前再查偏好：`promotion_enabled=1` 且 `last_promotion_date != 今天`；发送成功后写
  `last_promotion_date`，保证同一用户每天最多 1 条。用户/店铺/商品异常只记日志跳过。

**触发：登录后 0~5 分钟随机延迟**（2026-11-07 调整，替代原「每天 10:00 扫全量」）：

- `common/promotion/PromotionLoginTrigger`：登录成功后检查偏好（推广开启、今天未推），
  在 `0..itsmygo.promotion.login-delay-seconds`（默认 300）秒内**随机延迟**调度
  `PromotionService.notifyForUser`；流量随用户登录自然摊到全天，不会出现同一时刻全量扫描的尖峰；
- 三层去重：Redis `SETNX its-my-go:promotion:scheduled:{userId}:{date}`（TTL 26h，故障降级放行）
  → `notifyForUser` 再查 `promotion_enabled` 与 `last_promotion_date` → 发送成功才写当天日期；
- 开关 `itsmygo.promotion.enabled`（默认 true）；延迟参数 `PROMOTION_LOGIN_DELAY_SECONDS`；
- `PromotionService.runDaily()` 保留作手动/测试批量入口（不再被定时器调用），
  `LIMIT itsmygo.promotion.batch-size`，逐个代理调 `notifyForUser`，单用户异常捕获后继续。

**前端**：不需要新增聊天消息类型（历史里的 assistant 消息自带 `products`，沿用现有
AgentChatPanel 的商品卡渲染）；商品卡操作层级调整为「**查看详情**」为主按钮、
「让买小购下单」为文字按钮（避免多张卡三连大粉块抢戏）；原来「顾客—店铺聊天」的
PROMOTION 类型与渲染已移除。

**测试**：新增 5 条——`ProductPriceHistoryTest` 2 条（商品新建/改价/同价不重复、
规格改价带 `sku_id`）；`PromotionServiceTest` 3 条（发送 1 条且标记今天、同日不再发、
偏好关闭不发、`runDaily` 批量只处理开启用户、登录触发随机延迟/去重/Redis 降级）。全量 `./mvnw.cmd test` **323 条全绿**
（基线 303 + 5）；`cd frontend && npm run build` EXITCODE=0。

### 3.43 个人消费报告（聚合口径 + 页面 + agent 工具）（2026-11-07）

**需求**：顾客查看自己的消费情况（可按月/按年），并能通过客服对话让 bot 摘要。
所有数字只来自已有订单 / 退款数据，**不推算、不加表、不迁移、不调模型**。

**聚合（`ReportMapper`，纯注解 SQL）**：

- 口径统一：`orders.paid_at` 落在期间内、状态属于
  `PAID/SHIPPED/COMPLETED/REFUNDING/REFUNDED` 的订单算「已支付订单」；
  每条查询都强制带 `user_id`，报告天然按用户隔离。
- `summarize`：一条 SQL 取订单数、`SUM(total_amount)`、`SUM(refunded_amount)`、
  `SUM(discount_amount)`；`SUM` 为 NULL 时 `COALESCE` 成 0。
- `topCategories`：`order_items → products → categories`，按 `SUM(subtotal)` 降序 Top3，
  `count = SUM(quantity)`；商品被删时 `LEFT JOIN` 归入「未分类」。
- `topMerchants`：直接按 `orders.merchant_id` 聚合、`LEFT JOIN merchants` 取店名，
  一单只属于一个商户，不会重复计数。
- `topProducts`：`order_items` 按下单快照 `product_name` 聚合（商品改名/下架后历史报告仍准确），
  按 `SUM(subtotal)` 降序 Top3。
- `monthly`：`DATE_FORMAT(paid_at, '%Y-%m')` 按月 `GROUP BY`，仅按年查询调用；
  只返回有订单的月份，前端补零到 12 个月。

**期间解析（`ConsumptionReportServiceImpl`）**：

- `period=month`（默认）/ `year`；`date` 按正则严格校验：
  `YYYY-MM` 用 `YearMonth.parse`（`2026-13`、`2026-1` 均 400），`YYYY` 直接解析；
  期间按左闭右开 `[start, end)` 计算，月末/年末不重不漏。
- `label`：`2026年11月` / `2026年`；默认取 `Asia/Shanghai` 的当前月/年。
- 金额一律 `setScale(2, HALF_UP).toPlainString()` 转字符串；`avgOrderAmount` 用
  `paidAmount / orderCount` 两位小数，无订单为 `0.00`；`netAmount = paid - refunded`。
- `ConsumptionReportView` 是 record，嵌套 `RankItem/ShopItem/MonthlyItem`，
  与 rag_helper `report_tools.py` 期望的字段名逐字一致（未改 rag_helper）。

**接口**：

- 顾客侧：`ConsumptionReportController`（`/api/reports`）`GET /api/reports/consumption`，
  登录后只查 `CurrentUser.id()`。
- agent 侧：`AgentToolController` 新增 `GET /internal/agent/reports/consumption`，
  复用 `X-Agent-Ticket` 的 `requireIdentity`，身份只来自票据，返回 `Result<ConsumptionReportView>`；
  无票据/过期 401。两个入口共用同一个 service。

**前端**：

- `frontend/src/api/report.ts`：`ConsumptionReport` 等类型 + `fetchConsumptionReport({period,date})`。
- 新页面 `views/user/ConsumptionReport.vue`，路由 `/user/report`（沿用 `/user/**` 用户中心风格），
  用户中心左侧菜单新增「我的消费报告」。
- 页面：按月/按年切换 + 月份/年份选择器；四张统计卡（实付/净支出/订单数/优惠）；
  品类、店铺、商品 Top3 用 CSS 宽度做占比条；年度显示 12 个月纯 CSS 柱状趋势与最高月；
  无订单时保留 0 值卡片并给出空状态提示。未引入图表库。

**测试**：新增 `ConsumptionReportTest` 5 条——月度金额/退款/净支出/均价/三类排行与
用户隔离；年度月度趋势；空数据 0 与空数组；`date`/`period` 非法 400 与未登录 401；
内部接口无票据 401、A/B 票据各自只返回本人数据。全量 `./mvnw.cmd test` **313 条全绿**
（基线 308 + 5）；`cd frontend && npm run build` EXITCODE=0。


### 3.44 站内通知（商家端 / 管理端 / 顾客端铃铛，2026-11-08，2026-11-09 扩展）

**存储（V35）**：表 `notifications`（`user_id` / `type` / `title` / `content` / `link` /
`biz_key` / `read_at` / `created_at`），唯一键 `(user_id, biz_key)` 做事件幂等，
索引 `(user_id, read_at, created_at)` 支撑未读与最近列表。

**后端**：
- `NotificationService`：`notifyUser`（单人）、`notifyMerchant`（店铺负责人；平台自营店
  → 全部管理员，与聊天未读同口径；**两者用各自的跳转链接**：商家 `/merchant/**`、
  管理员 `/admin/**`，否则管理员点商家链接会被路由守卫拦「需要商家权限」）、`notifyAdmins`；
  `bizKey` 重复插入捕获 `DuplicateKeyException` 忽略；`list / unreadCount / markRead / markAllRead`。
- `NotificationController`：`GET /api/notifications?limit=20`、`GET /api/notifications/unread-count`、
  `POST /api/notifications/{id}/read`、`POST /api/notifications/read-all`；登录用户只能读写自己的通知。
- 事件挂钩（通知失败只记日志，不影响主流程）：
  - `OrderPaymentService.notifyMerchantAfterPaid`（支付 afterCommit）→ `ORDER_PAID`；
  - `OrderShipService.notifyBuyerAfterShipped`（发货 afterCommit）→ `ORDER_SHIPPED`，
    接收人 `order.userId`，link `/order/{id}`，bizKey `order-shipped:{orderNo}`；
  - `AfterSaleApplyService.apply` → `AFTER_SALE_APPLIED`；`AfterSaleReviewService` 的
    商家同意/驳回/确认收货、平台 `approveForAdmin` / `rejectForAdmin` / `confirmReceivedForAdmin`
    与超时自动处理 → `AFTER_SALE_RESULT` 同时通知店铺负责人与**售后申请顾客**；买家 link
    `/after-sale/{id}`，bizKey 带状态与 `:buyer`，避免同一售后多次处理被幂等吞掉；
  - `MerchantServiceImpl` 入驻申请/重新提交 → `MERCHANT_APPLY`（通知全部管理员）；
  - `AdminAgentEvalController.job` 观察到终态 → `AGENT_EVAL_DONE`（按 job+状态幂等）；
  - `AgentUrgeActionService` 免确认催办（2026-12-06）→ `notifyMerchant` 写
    `URGE_SHIPMENT` / `URGE_REFUND`，bizKey `urge-shipment:{actionNo}` /
    `urge-refund:{actionNo}`，同一动作只插一次。

**前端**：`components/NotificationBell.vue` 放进商家端/管理端/顾客端商城 header（顾客端仅登录
显示，位于购物车之后）：未读数 30s 可见轮询（打开下拉时立即拉最近 20 条）；点击条目 →
标记已读 + 跳转 `link`；「全部已读」；不建常驻 SSE（与 2026-11-07 的连接池治理一致，见 D24）。
窄屏（≤720px）消息/领券/购物车文字标签隐藏、只留图标，给铃铛留位置；下拉宽度按
`min(360, innerWidth - 24)` 自适应，避免 320px 屏溢出。

**催办全局提示条（2026-12-06）**：`components/UrgeNoticeBanner.vue` 挂在 `App.vue`
应用壳上，商家 / 管理员在商城、商家后台、管理后台任意页面都能看到。

- 数据源复用 `GET /api/notifications?limit=50`，**不新增接口、库、表**；
  只筛 `type ∈ {URGE_SHIPMENT, URGE_REFUND}`、未读、`createdAt` 在 60 秒窗口内的通知，
  按列表倒序取最新一条。
- 10 秒轮询 + `visibilitychange` 回前台立即刷新；非商家 / 非管理员不请求。
- 从**通知创建时间**起最多显示 60 秒（`setTimeout` 到窗口结束），过期自动消失；
  新通知到达替换当前这条，不排队、不叠加；`lastShownId` 防止当前通知被读掉后
  又把更旧的通知补弹出来。
- 点击：标记已读（尽力而为）+ 跳转 `link`；管理员遇到历史 `/merchant/**` 链接时
  改走 `/admin/**`（与铃铛一致）。点关闭只收起，不标已读。
- 离线或超过 60 秒后才打开页面不弹提示，未读角标仍由铃铛保留。

**测试**：`NotificationControllerTest` 3 条（列表/已读/幂等、入驻申请触发管理员通知、
平台自营店通知落到管理员）；`OrderPaidNotificationTest#shipNotifiesBuyerWithOrderLink`
（发货后买家收到 `ORDER_SHIPPED`、订单号/物流号、`/order/{id}`）、
`AfterSaleControllerTest#afterSaleResultNotifiesBuyer`（管理员同意售后后买家收到
`AFTER_SALE_RESULT`、`/after-sale/{id}`）；`UrgeNoticeBanner.spec.ts` 4 条（只展示最新一条、
60 秒自动消失、点击已读跳转、管理员链接改写）；全量测试见 HANDOFF。

### 3.45 权限管理（管理端 RBAC，2026-11-08）

**存储（V36）**：`roles`（4 个内置角色）/ `permissions`（30 个权限码：V36 28 个 + V43 活动 2 个）/ `role_permissions` /
`admin_user_roles`；现有 `users.role='ADMIN'` 用户初始化进 SUPER_ADMIN。商家/顾客不迁移。

**后端**：
- `RbacService`：权限码从 DB 读取，Redis 缓存 60s（`its-my-go:rbac:perm:{userId}`、
  `its-my-go:rbac:roles:{userId}`、全量码 5 分钟）；`itsmygo.rbac.enabled=false` 时管理员返回
  **全部权限码**（等价旧行为）；已分配但无角色行的历史管理员按 SUPER_ADMIN 兼容。
- `JwtAuthenticationFilter`：`ROLE_<用户类型>` + 管理端权限码一并放进 authorities；
  `SecurityConfig` 开 `@EnableMethodSecurity`；18 个管理端 controller 用
  `@PreAuthorize("hasAuthority('admin:...')")`（类级 view 码 + 写操作 action 码）。
  活动管理（V43 起）：`AdminActivityController` 类级 `admin:activity:view`，
  新建/编辑/状态/奖项写操作 `admin:activity:manage`；OPERATOR 默认获得这两个码。
- `GlobalExceptionHandler` 捕获方法级 `AccessDeniedException` → body.code=403。
- `GET /api/auth/permissions` 返回当前管理员的 `roles` + `permissions`（非管理员为空）。
- 开关：`RBAC_ENABLED` / `itsmygo.rbac.enabled`，默认 false；打开后按角色权限码生效。

**前端**：
- `stores/permission.ts` + `v-permission` 指令；登录后拉权限码；
- `AdminLayout` 菜单按权限码过滤；管理端订单的「发货/退款」按钮与详情抽屉动作按权限码显隐
  （商家端仍按 `merchant` 归属，不受影响；后端兜底 403）。

**已确认不做（2026-11-08）**：P2.1 邀请管理员时选择子角色不做；因此 `RBAC_ENABLED`
保持默认 **false**，RBAC 只作为已落地的代码能力保留，不启用。自定义角色 / 权限管理 UI
同样不做。

**测试**：`RbacPermissionTest` 3 条（客服只能看不能发货/退款、财务可退款不能发货、历史管理员回退全权）。

### 3.46 商品归档与自动清理（2026-11-08）

**迁移 V37**：`products.archived_at`（自动归档时间）+ 索引 `(status, archived_at, updated_at)`。

**服务 `ProductCleanupServiceImpl.run(dryRun)`**：
1. 候选归档：`status=0 && archived_at IS NULL && updated_at <= now-offShelfDays(180)`；
   非 dry-run 时 CAS 写 `archived_at`（条件仍 status=0/archived_at 为空），并删除该商品的
   购物车行、清商品详情缓存；
2. 候选清理：`status=0 && archived_at <= now-archiveGraceDays(30)`；
   对每个商品检查引用（订单明细/售后明细/购物车/评价/问大家/收藏/足迹），有引用则跳过；
   无引用才删除 商品 + SKU + 规格/规格值（图片对象保留，避免误伤快照）；
3. 有候选/执行时给管理员发站内通知 `PRODUCT_CLEANUP`（带数量），dry-run 每天去重。

**定时任务**：`ProductCleanupJob`（`@ConditionalOnProperty itsmygo.product-cleanup.enabled`），
每日扫描 + Redis 锁防重入；配置：`PRODUCT_CLEANUP_ENABLED`（默认 false）、
`PRODUCT_CLEANUP_DRY_RUN`（默认 true）、`OFF_SHELF_DAYS`（180）、`ARCHIVE_GRACE_DAYS`（30）、
`SCAN_INTERVAL_MS`（86400000）。

**手动预演**：`POST /api/admin/products/cleanup?dryRun=true`（`admin:product:manage`，进审计）。

**恢复**：重新上架（批量上下架或编辑为在售）会清空 `archived_at`；物理删除的商品不可恢复
（因此要求先归档满宽限期 + 无引用）。

**测试**：`ProductCleanupTest` 2 条（dry-run 不落库→执行归档→无引用清理、SKU 同步删除；
有收藏引用时只归档不删除）。

### 3.47 交付前 P0 整改（2026-11-08）

**1. 已支付订单禁止取消**
- `OrderStatus.cancellable()` 只保留 `PENDING_PAYMENT`；
- `OrderCancelService.cancel()` 先查 `paid_at`，非空 → `BAD_REQUEST`「已支付订单请申请退款/售后」（防绕过状态机）；
- 前端 `OrderDetail`：`cancelable` 只认待支付；已支付显示「申请退款」，复用
  `AfterSaleApplyDialog`（`REFUND_ONLY`）；
- 测试：`OrderControllerTest#paidOrderCannotBeCancelled`（支付后取消 400、订单仍 PAID）。

**2. 演示账号提示构建期隔离**
- `Login.vue` 的演示文案改为 `demoHint` 常量：`import.meta.env.DEV ||
  VITE_SHOW_DEMO_HINT === 'true'`，否则空串；
- 交付构建（`npm run build:web`）产物已 grep 验证无「演示账号 / testuser」字样；
- `.env.example` 增加 `VITE_SHOW_DEMO_HINT=false`；dev 库 `testuser.role` 已修正为 CUSTOMER；
- 生产只由 `BOOTSTRAP_ADMIN_*` 创建管理员，不创建 testuser。

**3. 商品硬删除引用保护**
- 新增 `service.support.ProductReferenceChecker`（订单/售后明细、购物车、评价、问大家、收藏、足迹），
  自动清理任务与硬删除共用；
- `ProductServiceImpl.delete`：有引用 → `CONFLICT(409)`；无引用才删商品 + SKU + 规格/规格值，
  清商品缓存；图片不删；
- `ResultCode` 增加 `CONFLICT(409)`；
- 测试：`AdminProductDeleteTest` 2 条（有订单引用 409、无引用 200 且 SKU 清空）。

**验证**：全量 **337 条**通过；`type-check` / `build:web` 通过，dist 无演示提示。

### 3.48 聊天消息类型兜底（PROMOTION，2026-11-08；该类型已于 2026-12-05 随智能推广移除）

**现象**：聊天页左上出现只有时间「11:28」的空气泡；对应 `messages` 行 `content_type=PROMOTION`
（智能推广文案），前端 `ChatContentType` 没这个类型、`MessageBubble` 也没有分支，卡片类模板全都
不命中，只剩右下角时间。

**修复**：
- `frontend/src/api/types.ts` 增加 `PROMOTION`；
- `MessageBubble` 增加「智能推荐」标签 + 文案分支；并对**未知/历史类型**兜底渲染
  `message.content`，以后新增类型不会再出现空气泡；
- 后端 `ChatMessage.TYPE_PROMOTION` + 会话列表预览 `[推荐] …`；
- api.md 补 `PROMOTION` 说明（chat 记录按文案渲染，agent 会话内的推广仍由 AgentChatPanel 渲染商品卡）。

**验证**：`type-check` / `build:web` 通过；管理端 `/admin/messages/19` 实测两条 PROMOTION 消息渲染
为「智能推荐 + 已售 413 件，要不要看看？」；`ChatControllerTest` 13 条通过。

### 3.49 运营直达详情（数据概览 / 站内通知，2026-11-08）

**目标**：运营点数据概览的待办、或点站内通知，直接看到业务详情，不再先落到列表再找。

**实现**：
- 数据概览 `Dashboard.vue`：待发货/待退款行 → `/admin/orders?orderId=<id>`；待审核商户 →
  `/admin/merchants?merchantId=<id>`；低库存 → `/admin/products?lowStock=1&productId=<id>`；
  聚合卡片 → 带 `status` 筛选的列表。
- 通知 link 由后端直接带主键：订单 `?orderId=`、售后 `?afterSaleId=`、商家 `?merchantId=`、
  评测 `?jobId=`（`OrderServiceImpl` / `AfterSaleReviewService` / `MerchantServiceImpl` /
  `AdminAgentEvalController`）。
- 列表页读取 query 后自动打开现有详情：订单抽屉（管理端 + 商家端）、售后抽屉（两端）、
  商户经营详情、商品编辑弹窗、评测任务视图。
- **重复点击 / 已在本页**：订单页用 `watch(() => route.query.orderId)` 监听，组件复用也会
  打开抽屉；关闭抽屉时 `router.replace` 去掉 `orderId`，下次点同一条通知仍会触发 query 变化。
- **历史 keyword 链接**：`V38__notification_order_links.sql` 关联 `orders.order_no`，把
  `/admin/orders?keyword=<orderNo>`、`/merchant/orders?keyword=<orderNo>` 回填为
  `?orderId=<id>`；售后链接不动，列表页不再需要兼容 keyword。
- 不新增独立详情路由，避免复制页面与权限逻辑（D31）。

**验证**：管理员实测数据概览点待办 → 订单抽屉自动打开；通知 link
`/admin/orders?orderId=829`、`/admin/after-sales?afterSaleId=1` 直达详情；
低库存 `productId` 打开商品编辑弹窗；已在 `/admin/orders` 时点通知 → 抽屉打开、关闭后
query 清除、再点同一条可重开；历史通知（订单号 20261108171025833202）回填后打开订单 821；
`type-check` / `build:web` 通过。

### 3.50 商品编辑与规格编辑合并弹窗（2026-11-08）

**改动**：
- 抽出 `SkuEditorPanel.vue`（原 `SkuEditorDialog` 的内容区），暴露 `save()` / `hasSpecs()`，
  不再自带弹窗外壳；原 `SkuEditorDialog.vue` 删除；
- `ProductFormDialog.vue` 改为双页签「基础信息 / 规格与库存」+ 单个保存按钮：
  - 编辑已存在商品：先保存基础信息；若规格页已有规格，再在同一弹窗内保存规格/SKU；
    单规格商品（无规格）跳过规格保存，价格/库存由商品级字段同步默认 SKU；
  - 新建商品：创建后留在弹窗并切到规格页签，可继续维护 SKU，再保存关闭；
  - 列表操作列只保留「编辑」一个入口，规格/库存均在弹窗内维护；
  - 列表「规格」「库存」按钮已删除（库存调整在规格页 SKU 行的「调整」里）；
- 管理端与商家端商品列表移除独立 `SkuEditorDialog` 引用。

**验证**：`type-check` / `build:web` 通过；实测给单规格商品新增「颜色/黑色」规格并保存，
接口 `PUT /products/{id}` + `PUT /products/{id}/skus` 均 200，SKU 表生成；有旧 SKU 删除时
仍弹确认（避免误删库存/销量）。

### 3.51 消息工作台隔离（方案①，2026-11-08）

**原因**：`ChatService.unread()` 同时返回 `customerUnread`（买家身份）与 `merchantUnread`
（商家身份），但顶栏 `App.vue` 曾把两者相加作为角标、链接却固定 `/user/messages`。
按主流 marketplace（Amazon Seller Central / Shopee Seller Chat / 千牛）的做法，改为
**角色工作台隔离**：

- `App.vue.messagesEntry`：管理员 `→ /admin/messages`（`merchantUnread`），
  其他所有用户 `→ /user/messages`（`customerUnread`），商城前台不再出现商家收件箱；
- 商家消息只在 `/merchant/messages`，由 `MerchantLayout` 侧栏显示 `merchantUnread`；
- 商城用户菜单保留「商家后台」入口，并在该入口显示商家未读角标；
- 移除上一版「商家消息 / 买家消息」双入口，避免把两个工作台混在同一个顶栏；
- 后端两套 API、两套未读字段保持隔离，不改表结构。

**验证**：用商家账号对店铺发起一条顾客咨询后：`merchantUnread=1`、`customerUnread=0`；
商城顶栏「我的消息」角标为空、链接 `/user/messages`；用户菜单「商家后台」角标 1；
进入 `/merchant/messages` 后侧栏消息角标 1，列表为该顾客会话。
`type-check` / `build:web` 通过。

### 3.52 代码质量整改（R5/R1/R2/T5/R3，2026-11-09）

**R5 包边界**：`CurrentUser` / `AuthIdentityResolver` 从 `security` 移到 `common.identity`；
`JwtAuthenticationFilter` 只依赖 `common.rbac.PermissionReader`，`AuthServiceImpl` 只依赖
`common.security.TokenIssuer`，切断 service ↔ security 反向依赖；`common` 里的订单/售后/商品
定时任务与 MQ 消费者移到 `task.*`，审计切面移到 `audit`，登录促销触发移到 `service.promotion`，
切断 common ↔ service 循环。依赖方向变为 security → common、service → common、
task/audit → common + service。
（2026-12-09 更新：`JwtService` / `JwtAuthenticationFilter` 已并入 `common.security`，
顶层 `security` 包不再存在；`TokenIssuer` 端口与实现同包，业务层仍只依赖接口，
依赖方向变为 service → common、task/audit → common + service。
（2026-12-15 多模块更新：`AuthIdentityResolver` 移至 foundation 的 `service.auth`；
`ProductBloomFilter` 移至 commerce 的 `common.product`；`LogisticsProperties` 移至 commerce 的
`common.order`；`AgentOrderWatchListener` 移至 agent 的 `service.agent.impl`；
`MerchantStats*` 移至 platform 的 `service.report` / `mapper.report`，见 architecture §3.2。）
（2026-12-19 目录分层重构（D67）：`app.common` 拆分——properties / cache / event / security / util
并入 `itsmygo-common` 的 `common.properties` / `common.cache` / `common.event` / `common.security` /
`common.util`，`StorageService(Impl)` 从 common 模块遗留的 `service.common` 移至 `common.storage`；
依赖业务层的组件归入 app 的 `service.impl` / `mq` / `task` / `runner` / `listener` / `cache` /
`event` / `security`；买小购运行时类保留在 app 的 `agent` 包。`controller` / `mapper` / `task` /
`service` + `service.impl` 与 model 的 `pojo.dto` / `pojo.entity` / `pojo.vo` 全部按技术层平铺。）
（2026-12-19 分层收口（D68）：app.common 的业务配置移 app `properties`、业务缓存移 app `cache`，
common 只留通用设施；`service.impl` 只留接口实现，协作类移 `service.support`；监听 / MQ / 调度 /
启动初始化 / 测试分别收口到 `listener` / `mq` / `task` / `runner` / `integration`；model 去掉 `pojo`
层改 `dto` / `entity` / `vo` / `enums`；controller 按访问面分 `admin` / `merchant` / `internal` / `api`；
agent 分 `client` / `support`，见 architecture §3.2 与 decisions D68。）
（2026-12-19 缓存边界（D70）：`common.cache` 只留通用 Cache-Aside（`RedisCacheHelper`），`RedisLock`
移 `common.lock`，Redis key 前缀与 `redisKey()` 收归 `CommonConstants`；业务缓存统一收口到 app
`cache`（新增 `ProductCache` / `CategoryTreeCache` / `AuthIdentityCache`），业务服务不再直接调用
`RedisCacheHelper` 或手拼 key，见 architecture §3.2 与 decisions D70。）

**R1 订单创建拆分**：`OrderCreationService.doCreate` 保留编排，拆出
`requireAddress` / `buildCheckoutPlan`（校验 + 分店 + 券） / `reserveStock`（按 skuId 排序预扣） /
`selectedCartItemIds` / `persistOrders`（订单 + 明细快照） / `finishCheckout`（MQ 或同步结算）；
事务回补、错误文案与返回结构不变。
（2026-12-10 更新：`OrderServiceImpl` 进一步按职责拆成 9 个类，见 §3.7；
`AfterSaleServiceImpl` 同样拆成门面 + 6 个职责类，见 §3.35）

**R2 智能体动作拆分**：`AgentActionServiceImpl` 从 1,208 行降到约 376 行，只保留
prepare/update/reprepare/confirm/cancel/list；抽出 `AgentActionSupport`（视图/幂等/JSON/地址）、
`AgentOrderDraftBuilder`、`AgentRefundActionService`、`AgentUrgeActionService`（冷却、Redis 锁、
催办事件）。行为与文案保持原样。

**R3 订单状态标签单一来源**：`Order` 增加非数据库列 `statusLabel`
（`@TableField(exist=false)`）；管理端/商家端分页结果由 `fillStatusLabels` 填充；前端
`Order` 类型加 `statusLabel?`，列表显示 `row.statusLabel || row.status`；`orderStatus.ts`
只保留 tag 映射与筛选选项，删除重复中文 label。

**T5 前端测试**：引入 Vitest + jsdom + `@vue/test-utils`；`frontend/vitest.config.ts`
（jsdom、`@` 别名、`src/**/*.spec.ts`）；首批 3 个 spec 共 11 条，覆盖订单状态 tag/筛选、
`v-permission` 显隐、登录态 localStorage 读写与坏数据清理。根 `npm run test:web` 转发
`frontend` 的 `test:run`。

**验证**：后端全量 **357 条**通过（CI 353，跳过 4 条 MinIO）；前端 Vitest **11 条**通过；
`type-check` / `build` 通过。

### 3.53 商品卡穿插到推荐文字之间（2026-11-09）

**问题**：客服回答正文推荐 5 款商品时，商品卡全部堆在文字末尾，看不出卡片对应哪条推荐；
且 rag_helper 侧因先截断再对账只下发 1 张（修复见 rag_helper HANDOFF §3.82）。

**前端实现（`AgentChatPanel.vue`）**：
- 新增 `messageBlocks(message)`：按行扫描 `/product/(\d+)` 或商品名；命中后不立即出卡，
  先攒这一款后续的介绍文字，遇到下一款商品时再 flush「文字块 → 对应卡片」，
  保证卡片跟在完整介绍之后；未被正文引用的卡片收尾为一组 `.product-grid`。
- 模板改为 `v-for` 渲染 `text | card | cards` 三种块；文字块单独挂 `.markdown-body`，
  避免 Markdown 的 `a` 样式把商品卡「查看详情」白字覆盖成粉底粉字。
- 拆块会打断有序列表编号，渲染前把行首 `^(\s*)(\d+)\.(\s)` 转义为 `$1$2\.$3`；
  卡片容器 `.product-inline` 固定 240px，保持窄卡不拉满整行。

**验证**：真实浏览器查询「推荐5款打印机，每款都给出链接」→ DOM 序列为
文字 1 → 卡 1 → … → 文字 5 → 卡 5 → 收尾文字，`inlineCards=5`、`gridCards=0`；
每款商品正文有 2 句以上卖点/场景介绍；卡内按钮文字正常；`npm run build` 通过。

### 3.54 历史回放商品卡按轮次独立去重（2026-11-09）

**问题**：用户在历史会话里看到「文字与商品不对应，而且还会漏掉商品卡片」。前端 `loadHistory` 用
一个跨消息的 `seenProductIds` 去重，导致后面轮次推荐里与前面重复的商品整张卡被丢掉，但正文仍
保留该商品介绍，出现「有文字没卡、后一张卡顶到前一条商品」的错位。

**修复**：
- 新增 `frontend/src/components/chat/productCards.ts` 的 `dedupeProductCards(products)`：
  每次调用新建 Set，只在单条消息内按 `productId` 去重，跨消息互不影响。
- `loadHistory` 改为 `dedupeProductCards(item.products || [])`；实时 `final` 事件也复用该函数，
  再叠加购买意图的 `existingProductIds` 过滤。
- 新增 `productCards.spec.ts`：同一条消息内重复商品只留一张；两轮各自去重，第二轮不会被第一轮
  吞卡（防止回退成全局 Set）。

**验证**：历史会话 `e8c35cca80ed4e0c98a55220030c4f35` 最后一条回答正文 6 款商品，修复前只渲染
4 张卡（缺 1722、1738），修复后 DOM 序列为「文字 1 → 卡 1 → … → 文字 6 → 卡 6」共 6 张；
Vitest 13/13、`npm run build` 通过。

### 3.55 流式执行过程只显示中文动作（2026-11-10）

**问题**：流式执行过程暴露工具名与参数，例如 `工具 · search_products · {'keyword': ...}`。

**修复**：
- agent 侧已改为只下发中文动作（见 rag_helper HANDOFF §3.85）：`agent` 为执行主体名字
  （买小购 / 产品知识库智能体 / 商品导购智能体 / 订单服务智能体），`detail` 为「查询在售商品」「推荐商品」等；
  `result` 固定「已完成」；表单为「整理表单信息」。
- 前端 `AgentChatPanel.vue` 删除 `TRACE_LABELS` 与「label · agent · detail」拼接；
  `traceLine` 统一渲染成「{子智能体名字}正在…」的口吻：tool/delegate→「{名字}正在{动作}」、
  result→「{名字}已完成一步」、node→「{名字}正在{节点名}」、reply→「买小购正在生成回复」、
  form→「买小购正在整理表单信息」。
- 新增 `safeTraceDetail`：旧历史里若 `detail` 是 JSON/参数形状（含 `{}[]"'=`）或超过
  24 字（整段任务说明）则隐藏；`safeTraceActor` 只放行四个已知名字，旧标签「产品资料检索」
  「商品推荐」映射到产品知识库智能体 / 商品导购智能体。

**验证**：真实 gRPC 流式查询 trace 序列只含中文动作，工具名/参数禁词命中为空；
`npm run build` 通过、Vitest 13/13。

### 3.56 平台政策持久化与知识库分库（2026-11-10）

**目标**：政策（用户协议 / 隐私 / 退换货与售后 / 商家规范）从“前端直接读 Markdown”升级为
可持久化、可供 agent 检索的正式知识；管理端知识库按知识库类型分页签查看。

**后端**：
- `V39__platform_policy.sql` 新建 `platform_policy`（`policy_key` 唯一、`title/category/version/status/content_md/effective_at`）
  与 `platform_policy_section`（`policy_id/section_no/heading/content`，`unique(policy_id, section_no)`）。
- `PlatformPolicyParser` 统一 Markdown 解析（H1 标题、`##`/`###` 章节、标题前正文归「总则」），
  Seeder 与管理端上传共用；`PlatformPolicySeedRunner`（`ApplicationRunner`）首次启动从
  `classpath*:policies/*.md` 入库，已有政策时跳过，避免重启覆盖管理端修改。
- `GET /api/policies`、`GET /api/policies/{policyKey}` 公开只读；`SecurityConfig` 放行 GET。
- 管理端上传 `POST /api/admin/knowledge/upload` 增加 `knowledgeBase=policy` 与
  `policyKey`：政策只接受单个 `.md`，Java 先 `PlatformPolicyParser.parse` +
  `PlatformPolicyService.importMarkdown` 覆盖 MySQL 原文/章节，再带参数转发 8001
  重建 Milvus；政策不写产品文档去重记录。
- `itsmygo-app/pom.xml` 将 `docs/policies` 打进 classpath，`Dockerfile` 同步 `COPY docs/policies`。

**前端**：
- `Knowledge.vue` 改为单页 + `el-tabs`：产品文档知识库（原上传/任务/文档表）、平台政策库。
- 平台政策 tab 左侧政策列表（标题/分类/版本/章节数），右侧章节详情；章节正文用
  `marked` + `DOMPurify` 渲染 Markdown（表格、列表可读）；只读，本期不做在线编辑。
- 平台政策 tab 增加上传区：选择目标政策 + 单个 `.md`，上传后 Java 先落库、再异步重建向量。

**测试**：`PlatformPolicyControllerTest`（列表/详情/章节排序）、`PlatformPolicyParserTest`
（Markdown 解析、章节号）、`AdminKnowledgeControllerTest`（产品上传 mock 参数 + 政策先落库
再同步）通过；全量测试见验证。

**验证**：Java 全量 **361 通过**；后端启动后 `/api/policies` 返回 4 份政策（12/15/13/10 章节）；
管理端 tab 切换正常，政策上传后 MySQL 章节更新、Milvus 命中测试章节，恢复原文后不再命中。

### 3.57 用户画像辅助导购与智能推广（2026-11-12）

**目标**：从真实订单/足迹/收藏/评价聚合用户偏好，给导购子智能体与智能推广共用；
不建画像表、不做 LLM 总结，只返回聚合结论。

**后端**：
- `GET /internal/agent/profile`（`X-Agent-Ticket`）→ `UserProfileView`；`UserProfileMapper`
  只统计已支付订单（`total_amount - refunded_amount` 净额）、Top 品类/品牌、价格带、
  足迹/收藏品类、平均评分；不返回订单号、地址、聊天原文。
- `UserProfileServiceImpl` 用 Redis `its-my-go:agent:profile:{userId}` 缓存 30 分钟；
  缓存读写异常回退实时聚合；无订单/足迹/收藏为 `coldStart=true`。
- DTO：`UserProfileView` + `CategoryPref/BrandPref/PriceBand`，行 DTO 供 MyBatis 映射。

**智能推广（2026-12-05 已移除）**：
- 原 `PromotionServiceImpl` 注入同一个 `UserProfileService`；代码已删除，
  画像服务继续服务导购子智能体。

**测试**：`AgentUserProfileTest` 3 条（聚合字段、冷启动、无票据/假票据 401）；
`PromotionServiceTest` 5 条（新增画像同品牌优先排序）；Java 全量 **365 通过 / 0 失败**。

### 3.58 活动中心与抽奖（`ActivityServiceImpl` / `LotteryServiceImpl`，2026-11-27；奖品下发 2026-11-28）

**目标**：活动是一等公民，抽奖只是 `type = LOTTERY` 的一种活动。活动中心展示全部活动卡片；
活动管理端统一管理活动 CRUD，抽奖奖项作为活动子资源；每个用户每个抽奖活动**每天**可抽 1 次，
多奖项按 `weight` 加权，奖品带实物图；中奖后券类自动到账、实物类走领取发货。

**数据**

- V40 建立活动 / 奖项 / 抽奖记录；V42 把主表 `lottery_activities` 改名 **`activities`**，
  增加 `type / description / primary_color / cover_image`；
- V41 给 `lottery_prizes` 增加 `image`（实物图）与 `weight`（中奖权重）；
- **V44**：
  - `lottery_draw_records` 增加 `draw_date`，唯一键改为
    `uk_activity_user_day (activity_id, user_id, draw_date)`（一人一天一次）；
  - `lottery_prizes` 增加 `prize_type`（`COUPON` / `PHYSICAL`）与 `coupon_id`；
  - `user_coupons` 增加 `source`（`CLAIM` / `LOTTERY`）与 `source_id`（领券为 0，抽奖为记录 id），
    唯一键改为 `uk_user_coupon_source (user_id, coupon_id, source, source_id)`；
  - 新建 `lottery_prize_claims`（实物领取单，一奖一单，`uk_draw_record`）；
- **V46（签到宝箱）**：`lottery_draw_records` 增加 `draw_no`，唯一键改为
  `uk_activity_user_day_no (activity_id, user_id, draw_date, draw_no)` —— 基础机会 `draw_no = 1`，
  额外次数从 2 起；同时新建 `user_lottery_chances` 存额外次数余额（见 §3.59）；
- **V48（历史券类奖项修复）**：V44 之前的券类旧奖项迁移时统一默认 `PHYSICAL`，
  抽中后错误生成实物领取单、要求填收货地址；按「已绑券模板」或「与平台券模板完全同名」
  判定回填 `COUPON` 并补绑 `coupon_id`，同时给历史中奖记录补发券、清理未发货领取单
  （已发货的实物奖项保持原样，避免同一笔中奖既发实物又补券）；
- `lottery_prizes` / `lottery_draw_records` 的 `activity_id` 继续指向 `activities.id`；
- `lottery_draw_records`：
  - `uk_activity_user_day_no`：同一天同一顺位只能有一条记录的最终兜底；
  - `uk_prize_code (prize_code)`：奖券码全局唯一，谢谢参与写 NULL（MySQL 允许多个 NULL）；
  - 谢谢参与也写一条记录，保证「抽完扣次数」在 MySQL 里可追溯。

**Redis Set（除资格集合外，TTL = 活动结束 + 1 天，最少 60 秒）**

| Key | 用途 |
|---|---|
| `its-my-go:lottery:participants:{activityId}:{yyyyMMdd}` | 当天参与名单缓存（只表示基础机会已用）；TTL 2 天 |
| `its-my-go:lottery:prize-pool:{activityId}:{prizeId}` | 奖券码库存，`SPOP` 原子领奖 |
| `its-my-go:lottery:winners:{activityId}` | 中奖名单缓存 |
| `its-my-go:lottery:initialized:{activityId}:{prizeId}` | 奖池初始化标记 |
| `its-my-go:lottery:init-lock:{activityId}` | 初始化锁，防并发重复灌奖池 |

新增成员的 `SADD + EXPIRE` 放在一个 Lua 里，避免崩溃留下不带 TTL 的 key。
资格集合按天分 key、TTL 2 天，跨天自动失效，活动期内不用手工清理。

**奖池初始化**（`LotteryPrizePoolService`）

- 奖券码固定为 `LOT-{prizeId}-{seq}`；
- 先查 MySQL 里该奖项已中出的 `prize_code`，只把没发过的码 `SADD` 回 Redis，
  Redis 丢失后重建也不会重复发奖；
- 活动级 Redis 锁 + 双重检查：多个请求同时首次抽奖时只允许一个灌奖池，其余等标记出现；
- 管理端奖项列表也走同一初始化，`remainingStock` 取 Redis `SCARD`；Redis 不可用时返回 null。
- 管理端调库存走**差量调整**（`LotteryPrizePoolService.adjustStock`），不重建池：
  加库存把新序号的码 `SADD` 进池（`LOT-{prizeId}-{旧库存+1..新库存}`，一定没发过）；
  减库存从池里 `SPOP` 掉差额（已发的码抽中时就已出池，不会误删）；
  新库存小于已中出数量直接 400；池还没初始化过则不用动，下次初始化按新库存灌。

**抽奖流程**（`LotteryServiceImpl.draw`）

1. 校验活动存在、`type = LOTTERY`、`ACTIVE`、在开始 / 结束时间内；
2. 资格以 **MySQL** 为准：查当天最新一条记录（`latestRecord`）；
   - 没有记录：本次是基础机会，`draw_no = 1`；
   - 有记录：调用 `LotteryChanceService.tryConsume` 原子扣 1 次额外次数，扣不到说明今天已抽完，
     直接返回今天最新记录；扣到了则 `draw_no = 最新 draw_no + 1`；
3. 确保奖池初始化；
4. 在 `SCARD > 0` 的奖项里按 `weight` 加权选一个，`SPOP` 领奖券；选中的池子刚好被抢空就换下一个，
   全空则 `THANKS`；
5. `LotteryFulfillmentService.persistAndFulfill` 在**同一个事务**里：
   - 插入 `lottery_draw_records`（带 `draw_date` / `draw_no`）；
   - 中奖则发奖：券类 `CouponService.issueForLottery` 写一张 `source=LOTTERY` 的用户券；
     实物类写一条 `lottery_prize_claims`（`PENDING_ADDRESS`）；
   - 发站内通知 `LOTTERY_WIN`；
   - 任一环节失败整笔回滚；
   - `DuplicateKeyException` + 能查到同一 `draw_no` 的记录 → 本次消耗的额外次数退回、
     奖券放回池子，返回已落库的那条（幂等）；
   - 其他异常 → 额外次数与奖券都退回，让用户重试；
6. 成功后才写 `participants` / `winners` 缓存；缓存失败只记日志，不影响 MySQL 结果。
   注意 Redis 不再做「今天抽过没有」的快速短路 —— 有额外次数时它无法区分能不能再抽，
   所以每次抽奖固定查一次 MySQL 的当天记录。

**奖品下发**

- 券类奖品：管理端配置 `coupon_id`（必须是平台券、有效期覆盖活动结束）；
  中奖时按模板快照写 `user_coupons`，**不增加模板的 `claimed_count`**，因此不会因为
  领券中心领完而发不出；`source=LOTTERY` + `source_id=抽奖记录 id` 让同款券可以和
  领券中心领取的那张并存，多个活动同模板也互不挤占；
- 实物奖品：中奖生成 `lottery_prize_claims`，用户填地址（快照）后变 `PENDING_SHIPMENT`，
  管理端填运单号变 `SHIPPED` 并发通知；已发货后不允许再改地址；
- 顾客端「我的奖品」`/user/prizes`：券类显示券状态并可跳「我的优惠券」；
  实物显示领取状态、收货信息、运单号，待发货前可修改地址；填写/修改地址的弹窗
  会拉取收货地址簿，首次填写自动带出默认地址，可下拉切换，仍可手工编辑。

**为什么不是纯 Lua**：Lua 只能保证 Redis 内部原子，无法把 MySQL 插入一起放进事务；
所以采用「Redis 快挡 + MySQL 唯一键 + 失败补偿」，而不是「Redis 当唯一事实源」。

**加权抽奖**（`LotteryServiceImpl.pickWeighted`）：

- 每个奖项有 `weight`；总权重 = 候选奖项权重之和，`ThreadLocalRandom` 取 `1..total`；
- 按顺序累加权重，roll 落在谁的区间就选谁；小额券权重高、实物大奖权重低；
- 静态方法 `pickWeighted(candidates, roll)` 单独抽出来做区间边界单测；
- 前端转盘扇区等分只是视觉，真实概率完全由后端权重决定。

**接口**：管理端 10 个（活动列表 / 创建 / 编辑 / 状态、奖项查询 / 添加 / 编辑 / 删除、中奖记录、实物发货）；
顾客端 7 个（活动列表、活动详情、奖池、抽奖、今天的记录、我的奖品、填写收货信息）。
契约见 [api.md §28](api.md)。

**活动中心与管理端**

- `ActivityServiceImpl`：公开活动列表 / 详情，按开始时间倒序；`ActivityView` 带 `typeLabel / statusLabel`；
- `ActivityAdminServiceImpl`：活动创建 / 编辑 / 状态；创建时只接受已实现的 `LOTTERY` 类型；
- 抽奖子资源 `LotteryAdminService` 仍负责奖项；所有入口用 `ActivityType.LOTTERY` 校验类型；
  添加奖项时校验奖品类型与券模板（平台券、启用、有效期覆盖活动结束）；
- 奖项编辑：名称 / 图片 / 等级 / 权重 / 库存 / 券可改；库存差量同步 Redis 奖池；
  有中奖记录后奖品类型冻结（历史记录没有奖品快照），删除也拒绝（409）；
  删除奖项同时清掉它的 Redis 奖池与初始化标记；
- 活动中心 `/activities`：卡片展示封面、主色调、类型、状态（未开始 / 进行中 / 已结束）、起止日期；
  主色调作为卡片顶部色条、类型标签、按钮强调色；
- 管理端 `/admin/activities`：活动表格、创建 / 编辑、结束恢复、奖项配置（封面与奖品图走 `ImageUpload`，
  奖品可选实物 / 优惠券，奖项行可编辑 / 删除）、中奖记录抽屉（用户、奖项、时间、履约状态）与实物发货（填运单号）；
- 活动封面演示图放在 `frontend/public/activity/`（Unsplash，来源见该目录 `SOURCES.md`）；
- 旧 `/api/lottery/active`、`/api/admin/lottery/activities/**` 已删除。

**无限期活动（2026-11-30，V45 / D47）**

- `activities.end_at` 允许 `NULL`，表示从 `startAt` 起长期有效，直到管理端手动结束（`status = 2`）；
- 管理端活动表单加「无限期」勾选框：勾选后结束时间选择器禁用、提交 `endAt: null`；
  表格日期显示「长期有效」；
- 抽奖校验 `validateActive`、前端活动阶段 `activityPhase` / 抽奖状态 `resolveLotteryState`
  都把 `null` 视为不设结束时间；活动中心日期用 `formatActivityDate(null)` 显示「长期有效」，
  抽奖页不显示结束倒计时；
- 奖池 / 资格相关 Redis key 必须带 TTL，无限期活动统一用固定上限 365 天
  （`LotteryRedisStore.UNLIMITED_TTL_SECONDS`）；key 过期后按「初始化标记 + 已发奖券排除」
  机制重建，不影响正确性；
- 券类奖品的「有效期必须覆盖活动结束时间」校验对无限期活动跳过（券按自身有效期发放）。

**首页轮播（`ProductList.vue`，2026-11-30）**

- 静态运营 banner 保留在前，之后追加 `GET /api/activities` 中**进行中**的活动；
  筛选逻辑是 `utils/activity.ts` 的 `ongoingActivities` 纯函数（管理端状态 + 起止时间，带单测），
  顺序沿用后端开始时间倒序；
- 有封面用封面 + 左侧白色遮罩保证文字可读，没有封面用主色调渐变兜底；
  主色同时用于左侧色条与「类型 · 进行中」标签；
- 点击抽奖活动进入 `/lottery/:activityId`，其它类型与活动中心一致提示暂未开放；
- 活动接口失败静默降级为只显示静态 banner，不阻塞首页商品浏览。

**顾客端抽奖页（`Lottery.vue` + `LotteryWheel.vue`）**

- 路由 `/lottery/:activityId`，顶栏「活动中心」入口；当前活动与奖池匿名可看，抽奖 / 我的记录需登录；
- 页面状态由纯函数 `utils/lotteryState.ts` 决定：未开始 / 可抽 / 抽奖中 / 已抽 / 已结束；
  「已抽」只表示**今天**基础机会已用，跨天自动恢复可抽；签到宝箱有额外次数时仍为可抽，
  按钮显示「再抽一次」，转盘上方显示剩余次数（见 §3.59）；
- 转盘用 `conic-gradient` 画等分扇区，每个扇区放奖品实物图；优惠券空图用券图标兜底；
  最后一个扇区固定是「谢谢参与」；
- 点击中心按钮先调后端拿结果，再按结果计算目标角度，5 圈 + 4.8 秒 CSS 过渡停在指针处；
  `computeSpinRotation` 抽出纯函数做单测，`transitionend` + 5.2 秒兜底避免按钮永久禁用；
- 动画结束后才更新「我的记录」并弹结果窗，避免提前剧透；响应丢失时重新拉 `/me` 幂等兜底；
- 中奖弹窗按奖品类型引导：券类「去我的优惠券」，实物「去填写收货地址」；
- Hero 右侧抽奖小助手使用 `frontend/src/assets/lottery-mascot.webp`，
  原图是白底 WebP，用 `mix-blend-mode: multiply` 融入浅粉背景；
- 倒计时每秒刷新，卸载时清理定时器；移动端转盘缩放、图例 1~2 列。

**我的奖品（`views/user/Prizes.vue`）**

- 用户中心菜单 `/user/prizes`；分页展示中奖记录，券类显示券状态并跳「我的优惠券」；
- 实物类显示领取单状态、收货快照与运单号；未发货前可填写 / 修改地址（对话框校验手机号）；
  已发货后只能查看。

**测试**

- `ActivityAdminControllerTest`：活动创建 / 列表 / 编辑 / 时间校验 / 未知类型 / 404 / 结束活动拒加奖 / 403；
- `LotteryDrawControllerTest`：重复抽幂等、谢谢参与扣次数、库存不超发、我的记录、
  结束活动拒绝、活动不存在、匿名可看活动中心 / 详情 / 奖池但不能抽、多个活动列表；
- `LotteryPrizeFulfillmentTest`：券类中奖自动发券且与领券中心同款券并存、实物领取单
  「填地址 → 发货 → 用户可见运单号」、他人领取单 404、跨天可再抽；
- `LotteryDrawConcurrencyTest`：20 个用户并发抢 5 份奖品，恰好 5 个 WIN、15 个 THANKS，
  MySQL 20 条记录、5 个不同奖券码；
- `LotteryServiceImplTest`：加权区间边界 2 条；
- 前端 `lotteryState.spec.ts`：状态机 8 条 + 倒计时格式 3 条 + 转盘角度 3 条；
  `activity.spec.ts`：活动阶段 6 条 + 文案 1 条 + 日期格式 2 条 + 首页轮播筛选 3 条。

**验证**：Java 全量 **403 通过 / 0 失败 / 0 跳过**；其中活动 / 抽奖核心用例 28 条
（活动管理、抽奖、奖品下发三个测试类）。前端 Vitest **64 条通过**。

### 3.59 签到系统与招财树宝箱（`CheckinServiceImpl` / `CheckinRedisStore`，2026-11-30，V46 / D48–D51）

**目标**：每日签到攒能量，能量按自然月累计；招财树上挂 5 档宝箱，能量达到门槛后摇下来开奖。
奖励支持优惠券（含新增的折扣券）与额外抽奖次数；宝箱配置由管理端维护，全站一套。

**能量规则**

- 工作日签到 +10，周末签到 +20；按**自然月**累计，每月 1 号从 0 重新算；
- 能量不落表，由「本月已签到的日期」按上述规则实时推算（日期 → 能量是确定函数），
  这样位图与 MySQL 记录都能算出同一个结果，不会出现两处口径不一致；
- 宝箱每月每个用户只能领一次，能量不因领取而扣减。

**数据**

- `checkin_records`：`(user_id, sign_date)` 唯一，`energy` 记录当次签到能量（当前规则下为 10 / 20），
  是签到事实源；
- `checkin_chests`：全局宝箱配置（`level` 唯一、`energy_threshold`、`enabled`）；
- `checkin_chest_rewards`：一个宝箱多条奖励，`reward_type = COUPON / LOTTERY_CHANCE`，
  `coupon_id`（券类）与 `amount`（券张数固定 1，抽奖次数 1–99）；
- `checkin_chest_claims`：`(user_id, claim_month, chest_id)` 唯一，`claim_month = yyyy-MM`，
  防同月重复领取；
- `user_lottery_chances`：`user_id` 主键、`balance` 额外抽奖次数，签到宝箱发放，长期有效；
- V46 预置 4 张内部券（`visible = 0`，不出现在领券中心）与默认 5 档宝箱
  （50 / 100 / 150 / 200 / 300 能量），新增权限码 `admin:checkin:view` / `admin:checkin:manage`
  （映射到 SUPER_ADMIN / OPERATOR）。

**Redis Bitmap**（`CheckinRedisStore`）

| Key | 用途 |
|---|---|
| `its-my-go:checkin:{yyyyMM}:{userId}` | 本月签到位图：第 1 天 = bit 0，第 31 天 = bit 30 |

- 写入用 `SETBIT + EXPIRE` 的 Lua 一次性完成，TTL 到**次月 8 号**（覆盖月初跨月对账），最少 60 秒；
- 读取用一个 Lua 把当月每一天的 `GETBIT` 拼成 `"0101..."` 字符串，一次往返拿全月；
- **MySQL 是事实源**：key 不存在时按 `checkin_records` 重建；key 存在但缺今天、
  而 MySQL 已有今天的记录（签到落库后写位图失败）时补一位；Redis 不可用时整体回退 MySQL 查询；
- 位图只影响「已签日期 / 能量」的读取性能，丢了随时能重建，不承担唯一性。

**签到流程**（`CheckinServiceImpl.sign`）

1. 向 `checkin_records` 插入 `(user, 今天, energy)`；`uk_user_date` 冲突即「今天已经签到过了」；
2. 写 Redis 位图；写失败只记日志（读取时会按 MySQL 补位）；
3. 重新计算总览返回，前端能量与日历立刻刷新。

**总览**（`overview`）

- `signedDays` 来自位图（或重建），`signedToday` 判断今天是否在集合里；
- `energy` = 各已签到日期能量之和；`todayEnergy` 是今天签到可得 / 已得的能量；
- 宝箱按门槛升序，返回 `state`：`CLAIMED`（本月已领）> `CLAIMABLE`（能量够）> `LOCKED`；
  停用的宝箱不返回；
- 券类奖励的 `label` 取券模板名称，抽奖机会固定「抽奖机会」。

**开箱流程**（`openChest`，`@Transactional`）

1. 宝箱存在且启用；本月能量 ≥ 门槛；
2. 插入 `checkin_chest_claims`；唯一键冲突即「本月已经领取过这个宝箱」；
3. 遍历奖励发放：`COUPON` → `CouponService.issueForCheckin`
   （来源 `CHECKIN`、`source_id = 领取记录 id`）；`LOTTERY_CHANCE` →
   `LotteryChanceService.add`（`balance = balance + amount` 原子累加）；
4. 发奖失败整笔回滚，领取记录一起撤销，用户可重试；
5. 返回最新总览。

**优惠券：折扣类型（D49）**

- `coupons` / `user_coupons` 增加 `discount_type`（`AMOUNT` / `RATE`）与 `discount_rate`，
  用户券在领取时快照，模板后改不影响已领；
- 下单结算按店铺分组：`RATE` 的减免 = `店铺小计 × (1 - 折扣率)`，`HALF_UP` 保留 2 位，
  上限不超过店铺小计；`AMOUNT` 维持原逻辑（`min(减免金额, 店铺小计)`）；
- 管理端建券可选满减 / 折扣，折扣率 0–1（0.70 = 7 折）；已有用户领取后类型与金额条款冻结；
- `visible = 0` 的内部券不进入领券中心，`claim` 接口显式拒绝直接领取，只能由宝箱 / 抽奖发放；
- 前端 `utils/coupon.ts` 统一格式化：满减显示 `¥金额`，折扣显示「7 折」。

**额外抽奖次数（D50）**

- `user_lottery_chances` 以 MySQL 为准：`tryConsume` 用条件更新
  `balance = balance - 1 WHERE user_id = ? AND balance >= 1`，并发下不会超发；
- 抽奖 `draw_no`：基础机会 = 1；有额外次数时取当天最新 `draw_no + 1`，唯一键兜底；
- 接口 `/api/lottery/{id}/me` 返回 `extraChances`；前端 `resolveLotteryState` 在
  「今天抽过 + 还有额外次数」时仍允许继续抽，转盘按钮显示「再抽一次」；
- 额外次数所有抽奖活动通用，长期有效（不随月清零）。

**管理端宝箱配置（D51）**

- `GET /api/admin/checkin/chests`：全部宝箱（含停用）与奖励明细；
- `PUT /api/admin/checkin/chests/{id}`：改门槛 / 启停，奖励组合**整体替换**（先删后插）；
- 校验：券类奖励必须选**平台券**、数量固定 1 张、同一宝箱不能重复配置同一张券；
  抽奖机会数量 1–99；一个宝箱最多 5 条奖励；
- 写操作进审计 `CHECKIN_CHEST_UPDATE`；权限码 `admin:checkin:view` / `manage`。

**前端**

- `/checkin`（`views/Checkin.vue`）：整页做成「天空草原」场景（`sky-stage`：天空渐变 + 云朵柔光 +
  太阳光晕 + 底部草坡），标题居中、右上角是白色能量卡（本月能量 / 已签天数 / 进度条 / 签到按钮，
  签到成功按钮迸出 10 颗金币粒子并飘 `+N`）；中间招财树，下方白色本月日历（周一开头，已签金币标记、今天描边）；
- 素材（来源见 `frontend/public/checkin/SOURCES.md`）：`tree.webp` 是用户提供的豆包生成招财树插画，
  已按「蓝通道主导」提取 alpha 蒙版抠成透明底（1024×1024），直接叠在场景天空渐变上；
  整棵树轻微摇摆，树上撒 6 颗闪烁金币；
- 宝箱是 `components/checkin/Chest.vue` 的内联 SVG 卡通金箱（木纹箱体 + 金色包边 + 锁扣 + 红绳结），
  不依赖外部图片；状态用 CSS 滤镜区分：锁定降饱和变暗、可领金色光晕呼吸、已领褪色；
- 开箱动画状态机 `idle → shaking → falling → landed → opening → reward`：
  1. 点击可领取宝箱：树上宝箱摇晃 0.56s；
  2. 从树上位置固定定位出现，用 CSS 过渡飞到屏幕中央并放大 2.4 倍（`--fly-x / --fly-y` 由点击时
     `getBoundingClientRect` 计算），落地回弹；
  3. 用户点击居中的宝箱才调用开箱接口，SVG 箱盖绕左侧铰链翻开 104°，箱口透出金光、
     光柱升起并飘出 3 颗星光；
  4. 奖励面板弹出，列出奖励并可跳「我的优惠券」或「活动中心」；
  - 接口失败统一由 http 层提示，动画收起并重新拉总览；
- 顶栏新增「签到有礼」入口（`App.vue`），登录可见；管理端新增 `/admin/checkin` 菜单。

**测试**

- `CheckinControllerTest`（10 条）：总览预置 5 档宝箱与状态、签到与重复签到、能量金额、
  未解锁宝箱拒绝、开箱发券且同月只领一次、Redis 位图优先读 + 删除后按 MySQL 重建、
  内部券禁止直接领取、管理端改门槛 / 奖励、券类奖励校验、顾客 403、未登录 401；
- `LotteryDrawControllerTest.extraChanceAllowsSecondDrawSameDay`：基础机会 → 额外次数 →
  `draw_no` 1、2 两条记录，次数耗尽后重复抽不再新增；
- `OrderCouponTest.rateCouponDiscountsByPercentage`：7 折券对 100 元商品减 30、实付 70；
- 前端 `checkin.spec.ts`：工作日 / 周末能量、月历补位、整月能量合计；
  `coupon.spec.ts`：满减 / 折扣文案与格式化；`lotteryState.spec.ts` 增加额外次数 2 条。

### 3.60 数据报表导出（`ReportServiceImpl` / `DataReportMapper` / `ReportProvider`，2026-11-30，V47 / D52）

**入口与权限**

- 管理端：`GET /api/admin/reports/{type}` 预览、`GET /api/admin/reports/{type}/export` 导出；
  类级 `@PreAuthorize("hasAuthority('admin:report:view')")`，导出方法覆盖为
  `admin:report:export`；
- 商家端：`GET /api/merchant/reports/{type}`、`/export`，`/api/merchant/**` 先由
  `SecurityConfig` 限制 `hasRole("MERCHANT")`，控制器再用 `CurrentUser.isMerchant()` 兜底；
- V47 新增 `admin:report:view` / `admin:report:export`，映射给 `SUPER_ADMIN` / `OPERATOR` /
  `FINANCE`，`CUSTOMER_SERVICE` 不分配；
- `ReportScope`（`admin` / `merchantId`）由控制器构造，`ReportServiceImpl` 统一把
  `merchantId` 收敛为「商家端登录态本店」或「管理端 query 筛选」，商家端请求里的
  `merchantId` 参数不生效。

**报表提供者（D52）**

```
ReportProvider.data(scope, query, limit) -> ReportData(title, headers, rows)
  SalesSummaryProvider / ProductSalesProvider
  MerchantSummaryProvider / AfterSalesSummaryProvider
```

- `ReportServiceImpl` 负责：类型解析、日期校验（必填、from ≤ to、跨度 ≤ 366 天）、
  `groupBy` 校验、商家端禁止商户经营汇总、`ReportData` 取数、预览截前 200 行、
  导出 `MAX_ROWS = 5000`；
- 行值保留原始类型：计数 `Long`、金额 `BigDecimal`、日期 / 文本 `String`；
  CSV 与 Excel 共用同一份 `ReportData`，Excel 里金额是可求和的数字；
- `ReportFormatUtils` 统一金额 `setScale(2, HALF_UP)` 与空值处理；按日报表在内存里补齐
  区间内每一天（无数据为 0）。

**口径实现**

| 报表 | 关键 SQL / 规则 |
|---|---|
| 销售汇总 | `dailyPaidSales` 按 `paid_at` 汇总已支付集合；`dailyCreatedOrders` 按 `created_at` 排除 `CREATING` / `CREATE_FAILED`；`dailyRefunds` 用 `UNION ALL` 合并「售后单 `refunded_at`」与「旧整单退款 `refund_handled_at`」，后者 `NOT EXISTS` 售后单避免重复；客单价 = 成交额 ÷ 支付订单数 |
| 商品销售 | `order_items JOIN orders` 按 `merchant_id + product_id + sku_id` 聚合；商品名 / 规格取快照 `MAX`（不因改名拆行）；退款 `LEFT JOIN` 已退款售后明细；当前库存 `MAX(product_skus.stock)`；旧整单退款没有订单项维度，不计入 |
| 商户经营汇总 | 以 `merchants` 全表为驱动，分别聚合下单数 / 支付数 / 成交额 / 退款额 / 售后单数 / 当前在售商品数；按成交额降序；仅管理端 |
| 售后汇总 | 按 `after_sales.created_at` 归集；已退款金额取这批申请中 `status = REFUNDED` 的 `refund_amount`；`groupBy=day` 补零、`groupBy=merchant` 按店铺聚合（仅管理端，只输出区间内有售后单的店铺） |

**导出实现**

- `ReportExporter` 接口 + `CsvReportExporter` / `ExcelReportExporter`；
- CSV：UTF-8 BOM（`EF BB BF`）+ `\r\n`，逗号 / 引号 / 换行按 RFC 4180 转义；
  文本字段以 `= + - @` 开头时前置单引号，防 Excel 公式注入，数字字段不受影响；
- Excel：EasyExcel 4.0.3 写 `.xlsx`，`LongestMatchColumnWidthStyleStrategy` 自适应列宽；
  head 为 `List<List<String>>`，行值原样写入；
- 文件名 `{type}_{dateFrom}_{dateTo}.{ext}`（ASCII）；`Content-Disposition: attachment`；
- 两种格式都在请求线程内生成 `byte[]`，不落盘、不建任务表；单次上限 5000 行。

**数据库与索引（V47）**

- 只加权限码与查询索引，不改表结构：
  `orders(paid_at)`、`orders(created_at)`、`after_sales(refunded_at)`、
  `after_sales(created_at)`；
- 报表不缓存：管理端低频只读，统计必须反映最新交易；不引入 Redis 报表缓存。

**前端**

- `views/reports/Reports.vue` 由管理端 `/admin/reports` 与商家端 `/merchant/reports` 复用，
  按 `route.path` 判断 scope；
- 页签：销售汇总 / 商品销售 / 商户经营（仅管理端）/ 售后汇总；日期默认最近 30 天；
  管理端可选店铺，售后页签可切换按日 / 按店铺；
- 表格按后端 `headers` 动态渲染；金额列前端 `toFixed(2)`；显示总行数、预览行数与
  5000 行上限提示；
- 导出按钮按 `admin:report:export` 显隐（商家端不接 RBAC）；沿用 `api/http.ts` 的
  `download`（带鉴权头 + blob 下载）；
- 改筛选条件但未点「查询」时清空预览，导出按钮禁用，避免预览与导出条件不一致。

**测试**

- `DataReportControllerTest`（7 条）：销售汇总日聚合（下单 / 支付 / 成交 / 退款 / 客单价）、
  商品销售 SKU 聚合与退款、商户经营汇总、商家数据隔离与越权、售后汇总按日 / 按店铺、
  日期校验与 200 行预览上限、CSV BOM + 表头 + 内容、Excel 用 POI 读回校验、非管理员 403；
- 全量后端测试数见 HANDOFF §1；前端 `vue-tsc` 通过。

**已知边界**

- 超过 5000 行直接截断，页面提示「已达导出上限」；要支持更大数据量需改异步任务；
- 商品销售 / 售后明细不含旧整单退款（旧接口没有订单项维度）；
- 商品名 / 规格是订单快照，改名后取区间内快照最大值，可能与当前商品名不一致；
- 报表只读，不写审计（与现有订单导出行为一致）。

### 3.61 会话记忆边界与删除会话（2026-12-06，D54）

**会话内上下文与会话隔离**

- 主 agent 的检查点 `thread_id = session_id`（rag_helper implementation §7.4），
  同一会话 n 轮共享上下文；长会话由 `SummarizationMiddleware` 压缩（40 条触发、
  保留 20 条），仍属于同一会话。
- 跨会话没有记忆：agent 侧 `chat_message.user_id` + `chat_session` 归属，
  Converse / Stop / GetHistory / DeleteSession 先 `ensure_session_owner`；
  ListSessions / GetHistory 按 `x-user-id` 过滤；Java 侧 `agent_sessions` 再过滤一次。
- 回忆类问题（「我刚才让你推荐什么了」）在 rag_helper 的导购守卫里用 `_RECALL_RE`
  排除，不触发商品检索；提示词要求只依据本会话历史回答。

**删除会话链路**

```
DELETE /api/agent/sessions/{sessionId}
  → AgentChatServiceImpl.deleteSession
      1. requireOwned(sessionId, userId)           # 越权一律 404
      2. activeStreams 含该会话 → 429              # 正在回复中
      3. gateway.deleteSession(userId, sessionId)  # gRPC DeleteSession
      4. AgentActionMapper.cancelPendingBySession  # PENDING_CONFIRM → CANCELLED
      5. 删 agent_sessions 归属行（同一事务）
```

- gRPC `DeleteSession`（proto additive，两仓库同步）：agent 侧 `clear_history`
  （删 `chat_message` + `chat_session` 归属行）+ `delete_session_checkpoints`
  （session 线程 + `query_runs` 反查的旧 run 线程）；`query_runs` 保留
  （内部审计 / 知识缺口报表），不回显给用户。
- 先查归属再查 `activeStreams`：越权请求不能从返回码推断「这个会话存在且正在回复」。
- agent 删除失败（gRPC 非 OK）返回 500，不动 Java 数据；agent 侧删除是幂等的，
  用户重试即可。会话本来没有消息时 agent 返回 `deleted=false`，接口仍返回 200。

**前端（`AgentChatPanel.vue` + `stores/agentChat.ts`）**

- 2026-12-06 起，消息 / 会话 / 动作 / 删除等状态与方法在应用级 `stores/agentChat.ts`，
  `AgentChatPanel` 只做视图；下面的恢复规则由 `store.init()` 在面板挂载时执行，
  已恢复过一次后再次挂载不会重拉历史覆盖进行中的对话。
- 「历史」改为 popover 列表：每行选择会话 + 删除按钮；当前会话正在流式时删除按钮禁用；
  删除前 `ElMessageBox.confirm` 二次确认，删除后从列表移除并 `refreshSessions()`，
  删的是当前会话则 `newSession()`。
- 「新会话」状态：localStorage `its-my-go:agent-session-new:<userId>` 标记用户显式新建；
  `init()` 见到标记不恢复任何旧会话；`start` 事件（拿到真实 sessionId）或从历史
  选择会话时清除标记。修复「点新会话 → 离开 `/agent` → 再回来又恢复旧会话」。
- 当前会话 id 仍存 `its-my-go:agent-session:<userId>`。
- **切页面不中断**：面板卸载不 abort / Stop，流式请求在 store 里继续；登出 `reset()`
  才中止（见 D55 与 §3.18「停止与取消」）。

**测试**

- `AgentControllerTest`：成功删除（gateway 调用 + 归属行删除 + 待确认动作 CANCELLED）、
  他人会话 404、流式中 429、agent 失败 500；rag_helper `test_session_delete.py`
  覆盖只删目标会话 / 清理调用 / 越权拒绝。
- 联合栈浏览器实测：新会话跨页面重挂载保持空白；历史列表删除当前会话 → 确认弹窗 →
  DELETE 200 → 列表刷新、面板回到新会话；删除后 `GET /api/agent/history` 返回 404
  「会话不存在」；取消删除时会话保留。

### 3.62 订单列表「退款/售后」范围（2026-12-06，D58）

**问题**：售后单独立建模（§3.35 / D16）后，申请售后不会改订单状态（例如订单 838
仍是「待收货」，售后单「待审核」），而顾客端「退款/售后」标签此前只按订单状态
`REFUNDING,REFUNDED` 筛，导致有售后单的订单在这个标签下「看不见」。

**实现**：

- 接口：`GET /api/orders` 新增 `scope=after-sale`（`OrderController` →
  `OrderService.pageForCustomer(..., scope)`）。SQL 条件：
  `status IN ('REFUNDING','REFUNDED','AFTER_SALE')` **或**
  `EXISTS (SELECT 1 FROM after_sales a WHERE a.order_id = orders.id AND a.status IN (...))`。
  传 `scope` 时忽略 `status`；其他标签行为不变。
- **有效售后单** = `PENDING_REVIEW` / `WAITING_RETURN` / `RETURN_SHIPPED` / `REFUNDED`；
  `REJECTED` / `CANCELLED` 不算（售后未成立，只在「我的售后」留档）。
- **订单状态保持单值**：列表以 `OrderView.afterSale {status, statusLabel} | null` 附带
  售后单摘要（仅列表接口带值，详情为 null，详情页已有「售后记录」区块）。初版不改
  `orders.status`，D59（§3.63）起售后申请会把订单切到新增的 `AFTER_SALE`；本节的
  scope 条件与 `afterSale` 摘要继续保留：前者兼容上线前未切换状态的存量单，
  后者让列表标出售后单细分状态。
- 批量：`AfterSaleService.effectiveStatusesByOrder(orderIds)` 每页一次查 `after_sales`，
  按「进行中优先、同优先级取最新」挑选；订单模块经服务契约取值，不直接访问售后表，
  避免 N+1 与跨模块耦合。
- 前端 `Orders.vue`：`aftersale` 标签改为传 `scope: 'after-sale'`；卡片在订单状态旁
  显示小标签：进行中 →「售后中 · {售后单状态}」，仅已退款 →「售后已退款」，
  订单本身 `REFUNDED` 时不重复标。

**验证**：`AfterSaleControllerTest` 新增 2 条（`SHIPPED` + 待审核售后单出现在
`scope=after-sale` 且带 `afterSale`；撤销后消失；`REFUNDING` 订单仍出现且
`afterSale=null`），`OrderControllerTest` 33 条、前端 Vitest 77 条全绿；浏览器实测
`/user/orders?tab=aftersale` 显示订单 838（待收货）+「售后中 · 待审核」。

### 3.63 售后申请切换订单状态（2026-12-06，D59）

**问题**：§3.62 / D58 只让列表「能看见」售后单，订单状态仍停在 `SHIPPED` 等原状态，
用户看到的是「待收货」而不是「售后中」。用户明确要求：售后申请后**订单状态本身**
要切换，订单任何时刻只有一个状态。

**状态机**（`OrderStatus`，`canTransitionTo` 单点维护）：

- 新增 `AFTER_SALE("售后中")`。
- 进入：`PAID` / `SHIPPED` / `COMPLETED` → `AFTER_SALE`（申请仅退款或退货退款时）。
- 离开：`AFTER_SALE` → `REFUNDED`（整单退完）或 → `PAID` / `SHIPPED` / `COMPLETED`
  （售后全部结束但未整单退款，恢复申请前状态）。
- 旧整单退款 `REFUNDING` 不动：它与新售后互斥（新入口一律走售后单）。

**实现**（`AfterSaleApplyService` / `AfterSaleStateService` / `AfterSaleReviewService`，未新增表 / 字段）：

- `apply`：校验从 `OrderConstants.isRefundable(status)` 放宽为 `canApplyAfterSale`（原状态或
  `AFTER_SALE`，售后中可对其他订单项继续申请）；退货退款的「已发货」校验同样接受
  `AFTER_SALE`。插入售后单前调用 `markOrderAfterSale(order)`：
  - `compareAndSetStatus(id, 当前状态, AFTER_SALE)` 乐观锁 CAS，失败说明状态已被改，
    抛 `BizException(BAD_REQUEST, "订单状态已变化，请刷新后重试")`；
  - CAS 成功后把 `status_before_refund` 写成**申请前状态**（复用旧整单退款同一列，
    两者互斥不会冲突）；再次申请（已是 `AFTER_SALE`）不改写，保留最原始状态；
  - 发 `OrderStatusChangedEvent`，通知 / 关注回访等监听方照旧生效。
- `restoreOrderStatusAfterSale(order)`（撤销 / 驳回 / 退款执行结束后调用）：
  1. 查该订单是否还有进行中的售后单（`PENDING_REVIEW` / `WAITING_RETURN` /
     `RETURN_SHIPPED`），有则保持 `AFTER_SALE` 不动；
  2. 没有则读 `status_before_refund` 作为恢复目标，非「已支付」类状态（异常数据）
     只记 warn、不恢复；
  3. `compareAndSetStatus(id, AFTER_SALE, 目标)` 成功才清空 `status_before_refund`
     并发 `OrderStatusChangedEvent`；CAS 失败说明并发方已处理，直接返回。
- 整单退完（`executeRefund` 判定全部订单项已退）走原有 `REFUNDED` 分支；部分退完
  （售后全部结束但未整单退款）走 `restoreOrderStatusAfterSale` 恢复。
- `cancel` / `reject` 在处理完售后单后，用 `selectByIdForUpdate` 加载订单再恢复，
  与退款执行的库存 / 券补偿保持同一事务。
- 跨模块：`AgentOrderWatchServiceImpl.validateWatchTarget` 的退款关注允许
  `REFUNDING` 或 `AFTER_SALE`（错误文案「没有进行中的退款或售后」）。
- 统计口径：所有「已支付订单」SQL 的状态集合加入 `AFTER_SALE`
  （`AdminDashboardMapper` / `AdminOperationsMapper` / `DataReportMapper` /
  `MerchantStatsMapper` / `ReportMapper` / `UserProfileMapper`）。

**前端**：

- `orderStatus.ts`：`AFTER_SALE` 标签 `warning`，筛选项「售后中」。
- 顾客端「买到的」标签状态集合加 `AFTER_SALE`；「退款/售后」仍走 `scope=after-sale`。
- `Orders.vue` 卡片小标签：订单已是 `REFUNDED` 不重复标；订单 `AFTER_SALE` 直接显示
  售后单状态（如「待审核」）；其余情况显示「售后中 · {状态}」（存量数据）。
- `OrderDetail.vue`：`AFTER_SALE` **不显示**「申请售后」按钮（2026-12-06 用户要求）；
  售后记录区块照常展示进行中的售后单。
- 催退款（`AgentUrgeActionService`）：`prepareRefund` 与执行时二次校验都允许
  `REFUNDING` / `AFTER_SALE`，`REFUNDED` 拒绝；`AFTER_SALE` 的商家通知文案把
  「当前状态：退款中」改为「当前状态：售后处理中」。催发货仍只允许 `PAID`。

**存量数据**：不回填。上线前已申请售后的订单状态保持原样，由 `scope=after-sale` 的
`EXISTS` 条件与「售后中 · 状态」小标签兼容；这些订单后续被驳回 / 撤销 / 退款完成时
`restoreOrderStatusAfterSale` 因状态不是 `AFTER_SALE` 直接返回，不会误改。

**验证**：`AfterSaleControllerTest` 15 条、`OrderControllerTest` +
`AgentOrderWatchTest` + `AgentControllerTest` 61 条、前端 type-check 与 Vitest 77 条
全绿；API E2E 订单 841 `SHIPPED → AFTER_SALE`（售后中）→ 出现在
`scope=after-sale` → 撤销恢复 `SHIPPED`；浏览器实测 `/user/orders?tab=aftersale`
订单 841「售后中 + 待审核」、存量订单 838「待收货 + 售后中 · 待审核」，详情页顶部
状态「售后中」。

### 3.64 AI 客服查售后与订单商品关键词（2026-12-06，D60）

**问题**：顾客给售后单号 `AS20261206171555617540` 问进度，客服只有订单查询工具，
把售后单号当订单号查不到，只能回「售后单号和订单号不在同一个查询里」并反复要订单号；
顾客说「打印机订单」时也没有按商品名找单的能力（订单查询只按订单号或取最近 N 笔）。

**实现（Java）**：

- 新内部契约 `POST /internal/agent/after-sales/query`（`AgentToolController`）：
  参数 `afterSaleNo` / `orderNo` / `status` / `limit`（默认 5，上限 10），票据鉴权、
  只查票据用户；响应 `AgentAfterSaleView`（售后单号、状态 / 类型标签、申请 / 退款金额、
  订单号、店铺、申请 / 审核 / 退款时间、驳回原因、退货单号、商品明细），
  刻意不含收货人 / 电话 / 地址。
- `AfterSaleService.findForAgent(...)` 提供查询契约，`AfterSaleQueryService.findForAgent` 用
  `lambdaQuery` 按 userId + 可选条件过滤、id 倒序取前 N 条；客服域不直接访问售后表。
- `POST /internal/agent/orders/query` 新增 `keyword`：`OrderService.findForAgent`
  5 参重载，用 `EXISTS (SELECT 1 FROM order_items oi WHERE oi.order_id = orders.id
  AND oi.product_name LIKE {0})` 过滤当前用户订单；keyword 走参数绑定，不拼 SQL；
  与 `orderNo` 同时传时订单号优先。
- 4 参 `findForAgent` 保留并委托 5 参，旧调用方不受影响。

**实现（rag_helper）**：

- 新工具 `query_after_sales(after_sale_no, order_no, status, limit)`（`after_sale.py` +
  `after_sale_query_service.py`），调内部接口并格式化为「售后单号 / 状态 / 类型 / 金额 /
  商品 / 进度时间」；工具描述明确「顾客给 AS 单号、问售后进度 / 退款到账时用」。
- `query_orders` 增加 `keyword`，传 Java `keyword`；工具描述说明「按商品名找单」。
- `order_guard`：`query_after_sales` 计入本轮已查工具，意图词补「售后」，重试指令
  区分订单 / 售后；`trace_labels` 加「查询售后」。

**验证**：`AgentToolControllerTest` 9 条（新增按商品名只查本人、按售后单号查本人 /
别人查不到 / 响应不含 PII），rag_helper 新增 3 条单测；全量测试见 HANDOFF。

### 3.65 AI 会话实时更新（2026-12-06，D61）

**问题**：回访消息由 agent 后台写入 Mongo，浏览器没有推送通道；聊天页只在每 10 秒轮询
（`AgentChatPanel` 的 `historyTimer`）与打开会话时加载，用户感觉「点通知 / 刷新才看到」。

**实现**：

- Java `AgentSessionEventService`：按 userId 维护 `SseEmitter` 列表
  （`ConcurrentHashMap<Long, CopyOnWriteArrayList<SseEmitter>>`）。`subscribe(userId)`
  注册并立即发 `connected`；`notifySessionUpdated(userId, sessionId)` 只推
  `session-updated` 信号（data 只含 sessionId，不含消息内容）；30 秒 `@Scheduled` 心跳、
  30 分钟连接超时；完成 / 超时 / 出错时移除。
- `AgentController` 新增 `GET /api/agent/events`（`text/event-stream`，当前登录用户），
  设置 `Cache-Control: no-cache` 与 `X-Accel-Buffering: no`。
- `AgentOrderWatchServiceImpl.deliver`：`deliverInternalEvent` 成功（gRPC 流结束 =
  agent 已把回访写入 Mongo）后调用 `notifySessionUpdated(watch.userId, watch.sessionId)`，
  再 `finishExecution`；通知失败不影响关注状态。
- 前端 `api/agent.ts` 新增 `subscribeAgentEvents(onSessionUpdated, signal)`：fetch +
  ReadableStream 解析 SSE（可带 Authorization，不用 EventSource），只认
  `session-updated`；`ChatCenter` 在客服页挂载时订阅，收到后
  `agentStore.refreshSessions()`，若 `sessionId` 等于当前会话再 `refreshHistory`；
  更新不属于当前会话时**不切换当前对话**，`ElNotification` 弹站内提示「另一个 AI
  会话有新消息」，点击 `router.push({ path: '/user/messages/agent', query: { sessionId } })`
  直达该会话；同一会话 15 秒内只提示一次（重连补发不刷屏）。
  断线 3 秒重连，离开聊天页 abort；10 秒轮询保留兜底。
- 跨会话场景的来源：`AgentOrderWatchServiceImpl.refreshWatch` 会把已有待触发关注
  **刷新到最近一次催办的会话**——用户在会话 A 建关注、再到会话 B 催同一笔时，
  回访会写入 B。此时 A 的聊天框不能出现 B 的消息，站内提示是正确做法。

**限制**：单实例内存注册表，多实例部署时跨实例事件不广播（与 D55 同口径）；已记录在 HANDOFF。

**验证**：`AgentSessionEventServiceTest` 3 条（订阅收到事件 / 按用户隔离 / 未登录 401）；
`AgentOrderWatchTest` 新增「订单状态事件 → 关注投递 → SSE 帧」整链 1 条；前端
`ChatCenter.sessionEvents.spec.ts` 3 条（跨会话弹提示 + 点击导航 / 当前会话只刷新 /
15 秒去重）；联合栈实测见 HANDOFF。

### 3.66 短信验证码登录（2026-12-08，D62）

**接口**：

- `POST /api/auth/sms-code`（`SmsCodeRequest{phone}` → `SmsCodeView{code, expiresInSeconds}`），
  按 IP 限流 5 次 / 60 秒；`POST /api/auth/sms-login`（`SmsLoginRequest{phone, code}` →
  `LoginResponse`），按 IP 限流 10 次 / 60 秒；两个路径都在 `SecurityConfig` 放行（匿名）。
- 手机号在 DTO 上用 `@Pattern("^1[3-9]\d{9}$")` 校验，验证码用 `@Pattern("\d{6}")`；
  校验失败走 `GlobalExceptionHandler`，返回统一 `Result`。

**Redis key**（全部带 TTL，符合共用 Redis 的 `volatile-lru` 约束）：

- `its-my-go:auth:sms-code:<phone>`：6 位验证码，TTL 2 分钟；
- `its-my-go:auth:sms-cooldown:<phone>`：`SETNX` 占位 60 秒，同一手机号并发重复发码只有一次成功；
- `its-my-go:auth:sms-fail:<phone>`：错误次数，TTL 2 分钟；发新码时删除重置。

**验证码校验**：`SMS_VERIFY_SCRIPT`（Lua）一条脚本内完成「GET 比对 → 成功则删 code 与 fail →
失败则 INCR + EXPIRE，错满 5 次删 code」。先 GET 再 DEL 会让同一个码的并发登录都通过，
所以必须原子；失败计数与 TTL 同脚本写入，避免留下无 TTL 的计数键。

**自动注册**：`findByPhone` 用 `ORDER BY id ASC LIMIT 1`（`users.phone` 没有唯一索引，
同一手机号多条时取最早注册的一条，已知限制）；不存在则插入 username `u<phone>`、
随机 BCrypt 密码（不可用密码登录）、昵称「手机用户XXXX」、`CUSTOMER`、状态正常。
并发首登由 `uk_username` 唯一键兜底，`DuplicateKeyException` 后重查已有用户。

**登录结果**：复用 `toResponse`，与密码登录同一个 `LoginResponse`（JWT + 用户信息）；
禁用账号返回 403「账号已被禁用」。

**前端**：`Login.vue` 的 `mode` 扩为 `login | sms | register`，顶部加「密码登录 / 验证码登录」
Tab；SMS 表单为手机号 + 验证码 + 「获取验证码」（60 秒倒计时），发码成功后
`ElNotification` 在顶部显示「验证码：XXXXXX，N 分钟内有效」（10 秒）；`smsLogin` 成功后走与
密码登录相同的 `userStore.save` + redirect。组件测试 `Login.sms.spec.ts` 覆盖发码通知与登录调用。

**演示注意**：验证码会随响应回显并打日志（手机号中间四位打码），仅限本项目演示；
真实上线应接入短信通道并去掉 `SmsCodeView.code` 回显。

---

## 4. 前端（`frontend/`）

### 4.1 工程与启动

```
frontend/
├── vite.config.ts          # envDir 指向仓库根目录（前后端共用 .env，只暴露 VITE_ 前缀）；/api 代理到本地 nginx 入口 9090（`API_TARGET` 可覆盖）；端口读 `PORT` 环境变量（预览工具靠它挑空闲端口）
├── src/
│   ├── api/
│   │   ├── http.ts         # axios 封装 + 拦截器 + **登录凭据的存取**（token 的唯一归属地）
│   │   ├── types.ts        # 与后端 DTO 一一对应的类型（手写）
│   │   ├── product.ts      # 商品 / 分类 / 实时库存
│   │   ├── cart.ts         # 购物车
│   │   ├── auth.ts         # 登录 / 注册
│   │   ├── address.ts      # 收货地址
│   │   ├── order.ts        # 下单 / 支付 / 我的订单
│   │   ├── user.ts         # 个人资料 / 改密码 / 头像
│   │   ├── favorite.ts     # 收藏
│   │   ├── footprint.ts    # 浏览足迹
│   │   ├── review.ts       # 评价（提交 / 我的 / 商品公开评价）
│   │   ├── qa.ts           # 问大家（提问 / 回答）
│   │   ├── coupon.ts       # 领券中心 / 我的券 / 可用券
│   │   ├── shop.ts         # 公开店铺信息
│   │   ├── merchant.ts     # 商家后台：资料 / 商品 / 订单 / 店铺券 / 评价
│   │   ├── chat.ts         # 聊天：会话 / 消息 / SSE 票据 / 图片上传
│   │   ├── agent.ts        # 买小购：POST SSE 流 / 停止 / 历史
│   │   └── admin.ts        # 管理端：分类 / 商户 / 商品 / SKU / 上传 / 订单 / 券 / 评价
│   ├── stores/user.ts      # 登录态（localStorage 的响应式包装）
│   ├── stores/chat.ts      # 未读角标 + EventSource 生命周期（登录连接、登出断开）
│   ├── utils/orderStatus.ts # 订单状态中文名与标签色（管理端列表只有原始 status）
│   ├── components/
│   │   ├── ProductImage.vue      # 商品图 + 无图占位（列表 / 详情 / 订单共用）
│   │   ├── ProductCommunity.vue  # 商品评价 + 问大家（两个 Tab）
│   │   ├── ImageUpload.vue       # 图片上传（admin / merchant / 入驻申请三种接口）
│   │   ├── AddressFormDialog.vue # 收货地址表单弹窗（结算页与用户中心共用）
│   │   └── chat/                 # 会话列表 / 聊天窗口 / 消息气泡 / 输入框
│   ├── styles/theme.css    # 色板 + Element Plus 主题覆盖
│   ├── router/index.ts
│   ├── views/
│   │   ├── ProductList.vue     # 首页：品类栏 + 轮播 + 品牌专区 + 商品网格（滚动加载）
│   │   ├── ProductDetail.vue   # 商品详情（含规格选择栏 + ProductCommunity）
│   │   ├── Login.vue           # 登录 / 注册（独立无壳路由，左品牌画报 + 右表单）
│   │   ├── Cart.vue            # 购物车：按店分组、勾选 / 改数量 / 移除 / 去结算
│   │   ├── Checkout.vue        # 确认订单：按店分组、每店选券、两种商品来源
│   │   ├── CheckoutResult.vue  # 下单结果：多个子订单分别支付
│   │   ├── OrderDetail.vue     # 订单详情 + 支付 + 评价
│   │   ├── Shop.vue            # 店铺主页（店铺信息 + 商品）
│   │   ├── CouponCenter.vue    # 领券中心（匿名可浏览）
│   │   ├── user/               # 用户中心（左侧菜单 + 子路由）
│   │   │   ├── UserCenter.vue  # 外壳：资料卡 + 菜单 + <router-view>
│   │   │   ├── Orders.vue      # 我的订单（按状态 Tab + 评价入口）
│   │   │   ├── Messages.vue    # 我的消息（顾客 ↔ 商家会话）
│   │   │   ├── Favorites.vue   # 我的收藏
│   │   │   ├── Footprints.vue  # 浏览足迹
│   │   │   ├── Coupons.vue     # 我的优惠券
│   │   │   ├── Reviews.vue     # 我的评价
│   │   │   ├── Addresses.vue   # 收货地址管理
│   │   │   ├── Profile.vue     # 个人资料（昵称 / 手机 / 头像）
│   │   │   ├── Password.vue    # 修改密码
│   │   │   └── components/ReviewDialog.vue # 发表评价弹窗
│   │   ├── admin/              # 平台管理端（独立外壳，不共用顾客顶栏）
│   │       ├── AdminLayout.vue # 侧边菜单 + 页头 + <router-view>
│   │       ├── Merchants.vue   # 商户审核 / 禁用 / 启用
│   │       ├── Categories.vue  # 分类树 CRUD
│   │       ├── Products.vue    # 商品列表 / 店铺筛选 / 上下架 / 传图
│   │       ├── Orders.vue      # 全平台订单 / 店铺筛选 / 发货 / 退款审核
│   │       ├── Coupons.vue     # 平台券 + 店铺券模板
│   │       ├── Reviews.vue     # 全平台评价显示 / 隐藏
│   │       └── components/     # 商品表单、SKU 编辑器、库存调整、订单抽屉
│   │   └── merchant/           # 商家后台（独立外壳）
│   │       ├── MerchantLayout.vue # 商家侧边菜单 + 页头
│   │       ├── Apply.vue       # 入驻申请 / 审核状态 / 驳回后重提
│   │       ├── Messages.vue    # 本店会话 / 回复 / 未读
│   │       ├── Products.vue    # 本店商品 / SKU / 库存 / 上下架
│   │       ├── Orders.vue      # 本店订单 / 发货 / 退款审核
│   │       ├── Coupons.vue     # 本店店铺券
│   │       ├── Reviews.vue     # 本店评价显示 / 隐藏
│   │       └── Profile.vue     # 店铺资料
│   ├── App.vue             # 顶栏 + 内容区（管理端路由下隐藏顾客顶栏）
│   └── main.ts
└── .gitignore
```

**页面骨架**：`#app` 是 `min-height: 100vh` 的纵向 flex，让页脚在内容不足一屏时也贴底；
`.page` 用 `flex: 1` 吃掉剩余高度。`.page` **必须同时写 `width: 100%`**，再配
`max-width: 1680px; margin: 0 auto` —— 纵向 flex 的交叉轴上，auto margin 会吸收剩余空间、
让子项收缩成内容宽度（fit-content），只写 max-width 会让整个顾客端缩成居中的窄条。
顶栏 `.topbar-inner` 和页脚 `.foot-inner` 在普通块流里，不受这条影响。

顾客顶栏的快捷导航（消息 / 领券中心 / 购物车 / 用户面板）统一用
`target="_blank" rel="noopener"` 打开新标签页，避免把当前浏览页顶掉；
搜索框和 Logo 仍保持当前页行为，退出登录仍是当前页操作。搜索框右侧有独立
「搜索」按钮，与回车共用 `submitSearch`；≤820px 时搜索栏独占一整行，避免被
右侧快捷入口挤成零宽。

启动（后端要同时跑着）：`npm run dev` → http://localhost:5173

### 4.2 配色：浅粉做面 + 深粉做点

定稿方案见 [color-preview.html](color-preview.html)（三个方案的 A/B/C 对比）。

```
--c-pink:       #e8638f   点：价格、主按钮、选中态
--c-pink-soft:  #ffe4ef   浅：标签底、选中背景
--c-pink-tint:  #fff5f9   更浅：区块背景、商品图占位
--c-text:       #2d2d2d   近黑 —— 粉色页面很"轻"，得靠它压住
```

**规矩：粉色只出现在「价格 / 主按钮 / 选中态」三个位置**，其余一律中性色
（卡片边框、分类导航、销量文字全是灰）。粉色一多就腻，一腻就廉价。

另外两个让它不显廉价的技术点：

- **圆角要大**（卡片 16px、按钮 24px）—— 小圆角 + 糖果粉 = 廉价，大圆角就是另一个气质
- **阴影带粉色不灰**：`rgba(232,99,143,.14)`。灰阴影配粉背景会显脏

价格用 **`ui-monospace` 等宽字体** —— 一列 `¥259.00` / `¥2680.00` 的小数点会垂直对齐，
成本几乎为零，质感差别很大。

### 4.3 与后端对接的四个约定

**① 响应拦截器按 body 的 `code` 判断，不能只看 HTTP 状态码**

后端的 HTTP 状态码**不总是语义化的**：401/403 是真状态码（Spring Security 的 entry point
手动 `setStatus` 的），而 400/404/429 只体现在 body 的 code 里、HTTP 仍是 200。
`http.ts` 里因此统一剥掉外层 `Result` 包装，业务失败走 `result.code !== 200` 分支。

**② 库存走独立接口**

`GET /api/products/{id}/stock`，不要用商品详情里的 `stock` 字段
（详情虽然也会替换成实时值，但独立接口语义更清楚，且不用为一个数字拉整个详情）。

**③ 下单要先领提交令牌**

进结算页 → `GET /api/orders/token` → 提交时带上。不传会被拒（见 §3.7）。

**④ 401 会**自动**清登录态**

`http.ts` 收到 401（token 过期 / 无效）时清掉 localStorage 里的凭据，
并广播 `its-my-go:unauthorized`；`stores/user.ts` 监听后同步内存状态。
**不这么做的话，用户会卡在「顶栏显示已登录、但每个操作都报错」的状态里**。

**⑤ 后台轮询失败静默，错误提示按文案 4 秒去重**

全局有三个后台轮询（角标 `GET /api/badges` 30s、消息未读 10s、铃铛未读 30s，
催办条 10s）。它们经 `getSilent()` 发请求，失败**不弹**全局提示、保留上一次的值，
由下一轮自动恢复 —— 否则后端重启或网络抖动一次，用户会连收好几条「网络异常」。
用户主动触发的请求（点开铃铛、进领券页等）仍走 `get()`，失败正常提示；
另外 `shouldToast()` 对同一句文案做 4 秒去重，首屏并发请求一起失败也只提示一条。

### 4.4 无图占位

商品 `mainImage` 为空时，用**按 id 取的粉色渐变块 + 商品名首字**占位，
而不是灰底"暂无图片"。这样既不会让卡片塌掉，也能看出"图占大头"的版式效果。

实现在 `components/ProductImage.vue`，列表页和详情页共用；
**首字字号由外层容器给**（卡片 40px、详情页 96px），组件自己不写死。
列表类页面传 `thumbImage || mainImage`（V28 生成的 400×400 缩略图），
详情页大图仍传原图 `selectedSku.image || mainImage`。

### 4.5 登录态存在哪

- 凭据放 localStorage 两个 key：`its-my-go:token`（JWT）、`its-my-go:user`（身份信息 JSON）
- **`api/http.ts` 是这两个 key 的唯一归属地** ——
  `getToken` / `setToken` / `getStoredUser` / `setStoredUser` / `clearAuth` 都在那里，
  别在组件里直接 `localStorage.getItem`
- `stores/user.ts` 只是它的**响应式包装**，页面里统一用
  `userStore.isLoggedIn` / `displayName` / `isAdmin`，判断登录**不要**去读 token 有没有值
- 刷新页面直接从 localStorage 恢复，不必再打一次 `/auth/me`
- 需要登录的操作（加购…）在未登录时提示一句，并带 `redirect` 跳登录页，
  **登录完回到原处**（`/login?redirect=/product/3`）

### 4.6 「立即购买」这一串怎么走的

```
详情页「立即购买」
   → /checkout?productId=X&quantity=N    结算页：选地址 + 商品清单 + 提交
   → /order/:id                          订单详情：能看到状态，待支付时直接付款
```

- **商品通过 URL 参数传，不塞 Pinia** —— 刷新页面不丢，链接也能直接发给别人
- 结算页**进页面就领提交令牌**，提交时复用同一个。放在提交时才领的话，
  连点两次会各领一个新令牌，防重复提交就形同虚设了
- 结算页提交时带上 `items`，后端据此走「立即购买」分支，**购物车毫发无损**
  （见 §3.7）。用户如果是加购后再结算，`items` 留空即可，前端不用另做一套

---

### 4.7 规格选择栏

详情页把 `product.specs` 渲染成按钮组，选中的组合**按规范化后的 `specValueIds` 匹配**到
对应的 SKU —— 规则必须和后端生成这个键时一致（都是按数值升序拼），
差一点就匹配不上，表现为「选了规格但价格不动」。匹配上就把价格、库存、图片换成那一款的。

- **无规格商品只有一条默认 SKU**（`specValueIds` 是空串），组件直接用它 ——
  这种商品的交互和没有这套东西时一模一样
- 规格没选全时，价格显示商品最低价、库存显示汇总，主按钮文案变成「请选择规格」
- 列表页对多规格商品的按钮是「**选规格**」（点进详情挑）—— 列表接口不带 SKU，
  否则分页查询要 join SKU 变重；单规格商品则直接加购（加购前拉一次详情拿默认 SKU）

### 4.8 购物车与两种结算来源

**购物车页**（`views/Cart.vue`）：勾选 / 改数量 / 移除 / 去结算。

- 后端每个写操作（改数量、改勾选、删除）都返回**整份 `CartView`**，所以前端直接换掉本地状态，
  不用再查一遍
- 失效行（下架 / 库存不够 / 规格已删）**照常显示但选不了**，并在行里写明原因 ——
  静默隐藏比看得见的异常更让人困惑
- 金额只算「勾选 且 可买」的行，和返参里的 `selectedTotal` 保持一致
- 改数量走的还是同一套后端校验（≤ 库存、≤ 999），前端 `el-input-number` 的 `max` 只是提前拦一下

**结算页的两种来源**（`Checkout.vue`）用 URL 区分，不需要额外状态：

| 入口 | URL | 提交时传什么 |
|---|---|---|
| 立即购买 | `/checkout?productId=X&skuId=Y&quantity=N` | `items: [{productId, skuId, quantity}]` |
| 购物车结算 | `/checkout` | **不传 `items`** —— 后端按购物车勾选行下单并清空它们 |

购物车结算时，页面上的清单是 `GET /api/cart` 里**勾选且可买**的那几行，
只用于展示；真正决定买什么的是提交那一刻购物车里的勾选状态。

### 4.9 首页的两个细节

**品牌专区**（首屏右侧 240px 竖栏）：品牌列表来自 `GET /api/products/brands`，
不再硬编码；点击走 `/?brand=品牌名`，商品列表按 `products.brand` **精确筛选**，
和关键词搜索互不干扰。品牌图标是抓取后统一裁成 160×160 的 PNG，存在 MinIO
`its-my-go-product-images/brands/` 下；后端 `ProductServiceImpl` 按品牌名映射文件，
并通过 `StorageService.publicUrl` 用 `MINIO_PUBLIC_ENDPOINT` 拼成完整 URL 返回
（`BrandView.logoUrl`）。前端不再写死 `localhost:9000`，映射不到或图片加载失败时
退回「首字色块」占位，不会把页面搞崩。

**商品列表是滚动加载**，没有分页器：滚到底部自动拉下一页并追加。
用 `IntersectionObserver` 盯一个页面底部的哨兵元素（`rootMargin: 200px` 提前触发），
而不是 Element Plus 的 `v-infinite-scroll` —— 后者要求滚动发生在绑定元素内部，
而我们是整页滚动。「还有没有下一页」用**已拿到数量 vs 总数**判断，不靠页码算。

> 筛选条件（分类、关键词）**只存在 URL 的 query 里**，组件不另存一份 ——
> 刷新能保持、链接能分享，也避免两处状态打架。

**商品卡片小标签**（2026-12-12）：首页商品网格与店铺页卡片都会在标题下显示最多
**两个**卖点标签，全部由已有字段推导（`frontend/src/utils/productTags.ts`），不新增表 / 字段：

| 标签 | 条件 | 色调 |
|---|---|---|
| 平台自营 | `merchantId === 1`（平台自营店） | 粉色描边 |
| 多规格 | `hasSpecs === 1` | 粉色描边 |
| 仅剩 N 件 | `0 < stock < 10` | 橙色描边 |
| 支持售后 | 始终成立（已完成订单仍可申请退款） | 灰色描边 |

挑选优先级：仅剩 N 件 > 平台自营 > 多规格 > 支持售后；超过两个时从优先级低的开始舍弃，
保证在窄卡片上不换行、同排卡片的价格对齐。

### 4.10 用户中心

`/user` 是嵌套路由，外壳 `UserCenter.vue` 负责左侧资料卡 + 菜单 + `<router-view>`：

| 子页 | 要点 |
|---|---|
| `orders` | 七个 Tab 本质是**同一个订单列表按状态筛**；待发货 / 待收货分别对应 `PAID` / `SHIPPED`；Tab 存在 `?tab=` 里（刷新保持）；已完成订单的明细行有「评价 / 已评价」 |
| 订单详情 | 按状态显示操作：待支付「立即支付 / 取消订单」、待发货「取消订单 / 申请退款」、待收货「确认收货 / 申请退款」、已完成「申请退款」；**申请退款必须填写原因**（textarea，最多 200 字），提交后页面多出「退款信息」块（原因 / 申请时间 / 处理时间）；取消/退款会回滚库存并退回未过期券；**商品清单的图片、名称与「查看商品」始终链接到 `/product/:id`，不受订单状态限制** |
| `favorites` | 收藏卡片列表、取消收藏、分页；下架商品标「已下架」且不可点进详情 |
| `footprints` | 按浏览时间倒序、分页、清空全部；同一商品只有一条 |
| `coupons` | 未使用 / 已使用 / 已过期三个 Tab；「去领券中心」入口 |
| `reviews` | 我的评价列表，显示商品、星级、内容与「展示中 / 已隐藏」 |
| `addresses` | 列表 + 新增 / 编辑 / 删除 / 设默认；表单来自公共组件 `AddressFormDialog` |
| `profile` | 昵称、手机号、头像上传 |
| `password` | 旧 / 新 / 确认，成功后 `logout()` + 跳登录 |

- **路由守卫**：`meta.requiresAuth` + `beforeEach` 直接读 `getToken()`，不依赖 Pinia 安装时机；
  未登录跳 `/login?redirect=...`，登录后自动回来
- 订单 Tab 的状态映射：待付款 `PENDING_PAYMENT`；待发货 `PAID`；待收货 `SHIPPED`；
  买过 `PAID,SHIPPED,COMPLETED,REFUNDING,REFUNDED`；退款售后 `REFUNDING,REFUNDED`；
  **待评价 `COMPLETED`**（评价系统还没有，页面上用 `el-alert` 明说）
- **地址弹窗抽成了公共组件**（`components/AddressFormDialog.vue`），结算页和地址管理页共用 ——
  各写一份校验规则必然漂移
- **省 / 市 / 区是级联的可筛选下拉**（`el-select filterable`）：选中省后市的选项跟着换，选中市后再换区县；
  可以直接输入过滤（如输「广东」只剩「广东省」）。数据在 `src/data/china-area.json`
  （来源 `modood/Administrative-divisions-of-China`，31 个省级，已压成 `{省:{市:[区县]}}`，约 47KB）。
  编辑老数据时若城市/区县不在数据集里（比如直辖市的「北京市」在数据里是「市辖区」），
  会把原值保留成一个选项，不会被悄悄清空
- **头像上传**用 `el-upload` 的 `:http-request` 自定义上传：默认的 `action` 会绕过 axios、
  带不上 JWT；`api/http.ts` 的 `postForm` **不手写 Content-Type**（否则丢 boundary）
- 资料改动后调 `stores/user.ts` 的 `patchProfile` 同步内存与 localStorage，顶栏昵称立刻更新
- **改密码失败时留在页面上**（后端返回 400），成功才登出 —— 输错旧密码不该被踢下线

**顶栏用户区**（`App.vue`）：登录后是「圆形头像 + 昵称」，鼠标移上去**向下滑出一个抽屉面板**
（我的订单 / 我的收藏 / 我的优惠券 / 收货地址 / 个人资料 / 修改密码 / 退出登录），移开即收起。
**领券中心是公共入口，不放用户面板**：它放在顶栏主导航（「领券中心 / 购物车」），匿名可见。
头像来自 `userStore.user.avatar`（登录响应里就带），空值回落到首字渐变占位。
面板用 `opacity + translateY + visibility` 过渡，收起时 `pointer-events: none`；
**面板顶部留了 8px 内边距**，让鼠标从头像滑到面板时不会跨出元素、把面板误收掉。
窄屏（≤720px）把昵称收掉，只留头像。

### 4.11 管理端（`views/admin/`）

管理端是**同一套前端工程里的独立外壳**：`/admin` 嵌套路由 + `AdminLayout.vue`
（左侧菜单 + 页头 + `<router-view>`）。管理端不共用顾客顶栏 —— `App.vue` 按路由判断，
`/admin` 下隐藏顶栏、内容区也不套 `.page` 的最大宽度。

**访问控制**：

- 父路由标 `meta.requiresAdmin`；守卫里先看未登录（跳 `/login?redirect=`），
  再看 `getStoredUser()?.role !== 'ADMIN'`（提示无权限并回首页）
- 守卫继续**直接读 localStorage**，不用 Pinia（可能早于应用挂载触发）
- 管理员只能直接改库提权：`UPDATE users SET role='ADMIN' WHERE username='testuser';`
  **提权后必须重新登录** —— JWT 里的 role 是登录时签进去的
- 顾客用户抽屉里仅在 `userStore.isAdmin` 时显示「管理后台」入口

**三个页面**（直接套 Element Plus 默认样式，不折腾配色）：

| 页面 | 要点 |
|---|---|
| `Categories.vue` | `el-table` 树形（`row-key="id"` + `tree-props`）；父分类下拉用 `el-tree-select`，**必须剔除自己及全部后代**（后端只拦了「自己设自己」）；启停用 `@change` 调更新接口，成功后重拉树 |
| `Products.vue` | 分类 + 关键词筛选、分页；**不做硬删除**，只提供上下架（避免购物车/订单/统计的孤儿数据）；商品表单里的主图用 `ImageUpload` 上传 |
| `Orders.vue` | 店铺 / 状态 / **关键词（订单号 / 收货人 / 电话 / 运单号）** / **下单日期区间**筛选；状态单选（**管理端接口只支持单个枚举，不支持逗号**）、分页；**导出 CSV**（与筛选同参）；详情用 `OrderDetailDrawer`；发货填单号、退款同意/驳回、取消超时未支付订单 |
| `Coupons.vue` | 券模板列表、新增/编辑、启停；**不提供删除**；编辑时总量不能小于已领数；可建平台券或指定店铺券 |
| `Reviews.vue` | 评价列表、按展示状态/店铺筛选、显示/隐藏开关；**不删除评价** |

**多商户后**新增 `Merchants.vue`（入驻审核 / 禁用 / 启用）；商品、订单、券、评价页都增加
「店铺」列与筛选。商家后台复用同一批组件（`ProductFormDialog` / `SkuEditorDialog` /
`OrderDetailDrawer` 等）—— 通过 `merchant` prop 把 API 从 `/api/admin/**` 切到
`/api/merchant/**`，不复制组件。

**商品表单的多规格约束**：`hasSpecs === 1` 时**禁用价格/库存输入框**并提示去 SKU 编辑器。
原因在 §3.12 与 `ProductServiceImpl.update`：多规格商品调 `syncDefaultSku` 是 no-op，
商品级价格/库存改了不生效。提交时仍带当前汇总值（`ProductRequest` 必填），不能传 0。

**SKU 编辑器**（`components/SkuEditorDialog.vue`）是管理端最复杂的一块：

- 本地状态：`specs: { id, name, values: { id, value }[] }[]`，
  新建规格 `id = null`、新建值用**负数临时 id**（全局递减、删除后不复用）
- 回显时把后端 `ProductSku.specValueIds`（升序逗号串）按 `valueId → specIndex`
  **重排成规格顺序**，否则表格列会错位；匹配已有 SKU 时再按数值升序拼 key
- 组合矩阵 = 各规格值的**笛卡尔积**；增删规格/值后重建矩阵，
  按 key 复用旧行（保留用户已填的价格/图片），新组合默认用商品当前价、库存 0
- 已有 SKU 的库存**只读**，旁边「调整」按钮走 `StockAdjustDialog` → CAS 接口；
  新 SKU 的库存直接在表格里填
- 保存前校验：≤3 规格、每规格 ≤20 值、≤100 SKU、名称/值非空且不重名；
  若原 SKU 的 key 不在当前组合里，`ElMessageBox.confirm` 明确提示「会删 N 个 SKU，
  库存和销量丢失（历史订单快照不受影响）」
- 无规格商品：`specs = []`，矩阵只有一条「默认规格」

**订单列表没有 `statusLabel`**：管理端接口返回原始 `Order`，所以状态中文映射放在
`utils/orderStatus.ts`（顾客端用的是后端给的 `statusLabel`，不需要它）。
详情抽屉打开时才单独请求 `GET /api/admin/orders/{id}` 拿明细；
抽屉里的「退款信息」块与顾客订单详情一致，只在有退款原因 / 申请时间 / 处理时间时显示。

### 4.12 消息中心（`components/chat/`）

顾客与商家共用同一套组件，`ChatCenter.vue` 用 `mode="CUSTOMER" | "MERCHANT"`
切换 API 与展示对象：

- 顾客看店铺名 / Logo，显示商家在线状态与「进店逛逛」；
- 商家看顾客昵称 / 头像，不显示顾客在线状态；
- 窄屏（≤820px）单栏：会话列表 ↔ 聊天窗口切换，`ChatWindow` 的返回按钮回列表。

**状态与实时**：`stores/chat.ts` 负责登录后取票据建 EventSource、断线指数退避重连、
维护未读角标、分发事件。页面通过 `onEvent` 订阅新消息 / 已读 / 在线状态；
消息按 id 去重，当前会话收到对端消息立即调用已读接口。
`App.vue` watch 登录态调用 `connect()` / `disconnect()`；管理员也连接，
用于接收平台自营店消息。

**已读回执**：自己的气泡下方显示「已读 / 未读」，由 `peerLastReadMessageId` 与 SSE
`read` 事件驱动。

**加载过渡（2026-11-08）**：消息中心不再用整块 `v-loading` 转圈：

- `ConversationList.vue` 首次拉会话时渲染 5 行带 shimmer 的骨架（头像 + 两行文字），
  有数据后骨架消失、会话项淡入；只有「加载更多」时才在列表上保留 loading 遮罩；
- `ChatWindow.vue` 在 `conversation` 为空且 `loading=true` 时渲染「窗口头 + 消息气泡 +
  输入区」骨架；切换会话时 `ChatCenter.openConversation()` 先清空旧 `active/messages`
  再显示骨架，避免右侧空白或闪现上一段对话；
- 消息列表用 `TransitionGroup` 做气泡淡入（`prefers-reduced-motion: reduce` 时关闭动画）；
- `openConversation()` 用递增 `loadingSeq` 丢弃快速切换会话时的过期响应，避免旧请求
  把新会话的 loading 提前关掉；`ChatCenter` 的窄屏 `has-active` 也把加载态计入，
  深链打开时直接显示窗口骨架而不是先闪一下会话列表。

**入口**：

- 商品详情店铺卡片「联系卖家」（带 productId，新会话自动发商品卡）
- 店铺主页「联系商家」
- 订单详情状态区「联系卖家」（带 orderId，自动发订单卡；管理员浏览时不显示）
- 顶栏「消息」+ 未读角标、用户抽屉「我的消息」
- 商家后台菜单「消息」+ 未读角标
- 管理后台菜单「平台消息」（`/admin/messages`，同一套 `ChatCenter`，`admin` 模式走
  `/api/admin/chat/**`），只显示平台自营店会话；管理员登录后也会建立 SSE 连接，
  因此平台自营店对顾客显示在线

未登录点击入口跳 `/login?redirect=当前页`；管理员浏览商城时不显示联系卖家入口。

**顶栏角标**：

- 消息：`stores/chat.ts` 的 `unreadTotal`，由 SSE 实时更新；
- 领券中心 / 购物车：`stores/badge.ts`。领券中心统计 `!claimed` 的券数
  （匿名时即全部可领），购物车调 `GET /api/cart/count`
  （Redis 计数缓存，最长旧 5 分钟，见 §3.6）；
- 轮询 30 秒（后台标签页跳过）+ 加购、购物车增删改、领券后立即同步；
  三项都用 `el-badge`，值为 0 时 `hidden`，不显示红点。

### 4.13 平台政策页（2026-11-03）

四份政策：**用户协议、隐私政策、退换货与售后政策、商家入驻与经营规范**。

**单一事实源**：正式文本在仓库 [docs/policies/](policies/)；前端
`views/policies/PolicyView.vue` 用 Vite 的 `?raw` **直接导入同一批 Markdown**，
`marked` 渲染 + `DOMPurify` 消毒后展示。改政策只改 md，页面与仓库文本不会漂移。

**路由**：`/terms`、`/privacy`、`/refund-policy`、`/merchant-rules` 共用
`PolicyView.vue`，按 `route.meta.policy` 选文本。

**入口**：
- 顾客端页脚（`App.vue`，管理端 / 商家端不显示）四个链接 + 演示项目声明；
- 注册页提示「注册即表示同意《用户协议》《隐私政策》」，链接当前页打开（2026-11-05 起，
  不再新开标签页，见 §4.14）。

**内容与实现的硬约束**（写政策时必须核对代码，不能写做不到的承诺）：

| 条款 | 对应实现 |
|---|---|
| 支付为模拟、无真实资金 | `pay()` 写入 `method=MOCK` 的支付记录 |
| 物流为虚拟数据 | `LogisticsPanel` + 虚拟物流服务 |
| 待支付 30 分钟自动取消 | `ORDER_TIMEOUT_MINUTES` 默认 30 |
| 待发货可取消 / 退款，待收货、已完成可退款 | `OrderStatus.cancellable()` / `refundable()` |
| **不支持换货** | 代码只有取消、退款，没有换货流程 |
| 退款需商家审核，驳回回到申请前状态 | `REFUNDING` 状态机 + `status_before_refund` |
| 无账号自助注销 | 只有删除地址/收藏/足迹接口，账号删除需管理员 |
| 日志保留 14 天 | logback `maxHistory=14`、`totalSizeCap=2GB` |
| 收集的手机号 / 地址 / 聊天 / 评价 | `users.phone`、`addresses`、`orders` 快照、`messages`、`reviews`、`product_questions` |
| 商家不抽佣、不分账、不结算 | 项目定位（README 明确） |

**测试**：四个页面渲染正常（标题、表格、页脚链接），注册页同意文案与政策链接正常；
`npm run build` 通过。

**买小购客服**（M6）：顾客、商家、管理后台三个消息中心的会话列表顶部固定一张
「买小购」卡片，所有登录用户都能看到；点击进入
`/user/messages/agent`、`/merchant/messages/agent` 或 `/admin/messages/agent`。

- `api/agent.ts` 用 `fetch` POST `/api/agent/converse`，按 SSE 帧解析
  `start/trace/delta/usage/final/error/done`；不走 axios（15s 超时）也不走 EventSource。
- `AgentChatPanel.vue` 是真实对话：sessionId 按用户存 localStorage，打开时先拉
  `/api/agent/sessions`（跨设备历史会话），优先恢复最后使用的会话，否则取最近一条；
  用户点过「新会话」后离开再回来保持空白（标记与删除入口见 §3.61）；
  发送后展示执行流、整段答案与图片、usage；支持「历史」切换、「停止」「新会话」。
- **对话与流式请求挂在应用级 `stores/agentChat.ts`**，`AgentChatPanel` 只做视图：
  路由切换、切到别的买家会话导致面板卸载时**不 abort、不调 Stop**，回答继续在后台生成，
  回来仍能看到进行中的执行流与结果；只有用户点「停止」、登出（`App.vue` 调 `reset()`）
  或关闭页面（浏览器断开 SSE，Java 侧取消 gRPC）才终止。打字机与消息 id 也在 store 里，
  重挂载不会与历史回放的消息 id 冲突。
- **执行流默认折叠成一行**：进行中显示转圈图标 + 最新一步；结束后显示
  「执行过程 · N 步」；点击展开全部步骤（最新一步高亮）。展开区最高 200px、
  内部滚动，避免长流程把整段对话撑出聊天框；摘要行超长省略、正文自动换行。
  智能体气泡固定为 `width: calc(100% - 34px); max-width: 88%`，执行条不随回答
  内容长短伸缩（2026-10-25 修）。
  外层 `ChatCenter` 的网格用 `grid-template-columns: 300px minmax(0, 1fr)`，
  面板 / 消息区 / 执行流链路都带 `min-width: 0` —— 否则 `1fr` 轨道会按执行流的
  最小内容宽度撑宽，长串详情直接把整个面板顶出窗口（2026-10-21 修）。
  历史消息同样折叠，展开后恢复该轮完整执行流（`HistoryMessage.trace` 透传）。
- **召回图片**：`grid auto-fit minmax(240px, 1fr)` 两列自适应、间距 12px；
  图片 280px 高、`fit=contain` 不裁切，左上角显示「图 N」标号，图注在图下。
  **展示时把 RAG 的 MinIO 绝对地址转成同源 `/rag-images/<bucket>/<path>`**
  （`sameOriginImage()`），由前端 Nginx 反代到 rag_helper 的 MinIO
  （`host.docker.internal:9000`）—— URL 不含主机名，换 IP / 上 HTTPS 都不影响。
  聊天区高度提升到 `min(860px, 100vh - 130px)`，给图片留足空间。
- 当前流未结束时禁用发送；中文输入法用 `isComposing` 防误发送。
- 客服服务不可用时显示 SSE `error` 事件里的通用文案，不自动重试。

### 4.14 导航与链接：什么时候新开标签页（2026-11-06 最终口径）

**判断标准**：

1. **主流程线性步骤**（浏览 → 加购 → 结算 → 支付 → 订单 → 售后）→ **当前标签页**；
2. **旁支 / 辅助任务**（聊天、阅读政策、后台管理、查商品资料）→ **新标签页**，
   不打断手头任务；
3. 代价：SPA 新开 = 整应用重载（重连 SSE、重起轮询、重新初始化登录态），
   消息页还会多一条 SSE 连接，所以不能滥用。

| 场景 | 是否新开 | 说明 |
|---|---|---|
| 顶栏 / 用户面板的**消息**（我的消息 / 平台消息） | ✅ | 边逛边聊的旁支任务，保留浏览现场 |
| 用户面板的**管理后台 / 商家后台 / 商家入驻** | ✅ | 跨应用外壳、角色切换，保留前台现场 |
| 注册页的《用户协议》《隐私政策》 | ✅ | 阅读类，不能丢正在填的注册表单 |
| 管理端订单抽屉里的**商品名** | ✅ | 查商品资料是旁支，保留订单现场 |
| AI 回答 Markdown 里的 **非本源 http(s) 外链** | ✅ | `AgentChatPanel` 的 DOMPurify hook 判断；站内锚点/相对链接不加 |
| 将来链到 rag_helper 独立页面（`import.html` / `chat.html` / `eval.html`） | ✅ | 另一个独立应用，不复用本 SPA 外壳 |
| 顶栏**领券中心 / 购物车**、登录注册入口、用户 chip | ❌ | 主流程入口 |
| 用户面板的我的订单 / 收藏 / 优惠券 / 地址 / 资料 / 密码 | ❌ | 账户管理主流程 |
| 页脚四份平台政策 | ❌ | 阅读位置在页尾、不在表单中，同页可接受 |
| 商品 / 订单 / 售后页内跳转、商家端与管理端菜单 | ❌ | 同一 SPA 内导航 |

**验收方式**：`grep -r "_blank" frontend/src` 的命中应为：
`AgentChatPanel.vue`（外链判断）、`App.vue`（消息 + 后台入口）、`Login.vue`（两个政策链接）、
`admin/components/OrderDetailDrawer.vue`（商品名）；其余站内链接一律不带 `_blank`。

> 演进：2026-11-05 曾因“点每个按钮都新开”把 17 处 `_blank` 全部删掉，一刀切过头；
> 2026-11-06 按上面标准恢复成“旁支新开、主流程同页”的中间方案。

---

## 5. 测试怎么写的

`ApiTestBase` 是基类，提供两样东西：

- **`customerToken(username)`** —— 走真实注册接口造顾客并拿 token
- **`adminToken(username)`** —— 注册接口只出顾客，所以**直接插库造管理员**再登录拿 token

所有测试都是 `@SpringBootTest + @AutoConfigureMockMvc + @Transactional`：
**整个测试方法跑在一个事务里，结束后自动回滚**，所以测试数据不会污染数据库。
（例外：MinIO 上传不在事务里，会留下文件——本地开发可接受。）

**两个并发测试（`StockConcurrencyTest` / `PaymentConcurrencyTest`）刻意不加 `@Transactional`** ——
并发要的是真实提交，整个测试包在一个事务里的话其他线程根本看不到数据，也就测不出竞态。
代价是数据不会自动回滚，所以它们自己在 `@AfterEach` 里清理。

⚠️ **清理必须按「本次测试造的那些行」删，不能图省事传 null**：

```java
// ❌ 看着像「无条件」，其实就是没有 where —— DELETE FROM orders，整张表没了
orderMapper.delete(null);

// ✅ 只删本次测试造的买家的订单
orderMapper.delete(Wrappers.<Order>lambdaQuery().in(Order::getId, orderIds));
```

MyBatis-Plus 的 `delete(null)` 生成的是 `DELETE FROM orders`。
**本地开发库和测试库是同一个**，所以一跑测试，开发时下的订单、加过的购物车、
存过的收货地址会被一起抹掉 —— 而且很难往「是测试干的」上想。
（这个问题 2026-10-16 发现并修掉，见 HANDOFF §5.19。）

**测试跑在独立的库和 Redis database 上**（`its_mygo_test` / db 1），跟开发环境彻底分开 ——
为什么非分不可、怎么配的，见 HANDOFF §5.20。

覆盖重点（当前 **265** 条；CI 上跳过 4 条依赖 MinIO 的，跑 261）：

| 测试类 | 覆盖 |
|---|---|
| `AuthControllerTest` | 注册→登录→访问受保护接口；无 token / 坏 token 401；重复用户名；密码错误；参数校验；**弱密码（纯数字 / 纯字母）被拒** |
| `AddressControllerTest` | 本人 CRUD；**越权返回 404**；默认地址唯一；**独立的设默认接口（含幂等与越权）**；**删除默认后不递补**；未登录 401 |
| **`UserControllerTest`** | 未登录 401；资料回显（昵称回退用户名）；改昵称手机；空昵称 400；**旧密码错 400 而不是 401**；新旧相同被拒；**改密弱新密码 400**；改密后旧密码登录失败、新密码成功；**头像上传（StorageService 用 @MockitoBean 替身，不依赖 MinIO）** |
| `CategoryControllerTest` | 树形结构；停用分类对顾客隐藏；非管理员 403；有子分类/有商品时禁删 |
| `ProductControllerTest` | 上架可见/下架隐藏；关键词搜名称与副标题；分类筛选；分页；**品牌聚合与按品牌精确筛选**；非管理员 403 |
| `CartControllerTest` | 重复加购累加数量；总价只算已勾选且可购买；超库存被拒；**越权 404**；需登录 |
| `OrderControllerTest` | 下单扣库存并清空购物车；**订单快照**（改价后历史订单不变）；完整生命周期；非法流转被拒；取消回滚库存；越权 404；顾客不能发货；**库存实时性**；**防重复提交**；**支付流水**；**退款申请/同意/驳回**；**超时取消**；**立即购买不动购物车**、超库存被拒、中途失败要回补预扣的库存 |
| **`StockConcurrencyTest`** | **10 个买家并发抢 5 件**：恰好 5 成功 5 拒，库存归零、销量 5，卖的+剩的 == 初始库存 |
| **`StockCacheBreakdownTest`** | **缓存击穿**：清空库存键后 20 并发，断言数据库**只被查 1 次**（去掉互斥锁会变成 20） |
| **`PaymentConcurrencyTest`** | **并发支付**只成功一次（守唯一索引）；**并发取消只回滚一次库存**（守状态机原子性，没有索引兜底的那个） |
| **`CacheProtectionTest`** | **穿透**：查不存在的 ID 时数据库零查询；存在的不被误挡。**雪崩**：连续刷新 20 次，TTL 不是固定值。**重建**：手工插库的商品重建后能被过滤器认到 |
| **`CacheAsideTest`** | **第二次读走缓存**（三次读只查一次库）；**改完立刻读到新值**（缓存被删而非等 TTL）；分类变更后树缓存失效 |
| **`RateLimitTest`** | 注册按 IP 打到第 6 次被拒；**场景之间互不影响**（注册打满不影响登录）；下单按用户限流 |
| **`ProductSkuControllerTest`** | 新建商品自带默认 SKU；负数临时 id 的规格值能落库并被 SKU 引用；**改价格再保存时库存不动**；汇总字段（最低价 / 总库存 / has_specs）跟着重算；重复组合与漏选规格被拒；非管理员 403；**库存调整同时刷新 SKU 行 / 商品汇总 / Redis**；**`expectedStock` 过期（CAS 失效）被拒且库存不变**；跨商品的 SKU 返回 404；负库存 400 |
| **`FavoriteControllerTest`** | 收藏/取消幂等；列表带当前商品信息；状态接口；别人的收藏不可见；商品不存在 404；未登录 401 |
| **`FootprintControllerTest`** | 同一商品只留一行；按浏览时间倒序；**超过 110 条只保留最新 100 条**；清空；商品不存在 404；未登录 401 |
| **`ReviewControllerTest`** | 仅已完成订单项可评；同一订单项不可重复评；评分越界 400；商品公开评价只展示未隐藏；汇总平均分/数量；管理端隐藏后商品详情消失、我的评价标记隐藏；顾客不能隐藏；别人的订单项 404 |
| **`ProductQaControllerTest`** | 登录用户可提问；**没买过的人回答 403**；买过（PAID/SHIPPED/COMPLETED）可回答且 `answerCount` 递增；公开列表带回答预览；`filter=unanswered/answered` 生效；长度校验 400 |
| **`OrderTimeoutConsumerTest` / `OrderTimeoutPublisherTest` / `OrderTimeoutScanJobTest` / `RabbitMqOrderTimeoutSenderTest`** | 超时关单四段：`afterCommit` 才发消息且发送失败不影响下单；消费端按状态 + 数据库 `NOW()` 幂等、重复消息只 ack；扫描兜底 + Redis 锁；`cancelIfExpired` 的 `<=` 边界 |
| `HealthControllerTest` | `/api/health` 返回统一响应体 |
| **`CouponControllerTest`** | 领取后领券中心 claimed/剩余数正确；重复领取 400 而非 500；最后一张领完拒绝；过期券不可领且不展示；可用券按金额过滤；**EXPIRED 由 SQL 按数据库时间计算**；管理端模板增改与停用；总量不能小于已领；非管理员 403 |
| **`OrderCouponTest`** | 用券后实付 = 原价 - 减免；门槛不足拒绝；已用券不能再用于另一单；别人的券 404；取消订单退券；退款同意退券；**退回过期券置 EXPIRED** |
| **`MerchantApplyControllerTest`** | 申请 / 重复申请 / 驳回后重提 / 平台通过后 role 与 merchant_id 生效；禁用后旧 token 立即 403、店铺页 404；默认商户不能审核/禁用；店铺名唯一 |
| **`MerchantProductTest`** | 商家只能看/改本店商品与 SKU；跨店操作 404；店铺禁用后顾客列表与详情不可见；平台可按商户筛选；平台改商品不改变归属 |
| **`OrderSplitTest`** | 跨店结算生成 N 个子订单且金额正确；商家只能看/操作本店订单；平台券重复选择被拒；店铺券不能跨店；某店库存失败时 Redis 预扣回补 |
| **`MerchantReviewTest`** | 商家只看本店评价、只能隐藏本店评价；平台可按商户筛选 |
| **`ChatControllerTest`** | 会话找或建幂等、商品卡片只发一次；自己的店被拒；发送 / 未读 / 已读 / 已读回执；文本、长度、外链图片、未知类型校验；商品/订单卡片归属与快照冻结；跨用户/跨商家 404；停用店铺禁止发送但保留历史；`beforeId` 翻页与 `afterId` 补齐；SSE 票据过期/一次性/管理员可连接；**平台自营店由管理员接收、回复并标记已读，管理员不能访问普通商家会话** |
| **`AgentControllerTest`** | Converse 返回 start/trace/final/done SSE 并落 `agent_sessions`；A/B 跨用户会话在 converse/stop/history 全部 404；会话列表按 Java 归属表二次过滤；Stop 透传 runId；未配置密钥返回明确错误；空消息/空 sessionId 400 |
| **`AgentEventConverterTest`** | start/trace/delta/final（含图片）/usage 映射；Python ErrorEvent 映射为通用文案；done/error 辅助方法；空 Event 返回 null |
| **`SkuCartTest`** | 同商品两个规格各占一行、重复加购只累加；小计按**那一款**的价（不是商品最低价）；跨商品的 skuId 被当「不存在」挡住；SKU 被删后那行标成不可购买；停售款加不进去 |
| **`SkuOrderTest`** | 订单项带 `specText` 快照且单价取那一款；**规格改名后历史订单不变**；**取消只回补买过的那一款**、另一款纹丝不动；立即购买只扣选中的 SKU；买停售款被拒 |
| **`SkuStockConcurrencyTest`** | 10 人抢 5 件的单一 SKU（恰好 5 成功、Redis 与库都对得上）；**同商品两款互不串扰**（黑 3 件售罄不影响白 10 件） |
| `StorageServiceTest` | 上传成功 + **URL 可匿名读取**；**上传后生成 400×400 缩略图**；拒绝非图片；顾客不能上传 |
| `AdminKnowledgeControllerTest` | 管理员列表 / 上传代理；顾客 403；扩展名在 Java 侧先挡，不调用导入服务 |
| `AdminAgentEvalControllerTest` | 管理员列表 / 新建用例 / 启动 / 停止代理到评测服务；顾客 403 |
| **`AfterSaleControllerTest`** | 售后单：部分退款金额与库存回补、整单退完、优惠等比分摊、退货退款全链路、驳回理由、撤销、超量拦截、越权 404、原因字典 CRUD |
| `AdminBootstrapRunnerTest` | 无活跃管理员才创建；已有管理员跳过；不提升已存在的 CUSTOMER；弱密码跳过 |
| `AdminInvitationControllerTest` | 发起 → 另一位管理员批准 → 被邀请人接受；自批被拒；token 一次性；重新登录变 ADMIN；非顾客/不存在用户被拒 |
| `MerchantStatsControllerTest` | 本店 GMV / 订单 / 待办 / 客单价 / 趋势 / 最近订单口径；顾客访问 403 |
| `SharedRedisTest` | 共用 Redis 连通；key 前缀；**TTL 存在**（见 HANDOFF §5.5） |
| `MyBatisPlusCompatibilityTest` | 一次完整 CRUD，验证 MP 在 Boot 4.1.1 上可用 |

---

## 6. 几条贯穿全局的约定

| 约定 | 原因 |
|---|---|
| **金额一律 `BigDecimal` + `DECIMAL` 列** | double 有精度误差，钱不能用 |
| **Controller 只做参数接收与包装，业务判断在 Service** | 便于测试与复用 |
| **越权一律 404** | 不泄露数据存在性 |
| **事务边界在 Service**（`@Transactional`） | 一次业务操作要么全成要么全败 |
| **Service 是接口 + `impl` 实现类** | 国内主流分层，Controller 注入接口 |
| **写 Redis 的 key 必须带 TTL** | 共用实例是 volatile-lru 策略，见 HANDOFF §5.5 |
| **外部资源的命名以 `its-my-go` 开头** | 本机多项目共用，见 HANDOFF §4.4 |

---

## 7. 还没实现的部分

**多商户改造已完成**（2026-10-19）：商家入驻/审核、店铺主页、商品归属、
商家商品/订单/店铺券/评价后台、跨店购物车按店拆单分别支付、平台监管，
见 §3.16。明确**不做**：佣金、分账、商家结算/提现、商家子账号、关注店铺。

平台管理端已完成：**商户审核、分类管理、商品管理（含传图 / 上下架）、规格与 SKU 编辑器、
订单管理（发货 / 退款审核 / 取消超时订单）、平台券 + 店铺券、评价管理**，见 §4.11。
顾客端已完成商品列表、商品详情（含规格选择栏 / 收藏 / 评价展示 / 店铺卡片）、登录注册、
购物车（按店分组）、结算（按店选券、拆单）、多订单结果页、订单详情、用户中心
（订单 / 收藏 / 足迹 / 优惠券 / 评价 / 地址 / 资料 / 改密）。

⚠️ **顾客端订单操作入口已补齐**：订单详情页按状态显示
「取消订单 / 确认收货 / 申请退款 / 立即支付」，与后端
`OrderStatus.cancellable()` / `refundable()` 的口径一致：
待支付和待发货可取消，待收货可确认收货，待发货/待收货/已完成可申请退款。
取消与退款会回滚库存，用券时未过期券自动退回。

⚠️ 管理端**不做商品的硬删除**（只提供上下架）：商品删掉会留下购物车、订单快照、
销量统计的孤儿数据，真实电商也通常用下架代替。后端 `DELETE /api/admin/products/{id}`
仍然存在，但前端不调用它。

**前端还没有自动化测试，也没进 CI** —— 目前靠浏览器手工走一遍
（本轮已实测：收藏/取消、足迹记录与清空、领券中心领取、结算选券抵扣、
下单后券变已使用、取消后退券、完成订单评价、商品详情评价展示、管理端隐藏评价）。

**客服链路（M6–M13 + M26）已完成**：gRPC 接入、SSE 事件流、查订单物流、导购与商品卡、
智能下单 / 退款草稿、催发货 / 催退款、知识库导入、管理端智能体评测，
见 §3.18–§3.21、§3.23、§3.27、§3.31、§3.34。

详见 [requirements.md](requirements.md) §7 的路线与里程碑（逐轮验收记录在
[HANDOFF.md](../HANDOFF.md) §6）。
