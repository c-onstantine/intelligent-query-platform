<div align="center">

<img src="iqp-frontend/public/logo.png" width="128" alt="IQP Logo" />

# 智能问数平台

**Intelligent Query Platform（IQP）**

用自然语言，直接查询业务数据 🎯

[![Vue 3](https://img.shields.io/badge/Vue-3.4-4FC08D?logo=vuedotjs&logoColor=white)](https://vuejs.org/)
[![Element Plus](https://img.shields.io/badge/UI-Element%20Plus-409EFF)](https://element-plus.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Java](https://img.shields.io/badge/Java-17-007396?logo=openjdk&logoColor=white)](https://openjdk.org/)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL%20%2B%20pgvector-4169E1?logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Redis](https://img.shields.io/badge/Redis-7-DC382D?logo=redis&logoColor=white)](https://redis.io/)
[![Status](https://img.shields.io/badge/Status-V1%20已交付-success)](docs/2026-12-01-iqp-demo-guide.md)

让**不会 SQL 的业务人员**通过自然语言直接查询业务数据，并获得可视化结果。

</div>

---

## ✨ 核心价值

| 价值 | 说明 |
|------|------|
| 📏 **口径统一** | 语义层（模型 / 维度 / 度量 / Join）+ 五类指标（SIMPLE / RATIO / DERIVED / CUMULATIVE / CONVERSION）保证核心指标在任何问法下口径一致 |
| 🌊 **长尾覆盖** | 未建模数据由 NL2SQL 通道兜底，语义层未命中或校验失败自动降级，平台冷启动即可用 |
| 🛡️ **安全可控** | 行级权限 AST 注入 + 列级 MASK/DENY + SQL 只读白名单，权限防线独立于 LLM 输出，不可被提示注入绕过 |
| 🔄 **持续进化** | 澄清式交互 + 赞踩回流评测集 + 回归评测运行，准确率随使用持续提升 |

## 🖼️ 界面速览

> 截图取自本机真实运行环境（演示库 `iqp_demo` 电商数据），数据源主机地址已做脱敏处理。

**登录页**

![登录页](img/01-login.png)

**智能问数** — 语义层命中后给出自然语言结论 + 图表 + 查询结果，可展开 SQL、查看引用指标与数据源、继续追问、点赞点踩并分享

![智能问数](img/02-chat.png)

**数据源管理** — PG / MySQL 数据源、AES-GCM 加密存储、保存前后两条连通性测试路径、元数据同步与 Excel 导入

![数据源管理](img/03-datasource.png)

**表结构配置** — 表与字段的业务名称、主题、枚举字典、问数开关（关闭即从向量库移除）

![表结构配置](img/04-tables.png)

**语义模型** — 模型 / 维度 / 度量 / Join 四要素编辑，主实体、时间维度、维度类型与枚举字典可视化配置

![语义模型](img/05-semantic-model.png)

**指标管理** — 单度量 / 比率 / 表达式 / 累计 / 转化五类指标，支持 SQL 预览与口径筛选

![指标管理](img/06-metrics.png)

**数据权限** — 行级权限树形条件（编译后注入查询 WHERE）、列级脱敏 / 隐藏、数据源访问绑定

![数据权限](img/07-permission.png)

**可观测** — LLM 调用按 step 记录 tokens、耗时与状态，查询执行日志可按数据源、通道、时间检索

![调用日志](img/08-llm-logs.png)

## 🧩 已实现功能

### 语义层与指标

- **语义模型** — 模型 / 维度 / 度量 / Join 四要素；BFS 生成树只 JOIN 本次查询实际涉及的模型；Join 关系带基数（`MANY_TO_ONE` 等）与一对多放大校验
- **五类指标** — `SIMPLE`（单度量）、`RATIO`（比率，分子分母均引用指标 + 两侧独立口径筛选 + `NULLIF` 除零保护）、`DERIVED`（指标间表达式递归解析，内联展开带环检测）、`CUMULATIVE`（MTD / YTD / ROLLING 累计）、`CONVERSION`（转化率，转化实体 + 时间窗）
- **查询能力** — 时间粒度 `day/week/month/quarter/year`；单指标 `cur_value/prev_value/change_value/change_rate`、多指标批量同环比；`alignSamePeriod` 同期对齐；维度白名单（`allowedDimensions` 同时约束维度、筛选维度与时间维度）
- **口径治理** — 指标级筛选器固化口径、枚举字典 `CASE WHEN` 翻译、指标 SQL 预览、指标向量化与批量重建
- **指标归属** — 指标绑定数据源，指标名在同一数据源内唯一

### 智能问数主链路

- **双通道架构** — LLM-1（问句改写 / 指代消解 / 意图识别 / 指标匹配 / 参数抽取）→ 语义层确定性 SQL 或 NL2SQL 兜底 → `SecurityQueryExecutor` 统一执行 → LLM-2（答案总结 + 图表推荐）
- **SSE 流式输出** — `POST /chat/conversations/{id}/messages/stream` 事件流式推送，前端逐段渲染
- **降级语义** — 语义层无命中、维度越权、校验失败自动降级 NL2SQL，保证任何问法都有结果
- **澄清式交互** — 意图不明时返回 `need_clarification` + 候选选项，前端选项卡片继续追问
- **会话管理** — 多会话并发、会话重命名、批量删除、消息历史与单条消息重放
- **稳定性** — 单用户并发限流（`max-user-concurrent`）、Redis 短期缓存（问句 + 数据源 + 权限指纹，默认 5 分钟）、LLM 调用超时与重试

### NL2SQL 引擎

- **混合召回** — 指标召回 = pgvector 语义向量 + `ILIKE` 精确关键词，RRF 融合排序
- **两阶段表/字段召回** — 先表级 top-k 再字段级 top-k，控制 Schema 注入长度
- **Few-shot 示例库** — SQL 示例按"字面匹配 + 向量检索"双路召回注入 Prompt
- **SQL 生成与自修复** — JSqlParser 4.9 AST 只读白名单校验，失败携带错误原因重试
- **方言适配** — 16 种数据库方言要点注入（MySQL / MariaDB / TiDB / OceanBase / Doris / StarRocks / PostgreSQL / GaussDB / KingbaseES / Oracle / SQL Server / 达梦 / ClickHouse / Hive / DB2 / SQLite），其中 MySQL 与 PG 两大协议系共 9 种内置驱动可直接建连

### 安全与权限

- **认证** — 自建 JWT（携带 `ver` 版本号，改密 / 禁用 / 踢出立即失效）、BCrypt、登录失败锁定（默认 5 次 / 15 分钟）、审计日志
- **RBAC** — 角色 + 菜单树 + 按钮权限，前端路由守卫仅做体验、后端接口强制校验
- **行级权限** — `filter_tree` 树形条件编译 + AST 注入 `WHERE`，支持按用户 / 角色绑定；提供规则试跑接口
- **列级权限** — `DENY`（执行前 AST 预检直接 403）与 `MASK`（结果集按 SELECT 源列匹配后置零脱敏），聚合表达式同样生效
- **数据边界** — 数据源访问绑定（用户 / 角色双绑定）+ 工作空间成员可见性
- **统一出口** — 所有目标库查询必经 `SecurityQueryExecutor`：权限注入、列脱敏、`query_log` 记录只写一处
- **SQL 安全网关** — 单条 SELECT 白名单、禁止写操作 / DDL / 危险函数、注释剥离、超时 30s、行数上限 10 万
- **开放接口鉴权** — API Key 签发 / 吊销，MCP 与分享链接独立鉴权

### 数据源与元数据

- **数据源管理** — CRUD、密码 AES-GCM 加密存储、保存前与已保存两条连通性测试路径、HikariCP 动态连接池按需懒加载
- **元数据采集** — 全量同步表 / 字段 / 类型 / 注释；表与字段的业务名、角色（维度 / 度量）、枚举字典、`chatEnabled` 开关（自动写入 / 删除 TABLE 向量）
- **Excel 导入** — 以 Excel 建表并导入数据，快速搭演示库

### 运营、治理与开放

- **反馈闭环** — 赞 / 踩（踩必选原因）自动沉淀 bad case，可一键转为 SQL 示例或评测案例
- **评测运营** — 评测案例标注 `expectedSql` + 批量回归运行 + 准确率报告
- **术语库** — 业务术语 → 字段 / 指标映射，问句改写时注入
- **快捷查询** — 问句收藏与一键重问
- **推荐问题** — 基于问数历史与指标分布推荐下一问
- **数据预测** — 最小二乘线性回归 + 近期残差修正 + 80% 置信区间，代码算数、LLM 只解读
- **指标波动归因** — 总量 → 维度成员拆解 → 贡献度排序 + 长尾残差「其他」；仅可加指标（`SIMPLE` + `SUM`/`COUNT`）做贡献度拆分，比率 / 派生 / 累计类自动降级为成员自身对比；指标管理行内与问数回答「为什么变化」双入口
- **可观测** — `traceId` 贯穿全链路、`llm_call_log`（step / tokens / 耗时 / 错误）、`query_log`（SQL / 行数 / 耗时 / 查询计划）、运营看板（赞踩比、通道分布、趋势）
- **分享与出图** — 消息生成分享 token，公开分享页 + 服务端 PNG 出图
- **MCP 协议** — `iqp_query`、`iqp_list_metrics` 两个工具，外部 AI 助手可安全复用问数链路

## 🏗️ 架构（当前实现）

```
┌───────────────────────────────────────────────────────────────┐
│  前端层  Vue 3 + Vite + Element Plus + ECharts + Pinia           │
│  问数对话(SSE) │ 数据管理(7) │ 系统管理(6) │ 运维监控(2) │ 分享页  │
├───────────────────────────────────────────────────────────────┤
│  应用服务层  Spring Boot 3.2 + Java 17（单体模块化）              │
│  会话/消息 │ 澄清 │ 反馈/收藏 │ 推荐 │ 预测 │ 术语/SQL示例 │ 评测  │
│  分享 │ MCP │ 工作空间 │ 系统配置                                │
├───────────────────────────────────────────────────────────────┤
│  AI 引擎层  OpenAI 兼容协议（可替换 GLM / DeepSeek / Qwen / vLLM） │
│  LLM-1 改写+意图+指标匹配+参数抽取 → LLM-2 总结+图表解读          │
│  统一 LlmInvoker 埋点（llm_call_log：step/tokens/耗时/错误）      │
├───────────────────────────────────────────────────────────────┤
│  语义层引擎（确定性，无 LLM）  MetricQueryEngine                  │
│  指标递归解析 → BFS Join 生成树 → 时间粒度/同环比/枚举翻译        │
│  标识符白名单 + 全值参数化（同一输入永远产出同一条 SQL）           │
├───────────────────────────────────────────────────────────────┤
│  NL2SQL 引擎（LLM 通道）                                        │
│  混合召回(向量+ILIKE+RRF) → 两阶段表/字段召回 → SQL 生成          │
│  → JSqlParser AST 白名单校验 → 带错误信息自修复重试               │
├───────────────────────────────────────────────────────────────┤
│  权限与安全层（两通道统一出口 SecurityQueryExecutor）             │
│  RBAC 菜单/按钮 │ 行权限 filter_tree AST 注入 │ 列 MASK/DENY     │
│  数据源绑定 + 工作空间 │ 只读白名单 │ 超时 30s / 10 万行 / 并发 2 │
│  query_log │ llm_call_log │ traceId 全链路                        │
├───────────────────────────────────────────────────────────────┤
│  存储层  PostgreSQL + pgvector │ Redis │ 目标业务库（MySQL/PG 协议系）│
└───────────────────────────────────────────────────────────────┘
```

> 关键铁律：**LLM 不算数不拼 SQL**（数字计算与语义层 SQL 全部代码完成）；**查询统一出口**（权限、脱敏、留痕不可绕过）；**埋点贯穿**（每次 LLM 调用 step 级记录）。

## 🚀 快速开始

### 环境要求

| 依赖 | 版本 | 说明 |
|------|------|------|
| JDK | 17+ | 后端编译运行 |
| Maven | 3.8+ | 后端构建 |
| Node.js | 18+ | 前端构建 |
| Docker | 24+ | 中间件编排（也可直连已有 PG/Redis） |
| LLM API | OpenAI 兼容 | 外部服务，如 DashScope / SiliconFlow / vLLM |

### 1️⃣ 启动中间件（PostgreSQL + pgvector + Redis）

```bash
cd iqp-backend/docker
cp .env.example .env
# 编辑 .env：设置 IQP_DB_PASSWORD / IQP_REDIS_PASSWORD（强密码，≥16 位随机）
docker compose up -d
docker compose ps    # postgres / redis 应为 healthy
```

> 使用镜像：`pgvector/pgvector:pg17`（含 pgvector 向量扩展）、`redis:7-alpine`

### 2️⃣ 配置并启动后端

后端启动时自动加载 `iqp-backend/.env`（已被 gitignore，勿提交真实密钥）：

```bash
cd iqp-backend

cat > .env << 'EOF'
# 平台库（PostgreSQL + pgvector）
IQP_DB_URL=jdbc:postgresql://localhost:5432/iqp
IQP_DB_USERNAME=iqp
IQP_DB_PASSWORD=<docker compose 中设置的数据库密码>

# Redis
IQP_REDIS_HOST=localhost
IQP_REDIS_PORT=6379
IQP_REDIS_PASSWORD=<docker compose 中设置的 Redis 密码>

# 安全（随机生成，勿泄漏）
IQP_JWT_SECRET=<48+ 随机字符串>
IQP_AES_KEY=<32 字节随机数的 Base64>
IQP_ADMIN_PASSWORD=<admin 初始密码>

# LLM（OpenAI 兼容端点）
LLM_BASE_URL=<如 https://dashscope.aliyuncs.com/compatible-mode/v1>
LLM_API_KEY=<your-api-key>
LLM_MODEL=<如 qwen-max / deepseek-chat / glm-4>

# Embedding（维度必须与 iqp.embedding.dimensions 一致，默认 1024）
EMBEDDING_BASE_URL=<同上或其它兼容端点>
EMBEDDING_API_KEY=<your-api-key>
EMBEDDING_MODEL=<如 BAAI/bge-m3 / text-embedding-v3>
EOF

mvn spring-boot:run
```

平台库表结构与向量列由 **Flyway** 自动迁移（`db/migration/V1__init.sql` ~ `V17__attribution_config.sql`），无需手动建表。

> ⚠️ Embedding 输出维度必须与 `iqp.embedding.dimensions`（默认 1024）以及迁移后的 `vector(1024)` 列一致，否则写入向量时报维度不匹配。

### 3️⃣ 启动前端

```bash
cd iqp-frontend
npm install
npm run dev          # http://localhost:5173（/api 自动代理到 8080）
```

首次启动后使用 `admin` + `IQP_ADMIN_PASSWORD` 登录；建库、建数据源、造数与全功能实操可参考 [演示教程](docs/2026-12-01-iqp-demo-guide.md)。

## 📡 API 一览

REST 风格，前缀 `/api/v1`：

| 模块 | 主要端点 |
|------|---------|
| 认证 | `POST /auth/login`、`GET /auth/me`、`GET /auth/menus` |
| 用户 | `GET/POST /users`、`PUT /users/{id}`、`PUT /users/{id}/status`、`PUT /users/{id}/password`、`PUT /users/{id}/roles` |
| 角色与菜单 | `GET/POST /roles`、`PUT /roles/{id}`、`GET /roles/menu-tree`、`GET/PUT /roles/{id}/menus` |
| 数据源 | `POST/GET /datasources`、`PUT/DELETE /datasources/{id}`、`POST /datasources/test`、`POST /datasources/{id}/test`、`POST /datasources/{id}/sync`、`POST /datasources/{id}/excel` |
| 表结构 | `GET /tables`、`GET /tables/count`、`GET /tables/{id}`、`PUT /tables/{id}`、`PUT /tables/{id}/columns` |
| 语义模型 | `GET/POST /semantic-models`、`GET/PUT/DELETE /semantic-models/{id}`、`POST /semantic-models/generate` |
| 指标 | `GET/POST /metrics`、`GET/PUT/DELETE /metrics/{id}`、`POST /metrics/{id}/preview`、`POST /metrics/{id}/revectorize`、`POST /metrics/revectorize-batch` |
| 确定性查询 | `POST /queries`（语义层 SQL 编译与执行） |
| 指标归因 | `POST /insights/attribute`（总量 + 维度成员贡献度拆解） |
| 智能问数 | `POST/GET /chat/conversations`、`PUT /chat/conversations/{id}/title`、`DELETE /chat/conversations/{id}`、`DELETE /chat/conversations/batch`、`POST /chat/conversations/{id}/messages`、`POST /chat/conversations/{id}/messages/stream`（SSE）、`POST /chat/ask`、`GET /chat/conversations/{id}/messages`、`GET /chat/conversations/{id}/messages/{messageId}` |
| 反馈与收藏 | `POST /feedbacks`、`GET/POST /quick-queries`、`DELETE /quick-queries/{id}` |
| 评测 | `GET /evaluations/cases`、`PUT/DELETE /evaluations/cases/{id}`、`POST /evaluations/run`、`GET /evaluations/runs/{id}` |
| 术语与示例 | `GET/POST /terminologies`、`PUT/DELETE /terminologies/{id}`、`POST /terminologies/{id}/toggle`、`GET/POST /sql-examples`、`PUT/DELETE /sql-examples/{id}`、`POST /sql-examples/from-evaluation/{caseId}` |
| 权限 | `GET/POST /permissions/row`、`PUT/DELETE /permissions/row/{id}`、`POST /permissions/row/test`、`GET/POST /permissions/column`、`PUT/DELETE /permissions/column/{id}`、`GET/POST /permissions/datasource-bindings` |
| 工作空间 | `GET/POST /workspaces`、`PUT/DELETE /workspaces/{id}`、`GET/POST /workspaces/{id}/members`、`DELETE /workspaces/{id}/members/{userId}` |
| 分享与出图 | `POST /share`、`GET /share/{token}`、`DELETE /share/{id}`、`GET /share/{token}/image`、`POST /messages/{id}/image` |
| MCP | `POST /mcp`（JSON-RPC：`initialize` / `tools/list` / `tools/call`） |
| API Key | `GET/POST /api-keys`、`POST /api-keys/{id}/revoke`、`DELETE /api-keys/{id}` |
| 可观测 | `GET /messages/{id}/trace`、`GET /observability/llm-logs`、`GET /observability/query-logs`、`GET /stats/dashboard`、`GET /recommendations` |
| 系统配置 | `GET /configs`、`PUT /configs/{key}` |

## 📁 项目结构

```
intelligent-query-platform/
├── iqp-backend/                          # Spring Boot 后端
│   ├── pom.xml
│   ├── .env                              # 环境变量（gitignore，应用启动自动加载）
│   ├── src/main/java/com/iqp/
│   │   ├── IqpApplication.java
│   │   ├── chat/                         # 会话、消息、澄清、Embedding、术语、推荐、预测、可观测
│   │   │   └── controller / service / mapper / entity / support
│   │   ├── semantic/                     # 语义层：表/字段 + 语义模型 + 指标 + 确定性 SQL 生成
│   │   │   └── controller / service / mapper / entity / support
│   │   ├── nl2sql/                       # LLM 通道：两阶段召回、SQL 生成、自修复、安全闸
│   │   │   └── controller / service / mapper / entity / support
│   │   ├── datasource/                   # 数据源管理、动态连接池、元数据采集、Excel 导入
│   │   │   └── controller / service / mapper / entity
│   │   ├── insight/                      # 指标归因：总量对比、维度贡献度拆解、结论生成
│   │   │   └── controller / service
│   │   ├── feedback/                     # 反馈、快捷查询、评测案例与回归运行
│   │   │   └── controller / service / mapper / entity
│   │   ├── security/                     # JWT/RBAC、行/列权限、统一查询出口、审计
│   │   │   └── controller / service / mapper / entity / filter / config / support
│   │   ├── share / workspace / user / mcp / llm/  # 分享、工作空间、用户、MCP、LLM 客户端
│   │   │   └── controller / service / mapper / entity（按模块实际分层）
│   │   └── common/                       # 通用：api / config / db / exception / sql / util
│   │       └── controller / service / mapper / entity（应用配置相关）
│   ├── src/main/resources/
│   │   ├── application.yml
│   │   └── db/migration/                 # Flyway V1 ~ V17（含 pgvector 扩展）
│   └── docker/                           # 中间件编排（PG + pgvector + Redis）
├── iqp-frontend/                         # Vue 3 前端
│   ├── public/                           # logo.png / favicon-32.png / apple-touch-icon.png
│   └── src/
│       ├── api/                          # axios 封装（http.js / index.js）
│       ├── components/
│       │   ├── base/                     # 基础 UI 原子组件（按钮/输入/表格/分页/选择…）
│       │   ├── common/                   # 通用组件（卡片/代码块/弹窗）
│       │   └── business/                 # 业务组件（图表/结果表/数据源选择/筛选树）
│       ├── composables/                  # 组合式函数（useDataSources / useUsersAndRoles）
│       ├── layouts/                      # 领域布局（DomainLayout）
│       ├── router/                       # 路由配置（登录守卫 + 菜单动态可达性）
│       ├── store/                        # Pinia（user / menu）
│       ├── utils/                        # 工具（图表配置/确认框/标签）
│       ├── views/
│       │   ├── auth/                     # 登录
│       │   ├── chat/                     # 智能问数（SSE 流式）
│       │   ├── data/                     # 数据管理（数据源/表/语义模型/指标/术语/SQL示例/评测）
│       │   ├── system/                   # 系统管理（用户/角色/工作空间/权限/MCP/配置）
│       │   ├── ops/                      # 运维（运营看板 / LLM 日志）
│       │   └── share/                    # 公开分享页
│       ├── App.vue
│       ├── main.js
│       └── styles.css                    # 全局设计令牌 + Element Plus 主题
├── docs/
│   ├── 2026-11-17-intelligent-query-platform-design.md          # 总体设计
│   ├── 2026-11-17-iqp-unimplemented-features.md                 # 立项时缺口清单（历史快照，现状以上文 Roadmap 为准）
│   ├── 2026-11-23-metric-module-semantic-layer-redesign.md      # 语义层重构
│   ├── 2026-11-23-metric-tab-atomic-enhancements-design.md      # 指标页原子能力增强
│   ├── 2026-11-25-sqlbot-feature-parity-design.md               # 能力对标设计
│   ├── 2026-11-30-rbac-nav-refactor-design.md / -plan.md        # RBAC 与导航重构
│   ├── 2026-12-02-platform-remediation-plan.md                  # P0/P1/P2 整改方案
│   ├── 2026-12-01-iqp-demo-guide.md                             # 全功能实操教程
│   ├── 2026-12-01-metric-config-guide.md                        # 指标配置指南
│   ├── 2026-12-07-iqp-demo-issues.md                            # 演示过程问题记录
│   ├── iqp_demo_data.sql                                        # 电商演示数据
│   └── logo-candidates/                                         # logo 候选与选定稿
├── img/                                                         # README 界面截图
└── README.md
```

> 后端按**业务模块**划分包，模块内统一 `controller / service / mapper / entity` 分层；枚举、Prompt、Trace、Helper 等非分层类放 `support`，安全过滤器与 Spring 配置分别放 `filter` / `config`。

## 🔐 配置与密钥

- 所有密钥（数据库密码、Redis 密码、`IQP_JWT_SECRET`、`IQP_AES_KEY`、`IQP_ADMIN_PASSWORD`、LLM / Embedding API Key）**只通过环境变量注入**，仓库内仅保留 `.env.example` 占位模板
- `.env` 与 `iqp-backend/docker/.env` 已在 `.gitignore` 中排除；日志文件、`target/`、`dist/`、`node_modules/` 同样不跟踪
- 数据源密码在库内以 AES-GCM 加密存储，接口响应、日志、埋点均不回显明文；LLM 调用日志对 `api_key/password/secret/token` 等键值与邮箱做脱敏
- 可调参数（并发数、缓存 TTL、行数上限等）落 `app_config` 表，不在代码里硬编码

## 🗺️ Roadmap

**V1 已交付**（对应 `docs/` 内设计与整改方案，均已实现并端到端验证）

- [x] 数据源管理 + 元数据全量采集 + Excel 建库
- [x] 语义层（模型/维度/度量/Join）+ 五类指标 + 同环比 + 时间粒度
- [x] 双通道问数（语义层优先 + NL2SQL 兜底）+ SSE 流式 + 澄清交互
- [x] NL2SQL 混合召回（向量 + ILIKE + RRF）+ SQL 示例 few-shot + 自修复
- [x] SQL 安全网关 + 行/列级权限 + RBAC 菜单按钮 + 数据源绑定/工作空间
- [x] 评测案例标注 + 批量回归运行 + 准确率报告
- [x] Redis 短期缓存 + 单用户并发限流 + `query_log` / `llm_call_log` / `traceId`
- [x] 运营看板 + LLM 日志 + 推荐问题 + 术语库 + 快捷查询
- [x] 数据预测（线性回归 + 置信区间）+ 图表推荐 + 分享链接与服务端出图
- [x] MCP 协议开放 + API Key 鉴权 + 系统配置中心

**V2 已交付**

- [x] 指标波动归因（维度贡献度拆解 + 不可加指标降级 + 规则 / AI 双解读）

**V2 规划中**

- [ ] 元数据定时 / 增量同步与 DDL 变更检测（变更后自动重新向量化）
- [ ] 报表 / 看板沉淀（问数结果一键固化为看板卡片）
- [ ] 数据血缘（指标 → 字段 → 源表链路可视化）
- [ ] OLAP 直连（Doris / StarRocks / ClickHouse 驱动开放，方言已就绪）
- [ ] 多租户隔离深化（工作空间 → 租户级资源隔离）
- [ ] Agent 模式（多步自主分析：拆解 → 多次取数 → 汇总成结论）
- [ ] 移动端适配与消息推送

## 📝 说明

- Logo 及 IP 形象（海盐浅蓝数据小鲸，F4 机灵歪嘴笑表情）为纯手写 SVG，候选与选定稿见 `docs/logo-candidates/v2-ip-as-logo-svg/`
- 详细设计：[docs/2026-11-17-intelligent-query-platform-design.md](docs/2026-11-17-intelligent-query-platform-design.md)
- 演示与实操：[docs/2026-12-01-iqp-demo-guide.md](docs/2026-12-01-iqp-demo-guide.md)
- 指标波动归因：[docs/2026-12-11-metric-attribution-design.md](docs/2026-12-11-metric-attribution-design.md)
- 本项目为内部项目，未设开源许可证

---

<div align="center">

**用自然语言，让数据开口说话** 💬

</div>

> AI生成
