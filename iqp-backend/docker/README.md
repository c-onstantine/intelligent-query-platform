# IQP 中间件编排（Docker 宿主机）

本目录用于在 Docker 宿主机（示例为 CentOS 7 虚机，地址按实际环境填写）上用 Docker Compose 启动 IQP 应用所需的中间件：

| 服务 | 镜像 | 用途 | 宿主机端口 |
|---|---|---|---|
| postgres | `pgvector/pgvector:pg17` | 主数据库 + pgvector 向量检索 | 5432 |
| redis | `redis:7-alpine` | 缓存 | 6379 |

> LLM / Embedding 走**外部 OpenAI 兼容 API**，不在此 compose 内（由 IQP 应用侧通过 `iqp.llm.*` 配置指向你的服务）。
> IQP 应用本身**不在** compose 中，按你的习惯在本机/开发机运行。

## 一、首次部署步骤

```bash
# 1. 进入目录
cd iqp-backend/docker

# 2. 生成并编辑环境变量（必改两处密码）
cp .env.example .env
# 编辑 .env：
#   IQP_DB_PASSWORD      改成强密码（≥16 位随机）
#   IQP_REDIS_PASSWORD   改成强密码（≥16 位随机）
#   若虚机 5432/6379 被占用，改 IQP_PG_PORT / IQP_REDIS_PORT

# 3. 拉取/导入镜像（内网离线环境参考）
docker pull pgvector/pgvector:pg17
docker pull redis:7-alpine
# 若虚机无外网，在有网主机 save 后 load：
#   docker save pgvector/pgvector:pg17 redis:7-alpine > iqp-middleware.tar
#   scp iqp-middleware.tar <docker-host>:/tmp/ && docker load -i /tmp/iqp-middleware.tar

# 4. 启动
docker compose up -d

# 5. 查看状态（两个服务应为 healthy）
docker compose ps

# 6. 验证 Postgres
docker exec -it iqp-postgres psql -U iqp -d iqp -c "SELECT extversion FROM pg_extension WHERE extname='vector';"
# 期望输出 vector 扩展版本号

# 7. 验证 Redis
docker exec -it iqp-redis redis-cli -a "<你的 IQP_REDIS_PASSWORD>" ping
# 期望输出 PONG
```

## 二、应用侧连接（本机运行 iqp-backend 时）

应用通过环境变量读取中间件地址（见 `application.yml`），本机启动前设置：

```bash
# 数据库（指向宿主机）
export IQP_DB_URL="jdbc:postgresql://<docker-host>:5432/iqp"
export IQP_DB_USERNAME="iqp"          # 与 .env 的 IQP_DB_USERNAME 一致
export IQP_DB_PASSWORD="<.env 中 IQP_DB_PASSWORD>"

# Redis（指向宿主机）
export IQP_REDIS_HOST="<docker-host>"
export IQP_REDIS_PORT="6379"
export IQP_REDIS_PASSWORD="<.env 中 IQP_REDIS_PASSWORD>"
```

> 宿主机防火墙：CentOS 7 默认 firewalld 可能拦截 5432/6379。若连接被拒，放行端口：
> ```bash
> sudo firewall-cmd --permanent --add-port=5432/tcp
> sudo firewall-cmd --permanent --add-port=6379/tcp
> sudo firewall-cmd --reload
> ```

## 三、数据库初始化（SQL）

- **建表 DDL**：由 IQP 应用的 **Flyway** 自动执行（`iqp-backend/src/main/resources/db/migration/V1__init.sql`），含 `CREATE EXTENSION vector` 与全部业务表。**无需手动执行**，容器也不再挂载任何 initdb 脚本，`public` schema 完全交给 Flyway 管理。
- **admin 用户**：由应用层 `AdminInitRunner` 在首次启动时通过环境变量 `IQP_ADMIN_PASSWORD` 生成（BCrypt 哈希无法手写进 SQL）。本机启动应用前需：
  ```bash
  export IQP_ADMIN_PASSWORD="<admin 登录密码>"
  ```

## 四、LLM / Embedding（外部 API）

应用通过 `iqp.llm.*` 与 `iqp.embedding.*` 连接 OpenAI 兼容服务（GLM/DeepSeek/Qwen/vLLM 等）：

```bash
export LLM_BASE_URL="https://<你的 OpenAI 兼容端点>/v1"
export LLM_API_KEY="<api-key>"
export LLM_MODEL="<模型名，如 gpt-4o / deepseek-chat / qwen-max>"
export EMBEDDING_BASE_URL="<同上>"
export EMBEDDING_API_KEY="<同上>"
export EMBEDDING_MODEL="text-embedding-3-small"
```

## 五、运维

```bash
# 看日志
docker compose logs -f postgres
docker compose logs -f redis

# 停止（数据保留在命名卷，重启不丢）
docker compose down

# 彻底删除（含数据卷，慎用！）
docker compose down -v

# 备份数据（命名卷 → tar）
docker run --rm -v iqp_default_iqp_pg_data:/data -v /tmp:/backup alpine \
  tar czf /backup/iqp_pg_backup_$(date +%Y%m%d).tar.gz -C /data .
```

> 卷名前缀：compose 项目名默认为目录名（`default` 或所在目录名）。若实际卷名不同，用 `docker volume ls | grep iqp_pg` 确认。

## 六、目录结构

```
docker/
├── docker-compose.yml          # 编排（PG + Redis）
├── .env.example                # 环境变量模板
├── .env                        # 实际配置（不提交 git）
└── README.md
```

> AI生成
