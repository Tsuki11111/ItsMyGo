# 部署说明 · ItsMyGo

> README 只留三行命令；端口、环境变量、手工 Compose 等细节放这里。

## 环境分层

| 环境 | 启动方式 | 编排 / 产物 | 数据 |
|---|---|---|---|
| **开发** | `dev-infra/` + 本机应用 | 只起中间件；应用用 `mvnw` / `vite` / rag_helper venv | 共享 MySQL `its_mygo`、`rag_helper-*` 卷 |
| **演示**（本地全栈） | `./deploy.sh`（`docker-compose.yml`） | 应用 + 独立中间件一起 build/起 | `its-my-go-*` 卷（与开发库隔离） |
| **生产**（内网 VM） | VM 离线包 | **同一份** `docker-compose.yml` + `docker-compose.offline.yml` + 预构建镜像，`.env` 设 `SPRING_PROFILES_ACTIVE=prod` | VM 上的 `its-my-go-*` 卷 |

⚠️ 开发与演示抢 3306/6379/9000/5672，**不能同时起**；生产在独立 VM 上，不受本机影响。

## 一键启动（演示环境）

前置：Docker Desktop 已启动。

```bash
./deploy.sh
```

Windows 用 `./deploy.ps1`；也可以统一用 npm（需要 Node ≥18，脚本会自动按平台转发到
`deploy.ps1` / `deploy.sh`，逻辑仍只有一份）：

```bash
npm run deploy
```

打开 `http://localhost:8088`。

首次启动会自动做四件事：

1. 从 `.env.example` 生成 `.env`；
2. 生成 JWT / 数据库 / RabbitMQ / MinIO 的随机密码；
3. 生成管理员 `admin` 和随机初始密码（打印一次，并写入 `.env`）；
4. 后端健康后，如果商品表为空，导入 44 个演示商品。

不想导入演示数据：

```bash
./deploy.sh up --no-seed
```

## 命令

| 命令 | 作用 |
|---|---|
| `./deploy.sh` | 启动全栈 |
| `./deploy.sh down` | 停止（保留数据卷） |
| `./deploy.sh logs` | 跟踪后端日志 |
| `./deploy.sh status` | 查看容器状态 |
| `./deploy.sh seed` | 重新导入演示商品 |
| `./deploy.sh reset` | 停止并删除所有数据卷（需输入 `yes`） |

PowerShell 用 `./deploy.ps1`，参数相同；跳过演示数据用 `./deploy.ps1 up -NoSeed`。

**npm 入口**（`package.json` 在仓库根，`scripts/npm-deploy.mjs` 只做跨平台转发，
真正的逻辑仍在 `deploy.sh` / `deploy.ps1`，不重复实现）：

| npm 命令 | 等价 |
|---|---|
| `npm run deploy` | `./deploy.sh`（Windows 下走 `deploy.ps1`） |
| `npm run deploy -- down` / `npm run deploy:down` | `./deploy.sh down` |
| `npm run deploy -- logs` / `npm run deploy:logs` | `./deploy.sh logs` |
| `npm run deploy -- status` / `npm run deploy:status` | `./deploy.sh status` |
| `npm run deploy -- seed` / `npm run deploy:seed` | `./deploy.sh seed` |
| `npm run deploy -- reset` / `npm run deploy:reset` | `./deploy.sh reset` |
| `npm run deploy -- up --no-seed` | `./deploy.sh up --no-seed` |

依赖只有 Node 本身，没有 npm 依赖（`npm install` 都不需要）；退出码与底层脚本一致，
`status` / `logs` 在 Docker 没启动时会明确报错（bash 与 PowerShell 行为已对齐）。

> 根目录 npm 还提供了开发/构建/测试转发：`npm run dev`、`dev:api`、`build`（=前端+后端 jar）、
> `type-check`、`test`（=`./mvnw test`）。它们不涉及 Docker，详见 README「本地开发」。

## 端口

| 服务 | 默认端口 | `.env` 变量 |
|---|---|---|
| 前端 | 8088 | `FRONTEND_PORT` |
| 后端 | 8080 | `BACKEND_PORT` |
| MySQL | 3306 | `MYSQL_PORT` |
| Redis | 6379 | `REDIS_PORT` |
| MinIO API / 控制台 | 9000 / 9001 | `MINIO_PORT` / `MINIO_CONSOLE_PORT` |
| RabbitMQ / 管理台 | 5672 / 15672 | `RABBITMQ_PORT` / `RABBITMQ_CONSOLE_PORT` |

改端口只改 `.env`。MinIO 端口变化不影响图片地址：浏览器访问的是前端同源路径
`/its-my-go-product-images/...`，由 Nginx 反代到 `minio:9000`。

## 常用配置

- 所有环境相关配置的真实值统一放根目录 `.env`（`.env.example` 只保留键名与安全的默认值 / 占位值）：
  MySQL 用 `DB_HOST` / `DB_PORT` / `DB_NAME`、Redis 用 `REDIS_HOST` / `REDIS_PORT` / `REDIS_DATABASE`、
  MinIO 用 `MINIO_ENDPOINT` / `MINIO_BUCKET` / `MINIO_*`、RabbitMQ 用 `RABBITMQ_*`、JWT 有效期用
  `JWT_EXPIRE_MINUTES`、上传限制用 `MAX_FILE_SIZE` / `MAX_REQUEST_SIZE`、SQL 明细日志级别用
  `LOG_LEVEL_MAPPER`；雪花 ID 节点号用 `SNOWFLAKE_WORKER_ID` / `SNOWFLAKE_DATACENTER_ID`（0–31，单实例保持 0，
  多实例必须各不相同）。测试 profile 固定连接 `its_mygo_test` 与 Redis db1，不受 `DB_NAME` / `REDIS_DATABASE` 影响。
- `MINIO_PUBLIC_ENDPOINT`：生成图片 URL 用的前缀，**默认 `/`**（同源相对路径）。
  容器内后端始终用 `http://minio:9000` 连接 MinIO，两者不能混。
  保持 `/` 即可；配成绝对地址会把主机名固化进数据库，换 IP 后历史图片全部失效
  （2026-11-05 的故障即此原因）。
- `VITE_TMAP_KEY`：订单地图的腾讯位置服务 Key。它是**构建期变量**，改了要重新
  `./deploy.sh`（会重建前端镜像）。
- `AGENT_GRPC_KEY` / `AGENT_IMPORT_KEY` / `AGENT_EVAL_KEY`：联合部署时由
  `./deploy.sh joint`（本仓库）自动写入，不需要手填；后两者不填时默认复用
  `AGENT_GRPC_KEY`。
- 管理员密码在 `.env` 的 `BOOTSTRAP_ADMIN_PASSWORD`；只在库中没有管理员时使用。
- `AFTER_SALE_*`：售后超时策略 —— `AFTER_SALE_REVIEW_HOURS`（商家审核时限，默认 48）、
  `AFTER_SALE_RETURN_CONFIRM_DAYS`（退货确认期，默认 7 天）、`AFTER_SALE_SCAN_INTERVAL_MS`
  （扫描间隔，默认 5 分钟）；`AFTER_SALE_SCAN_ENABLED=false` 可停掉自动处理。
  这是**扫描式**的，不需要 RabbitMQ。
- `ORDER_CREATE_*`：下单异步补账 —— `ORDER_CREATE_ASYNC=false` 退回同步补账（联调/排障用）、
  `ORDER_CREATE_TIMEOUT_SECONDS`（CREATING 超时，默认 120）、`ORDER_CREATE_SCAN_ENABLED`、
  `ORDER_CREATE_MAX_REPUBLISH`（超时重投次数，默认 3）。异步模式依赖 RabbitMQ
  （与超时关单共用同一实例，队列独立）。

## 联合部署客服智能体

**联合入口已收归本仓库**。`rag_helper` 目录用以下任一方式指定（不需要两个仓库同级）：
`RAG_HELPER_DIR` 环境变量 → 仓库根 `.rag-helper-dir` 文件（写入绝对路径）→ 默认 `../rag_helper`。

```bash
# 演示环境（Docker 全栈 + rag_helper，8088）
./deploy.sh joint            # Windows: .\deploy.ps1 joint
npm run deploy:joint         # npm 入口

./deploy.sh joint-down       # 停止两套（保留数据）
./deploy.sh joint-status     # 查看两套容器
./deploy.sh joint-logs       # 跟踪 agent 日志

# 开发环境（本机进程，5173/8083 + rag_helper venv 8001/8002/8003）
npm run dev:joint            # dev-infra 中间件 + nginx 入口 + 两边应用一起拉起
npm run dev:joint:status
npm run dev:joint:stop       # 停应用进程，并停掉 dev-infra 容器与 nginx（只停不删）
# 5 个服务各开一个控制台窗口（标题 "ItsMyGo - <服务名>"）实时显示日志，
# 同一份输出同时写入 .dev-logs/<服务名>.log（窗口关了日志仍继续写）

# 浏览器/脚本统一访问 http://localhost:9090（/ → Vite、/api 与 /internal → Java、图片 → MinIO）
# 手动只起 nginx 入口：
cd dev-infra && docker compose --env-file .env --profile proxy up -d dev-nginx
```

> nginx 入口的 upstream 端口由 `dev-infra/.env` 的 `JAVA_PORT` / `VITE_PORT` / `MINIO_PORT`
> 控制（缺省 8083 / 5173 / 9000）；Java 端口变了只需改这里，调用方始终访问 9090。
> gRPC（8003）是内部服务，仍由 Java 直连，不走 nginx。

`joint` 会自动：检查/生成 rag_helper `.env` 与共享密钥 → 写两边的 `AGENT_GRPC_KEY` /
`AGENT_IMPORT_KEY` → 起 ItsMyGo → 起 rag_helper 并接入 `its-my-go-net` →
等 agent 就绪。Java 通过 `rag-agent:8003` / `rag-import:8001` / `rag-chat:8002` 访问 agent，
agent 通过 `its-my-go-backend:8080` 回调 Java。

> `rag_helper` 仓里的 `deploy.sh joint` / `deploy.ps1 joint` 现在只是**转发**到本仓库；
> 它的 `logs` / `status` / `reset` 仍管理自己的容器。

## 生产（演示）部署：内网 VM

> ⚠️ 本项目**没有真实的线上生产**（定位是练手 / 简历项目）。文档里说「生产」，
> 指的是一台内网 VM 上的演示环境。这一节只记录**已核实的事实**和**已知缺口**，
> 动手前先看完，别按本地开发的习惯想当然。

**机器与网络**（2026-12-01 变更）：

| 项 | 值 |
|---|---|
| 访问入口 | `http://10.176.144.106:8088`（前端 Nginx） |
| VM IP | DHCP 分配 `10.176.144.106/24`（原静态 `10.184.171.106/24` 在新网络不可达） |
| 网关 / DNS | 网关 `10.176.144.138`；DNS 由 DHCP 下发（systemd-resolved） |
| 网络由谁配 | `ens33` 桥接；netplan 已改为 `dhcp4: true`，cloud-init 网络配置保持禁用；原静态配置备份在 `/etc/netplan/50-cloud-init.yaml.bak-20261201` |

⚠️ 2026-12-01 宿主机换到 `10.176.144.0/24` 的 Wi-Fi 后，VM 原静态 IP `10.184.171.106`
不可达，已改为 DHCP 并拿到现在的地址。**建议在路由器上给 VM 的 MAC（`00:0c:29:5a:98:43`）
做 DHCP 保留**，否则 IP 可能变化；变化后同步改 `~/.ssh/config` 的 `itsmygo-vm`、本文与 HANDOFF。
图片已同源化（数据库只存相对路径），换 IP 不再导致历史图片失效。

> 历史事故：2026-11-05 曾因 IP 漂移（数据库固化绝对 URL）导致图片全部失效；
> 同源化改造后该问题已消除。旧静态 IP 时代的「不要改回 DHCP」告警自 2026-12-01 起作废。

**换网络后找 IP**：VM 用 DHCP，宿主机换 Wi-Fi / 手机热点后地址会变。用

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts\vm-ip.ps1 -UpdateSsh
```

通过 VMware Tools 读取 VM 当前 IP，并自动更新 `~/.ssh/config` 的 `itsmygo-vm`
（不需要客户机密码，也不需要 VM 有网络）；`-Connect` 更新后直接登录，VM 未开机时加 `-Start`。

**部署形态**：

- 全栈靠 `docker compose`；容器 / 卷一律 `its-my-go-*`，网络 `its-my-go-net`
  （与 rag_helper 联合部署共用）。
- 所有服务都配了 `restart: unless-stopped`（2026-12-01 起）：VM 崩溃 / 重启后
  mysql、redis、minio、backend、frontend 会自动拉起（此前只有 RabbitMQ 有）；
  启动时 Docker 并行起容器，后端靠自身重连与重启策略兜底。
- VM **拉不到 Docker Hub**，用的是**仓库外的离线部署包**：镜像在本地打成
  `its-my-go-*:local`，由 VM 上的 `docker-compose.offline.yml` 覆盖固定 tag。
  这个覆盖文件**不在仓库里**，所以「换机器 / 重新发版」不能指望
  `docker compose up --build` 能跑通，得重新打离线包。
- 图片必须**同源**：`.env` 保持 `MINIO_PUBLIC_ENDPOINT=/`（默认即 `/`），数据库只存
  `/its-my-go-product-images/...` 相对路径，浏览器请求由前端 Nginx 反代到 `minio:9000`；
  客服召回图走 `/rag-images/` → `host.docker.internal:9000`。
  **一旦配成绝对地址，主机名就会固化进库，换 IP 后历史图片全部失效。**
- 联合部署的 agent 地址用 `RAG_*` 前缀变量（`RAG_AGENT_GRPC_TARGET=rag-agent:8003`、
  `RAG_AGENT_IMPORT_URL=http://rag-import:8001`、`RAG_AGENT_EVAL_URL=http://rag-chat:8002`），
  本地调试用的 `AGENT_GRPC_TARGET=127.0.0.1:8003` 不会进容器。
- 数据库 schema 由 Flyway 在启动时迁到最新（当前 v49）；数据在命名卷
  `its-my-go-mysql-data` 里，**`./deploy.sh reset` 会删卷**，在 VM 上别随手跑。
- **一键启停 / 状态**（VM 的 `~/itsmygo-offline/` 下，都是离线包自带脚本）：

  | 脚本 | 作用 |
  |---|---|
  | `./start.sh` | **启动生产全栈**（实际是 `exec install.sh`）：导入离线镜像 → 两套 compose `up -d` → 等 health → 库为空时恢复数据；**幂等**，VM 重启 / 整包重启后用它 |
  | `./status.sh` | 查看容器（`docker ps` 排序输出） |
  | `./stop.sh` | 停止两套栈（保留数据卷），并清理构建缓存 / 悬空镜像 / 临时构建文件 |
  | `./install.sh` | `start.sh` 调用的实际脚本；首次部署与重装也用它 |

  > `start.sh` = `install.sh` 的包装，只负责“启动/恢复”，**不负责更新镜像**；
  > 换版本仍按下面的发版流程替换 `images/zz-*.tar` 后再 `docker load`。
- **发版流程**（VM 拉不到 Hub，镜像必须在开发机打好再传）：
  1. 开发机：`docker compose build backend frontend`（或本地离线打包 jar 后构建运行时镜像），
     产物 tag 固定为 `its-my-go-backend:local` / `its-my-go-frontend:local`；
  2. `docker save -o zz-itsmygo.tar its-my-go-backend:local its-my-go-frontend:local`；
  3. `scp` 覆盖 VM 的 `~/itsmygo-offline/images/zz-itsmygo.tar`，同时同步
     `docker-compose.yml`（离线覆盖文件不动）；
  4. VM：`./stop.sh` → `docker rmi` 旧 `its-my-go-*` → `docker load -i images/zz-itsmygo.tar`
     → 在 `ItsMyGo/` 里 `docker compose -f docker-compose.yml -f docker-compose.offline.yml up -d --no-build --pull never`；
  5. 验收：`/api/health`、`flyway_schema_history` 最新版本、容器 healthy。
  - ⚠️ **不要用 `start.sh` / `install.sh` 做发版**：它们只“启动/恢复”，不会替换镜像；
    且 `install.sh` 会恢复 `data/product-images.sql`（脚本里写的是
    `http://__VM_IP__:9000/...` 绝对地址，会把同源化改回去）
    （2026-11-05 已把该脚本的 sed 改成去掉主机名、只留相对路径；以后更新离线包别忘了带上）。
- **prod profile**：`docker-compose.yml` 的 backend 已透传 `SPRING_PROFILES_ACTIVE`
  （默认空 = 开发行为），VM 的 `ItsMyGo/.env` 里设 `SPRING_PROFILES_ACTIVE=prod`。

**现状与缺口**（都是「知道但未做」，不是遗漏）：

| 项 | 现状 |
|---|---|
| HTTPS / 域名 | ❌ 没有，纯 HTTP + IP 访问 |
| prod profile | ✅ 2026-11-05 起 `docker-compose.yml` 透传 `SPRING_PROFILES_ACTIVE`，VM 的 `ItsMyGo/.env` 已设 `prod`（日志级别按 `application-prod.yml`，关 SQL 明细） |
| 备份 / 恢复 | ❌ 仓库内没有任何备份配置或脚本 |
| 监控告警 | ❌ 没有；只有 `/api/health` 可探活 |
| 单实例假设 | ⚠️ SSE 在线状态是进程内注册表、`@Scheduled` 的布隆过滤器预热与订单扫描都按单实例写；多实例部署需要另外改造 |
| 凭据 | ⚠️ VM 的 SSH 账号 / 密钥**不在仓库**（凭据不进 Git），接手时向用户要；MinIO 凭据留空时由 `deploy.sh` 自动生成（**不要再使用 minioadmin**），9000/9001 默认只绑 `127.0.0.1`；需要对外时显式设 `MINIO_BIND_HOST`，且**不要暴露到公网** |
| 可达性 | ✅ 2026-12-01 已核实：从开发机 `ssh itsmygo-vm`（`10.176.144.106`）正常；8088 `/api/health` 与首页均 200，Flyway 已迁到 v47，客服 `127.0.0.1:8002/health` 返回 ok（2026-11-05 旧静态 IP 时代曾核实过一次；此前探测超时是 VM 当时没开机） |
| 离线包数据脚本 | ⚠️ `data/product-images.sql` 写的是绝对地址，`install.sh` 会无条件执行；已在 VM 侧改成相对路径，见上面「发版流程」 |

## 手工 Compose

不使用脚本时：

```bash
cp .env.example .env
# 手工路径需要自己填 DB / MinIO 凭据和 BOOTSTRAP_ADMIN_*
docker compose up -d --build
docker compose --profile seed run --rm seed
```

## Docker Hub 拉不动

本机访问 Docker Hub 可能超时。先用国内镜像站拉基础镜像，再打成标准名：

```bash
docker pull docker.m.daocloud.io/library/mysql:8.0
docker tag docker.m.daocloud.io/library/mysql:8.0 mysql:8.0
```

需要：`maven:3.9.9-eclipse-temurin-17`、`eclipse-temurin:17-jre`、`node:22-alpine`、
`nginx:1.27-alpine`、`mysql:8.0`、`redis:7-alpine`、`minio/minio:latest`、
`rabbitmq:4-management`。

## 本地开发（不用 Docker 跑应用）

复用本机已有的 `mysql` / `redis` / `minio`，后端 `./mvnw spring-boot:run`，
前端 `cd frontend && npm run dev`。中间件启停与联合启动见根目录 `README.md`「本地开发」一节。
