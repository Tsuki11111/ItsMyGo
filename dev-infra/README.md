# 本地开发统一基础设施（dev-infra）

**环境定位：开发环境**——只起中间件，应用在本机跑（ItsMyGo 的 `mvnw`/`vite`、rag_helper 的 venv）。
演示环境用 `./deploy.sh`（根 `docker-compose.yml`），生产环境在 VM 上用离线包（同款根 compose）。
三者数据与端口隔离，不要同时起。

把 ItsMyGo 与 rag_helper 开发时用到的所有基础设施容器，收进**一个 Docker Compose 项目**，
Docker Desktop 的 Containers 页面只显示一个 `dev-infra` 分组。

> 本目录在 ItsMyGo 仓库内：`docker-compose.yml` 与 `README.md` 入库；
> `.env`（凭据）和 `backup/`（数据库备份）已被仓库 `.gitignore` 排除，不会提交。

## 包含的容器

| 容器 | 端口 | 用途 |
|---|---|---|
| `mysql` | 3306 | ItsMyGo 开发库（`its_mygo` / `its_mygo_test`）+ 其他项目库 |
| `redis` | 6379 | ItsMyGo / rag_helper 共用缓存与任务状态 |
| `minio` | 9000/9001 | ItsMyGo 商品图 + rag_helper/Milvus 对象存储 |
| `its-my-go-rabbitmq` | 5672/15672 | ItsMyGo M31 下单异步补账 |
| `mongo` | 27017 | rag_helper 会话 / 运行记录 |
| `mongo-express` | 8081 | Mongo 管理界面 |
| `milvus-etcd` + `milvus-standalone` | 19530/9091 | rag_helper 向量库 |
| `attu` | 8000 | Milvus 管理界面 |
| `its-my-go-dev-nginx` | 9090 | 本地固定入口（`dev:joint` 自动启动；手动用 `--profile proxy`）：`/` → Vite、`/api` 与 `/internal` → Java、图片 → MinIO |
| `neo4j` | 7474/7687 | rag_helper 知识图谱（**可选，默认不启动**，`--profile kg` 才起） |
| `elasticsearch` / `kibana` / `qdrant` | 9200/5601/6333 | legacy（默认不启动，`--profile legacy` 才起） |

## 关键说明

- 所有数据卷都是 `external: true`，指向**原有已存在的卷**（如 `docker_mysql_data`、
  `rag_helper-mongo-data`、`its-my-go-rabbitmq-data`），切换容器**不会丢数据**；
- `docker compose down` **不会**删除 external 卷；
- 容器名、端口保持不变，两个项目的 `.env` / 脚本不用改；
- `.env` 保存与现有数据卷匹配的密码（MySQL / MinIO / RabbitMQ / Neo4j），
  **不要提交到 git**（本目录在 ItsMyGo 仓库内，`.env` / `backup/` 已加入 `.gitignore`）。

## 本地固定入口（nginx，dev:joint 自动启动）

**本地所有 HTTP 访问统一走一个地址 `http://localhost:9090`**：
`/` → Vite（5173）、`/api` 与 `/internal` → Java（8083）、
`/its-my-go-product-images` 与 `/rag-images` → MinIO（9000），HMR WebSocket 与 SSE 都走这条入口。
`npm run dev:joint` 会自动带 `--profile proxy` 启动它，不再需要单独命令。

手动只起入口：

```bash
docker compose --env-file .env --profile proxy up -d dev-nginx
```

端口跟随 `dev-infra/.env`（缺省 8083 / 5173 / 9000），Java 端口变了在 `.env` 里加：

```dotenv
JAVA_PORT=8083      # 与 ItsMyGo 根 .env 的 SERVER_PORT 保持一致
VITE_PORT=5173
MINIO_PORT=9000
DEV_PROXY_PORT=9090 # 与 ItsMyGo 根 .env 的 DEV_PROXY_PORT 保持一致
```

> 前提：Vite 固定在 5173。若 5173 被占用（Vite 自动换 5174），入口会打不开，
> 需要先释放 5173 再启动 dev server。

## 常用命令

```bash
cd dev-infra      # 仓库根 / ItsMyGo 下

# 启动全部基础设施（不含可选组件；neo4j 默认不启动）
docker compose --env-file .env up -d

# 手动起本地固定入口（dev:joint 会自动起，一般不用单独跑）
docker compose --env-file .env --profile proxy up -d dev-nginx

# 可选：知识图谱（rag_helper 需要 NEO4J_ENABLED=true 时才用）
docker compose --env-file .env --profile kg up -d neo4j

# 只起/重启单个
docker compose --env-file .env up -d mysql redis minio
docker compose --env-file .env restart rabbitmq

# 查看 / 停掉（保留数据卷）
docker compose --env-file .env ps
docker compose --env-file .env down

# legacy 设施（当前两个项目都不依赖）
docker compose --env-file .env --profile legacy up -d
```

两个应用仍按各自项目的方式本地跑：

```bash
# ItsMyGo
cd C:\Users\28470\IdeaProjects\ItsMyGo && ./mvnw spring-boot:run
cd frontend && npm run dev

# rag_helper（本地 venv）
cd D:\PycharmProjects\rag_helper
.venv\Scripts\python.exe -m app.entrypoints.import_http   # 8001
.venv\Scripts\python.exe -m app.entrypoints.agent_http    # 8002
.venv\Scripts\python.exe -m app.entrypoints.agent_grpc    # 8003
```
