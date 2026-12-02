<div align="center">

<img src="iqp-frontend/public/logo.png" width="128" alt="IQP Logo" />

# 智能问数平台

**Intelligent Query Platform（IQP）**

用自然语言，直接查询业务数据 🎯

[![Vue 3](https://img.shields.io/badge/Vue-3.4-4FC08D?logo=vuedotjs&logoColor=white)](https://vuejs.org/)
[![Element Plus](https://img.shields.io/badge/UI-Element%20Plus-409EFF)](https://element-plus.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2-6DB33F?logo=springboot&logoColor=white)](https://spring.io/projects/spring-boot)
[![Java](https://img.shields.io/badge/Java-17-007396?logo=openjdk&logoColor=white)](https://openjdk.org/)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16%20%2B%20pgvector-4169E1?logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![Redis](https://img.shields.io/badge/Redis-7-DC382D?logo=redis&logoColor=white)](https://redis.io/)
[![Status](https://img.shields.io/badge/Status-V1%20开发中-orange)](docs/2026-11-17-iqp-unimplemented-features.md)

让**不会 SQL 的业务人员**通过自然语言直接查询业务数据，并获得可视化结果。

</div>

---

## ✨ 核心价值

| 价值 | 说明 |
|------|------|
| 📏 **口径统一** | 统一指标体系（SIMPLE / RATIO / DERIVED，dbt 语义）保证核心业务指标在任何问法下口径一致 |
| 🌊 **长尾覆盖** | 未建模数据通过自由 NL2SQL 通道兜底，平台冷启动即可用 |
| 🔄 **持续进化** | 澄清式交互 + 反馈闭环 + 评测集，准确率随使用持续提升 |

## 🧩 已实现功能

- 🔌 **数据源管理** — PostgreSQL / MySQL 数据源 CRUD、密码 AES-GCM 加密存储、连通性测试（保存前 / 已保存均支持）、HikariCP 动态连接池、手动全量元数据采集
- 🗂️ **表结构配置** — 表/字段业务语义补全、维度度量标记、枚举字典、`chatEnabled` 开关自动写入/删除 TABLE 向量
- 📊 **统一指标建模** — 单度量 / 比率 / 表达式三类指标（比率分子分母引用指标、口径筛选拆分两侧）；创建即向量化入库；SQL 预览
- 💬 **智能问数主链路** — LLM-1 问句改写 + 意图识别 → **语义层 / 自由 NL2SQL 双通道路由** → SQL 安全执行 → LLM-2 答案总结；澄清式交互（基础版）；多轮会话管理
- 🔍 **NL2SQL 引擎** — pgvector 两阶段召回（表级 → 字段级）→ LLM 生成 SQL → JSqlParser AST 白名单校验 → 失败自修复重试
- 🛡️ **SQL 安全网关** — 单条 SELECT 白名单、禁止写操作/DDL/危险函数、注释剥离、执行超时与行数上限
- 🔄 **反馈闭环** — 问答赞/踩（踩必选原因）、bad case 自动沉淀、评测案例列表与标注（expectedSql）
- ⭐ **快捷查询** — 问句收藏、一键重问
- 👤 **用户认证** — 自建 JWT 认证、BCrypt 密码、`admin` 账号首次启动自动初始化

## 🏗️ 架构（目标架构）

```
┌───────────────────────────────────────────────────────────────┐
│  前端层  Vue 3 + Element Plus + ECharts                          │
│  问数对话端 │ 指标管理端 │ 数据源/表配置端 │ 评测运营端            │
├───────────────────────────────────────────────────────────────┤
│  应用服务层  Spring Boot 3.2 + Java 17（单体模块化）              │
│  对话管理 │ 澄清交互 │ 问答历史/收藏 │ 反馈闭环                    │
├───────────────────────────────────────────────────────────────┤
│  AI 引擎层  OpenAI 协议（可替换：GLM / DeepSeek / Qwen 等）       │
│  问句改写/指代消解 │ 意图识别与路由 │ 澄清问题生成 │ 答案总结      │
├───────────────────────────────────────────────────────────────┤
│  语义层引擎（确定性，无 LLM）                                     │
│  指标匹配 → 指标口径解析 → SQL 确定性生成（同环比/占比/表达式组合）  │
├───────────────────────────────────────────────────────────────┤
│  NL2SQL 引擎（LLM 通道）                                        │
│  两阶段向量召回(pgvector) → Schema 组装 → SQL 生成 → 自修复重试  │
├───────────────────────────────────────────────────────────────┤
│  SQL 安全网关（两通道统一出口）                                   │
│  只读校验(AST白名单) │ 注入检测 │ 方言适配(PG/MySQL)              │
│  超时(30s) / 行数上限(10万) / 单语句限制                          │
├───────────────────────────────────────────────────────────────┤
│  存储层  PostgreSQL 16 + pgvector │ Redis │ 目标业务库            │
└───────────────────────────────────────────────────────────────┘
```

> 行/列级权限注入、SSE 流式输出等安全与体验增强项见 [Roadmap](#-roadmap)。

## 🚀 快速开始

### 环境要求

| 依赖 | 版本 | 说明 |
|------|------|------|
| JDK | 17+ | 后端编译运行 |
| Maven | 3.8+ | 后端构建 |
| Node.js | 18+ | 前端构建 |
| Docker | 24+ | 中间件编排 |
| LLM API | OpenAI 兼容 | 外部服务，如 DashScope / SiliconFlow / vLLM |

### 1️⃣ 启动中间件（PostgreSQL + pgvector + Redis）

```bash
cd iqp-backend/docker
cp .env.example .env
# 编辑 .env：设置 IQP_DB_PASSWORD / IQP_REDIS_PASSWORD（强密码）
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

# Embedding（1536 维）
EMBEDDING_BASE_URL=<同上或其它兼容端点>
EMBEDDING_API_KEY=<your-api-key>
EMBEDDING_MODEL=<如 text-embedding-v3 / BAAI/bge-m3>
EOF

mvn spring-boot:run
```

数据库表结构由 **Flyway** 自动迁移（`db/migration/V1__init.sql`，含 pgvector 扩展与全部表），无需手动建表。

### 3️⃣ 启动前端

```bash
cd iqp-frontend
npm install
npm run dev          # http://localhost:5173（/api 自动代理到 8080）
```

首次启动后使用 `admin` + `IQP_ADMIN_PASSWORD` 登录。

## 📡 API 一览

REST 风格，前缀 `/api/v1`（已实现端点）：

```http
# 认证
POST /api/v1/auth/login                          # 登录（JWT）
GET  /api/v1/auth/me                             # 当前用户信息

# 数据源管理
POST   /api/v1/datasources                       # 创建（密码 AES-GCM 加密存储）
GET    /api/v1/datasources                       # 列表
PUT    /api/v1/datasources/{id}                  # 更新
DELETE /api/v1/datasources/{id}                  # 删除
POST   /api/v1/datasources/test                  # 保存前连通性测试（不落库）
POST   /api/v1/datasources/{id}/test             # 已保存数据源连通性测试
POST   /api/v1/datasources/{id}/sync             # 全量元数据采集同步

# 表结构配置
GET    /api/v1/tables                            # 表列表
GET    /api/v1/tables/{id}                       # 表详情（含字段）
PUT    /api/v1/tables/{id}                       # 更新表元数据
PUT    /api/v1/tables/{id}/columns               # 批量更新字段（业务名/角色/枚举）

# 指标建模（统一指标：SIMPLE / RATIO / DERIVED）
POST /api/v1/metrics                        # 创建（body.metricType: SIMPLE|RATIO|DERIVED）
GET  /api/v1/metrics?metricType=&keyword=   # 列表
POST /api/v1/metrics/{id}/preview           # SQL 预览

# 智能问数
POST   /api/v1/chat/conversations                          # 创建会话
GET    /api/v1/chat/conversations                          # 会话列表
DELETE /api/v1/chat/conversations/{id}                     # 删除会话
POST   /api/v1/chat/conversations/{id}/messages            # 发问（改写→双通道路由→执行→总结）
POST   /api/v1/chat/ask                                    # 直接发问
GET    /api/v1/chat/conversations/{id}/messages            # 会话消息历史
GET    /api/v1/chat/conversations/{id}/messages/{mid}      # 消息详情

# 反馈与收藏
POST   /api/v1/feedbacks                         # 赞/踩（踩必选原因）
POST   /api/v1/quick-queries                     # 收藏问句
GET    /api/v1/quick-queries                     # 收藏列表
DELETE /api/v1/quick-queries/{id}                # 取消收藏

# 评测运营
GET    /api/v1/evaluations/cases                 # 评测集（bad case 池）
PUT    /api/v1/evaluations/cases/{id}            # 标注 expectedSql
```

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
│   │   │   └── controller / service / mapper / entity
│   │   ├── datasource/                   # 数据源管理、动态连接池、元数据采集
│   │   │   └── controller / service / mapper / entity
│   │   ├── feedback/                     # 反馈、快捷查询、评测案例
│   │   │   └── controller / service / mapper / entity
│   │   ├── security/                     # JWT 认证 + RBAC + 行/列权限 + SQL 安全网关
│   │   │   └── controller / service / mapper / entity / filter / config / support
│   │   ├── share / workspace / user / mcp / llm/  # 分享、工作空间、用户、MCP、LLM 客户端
│   │   │   └── controller / service / mapper / entity（按模块实际分层）
│   │   └── common/                       # 通用：api / config / db / exception / sql / util
│   │       └── controller / service / mapper / entity（应用配置相关）
│   ├── src/main/resources/
│   │   ├── application.yml
│   │   └── db/migration/V1__init.sql     # Flyway DDL（含 pgvector 扩展）
│   └── docker/                           # 中间件编排（PG + pgvector + Redis）
├── iqp-frontend/                         # Vue 3 前端
│   ├── public/                           # logo.png / favicon-32.png / apple-touch-icon.png
│   └── src/
│       ├── api/                          # axios 封装（http.js / index.js）
│       ├── components/
│       │   ├── base/                     # 基础 UI 原子组件（按钮/输入/表格/分页/选择…）
│       │   ├── common/                   # 通用组件（卡片/代码块/弹窗）
│       │   └── business/                 # 业务组件（图表/结果表/数据源选择/权限树）
│       ├── composables/                  # 组合式函数（useDataSources / useUsersAndRoles）
│       ├── layouts/                      # 领域布局（DomainLayout）
│       ├── router/                       # 路由配置
│       ├── store/                        # Pinia（user / menu）
│       ├── utils/                        # 工具（图表配置/确认框/标签）
│       ├── views/
│       │   ├── auth/                     # 登录
│       │   ├── chat/                     # 智能问数
│       │   ├── data/                     # 数据管理（数据源/表/模型/指标/术语/SQL示例/评测）
│       │   ├── system/                   # 系统管理（用户/角色/工作空间/权限/MCP/配置）
│       │   ├── ops/                      # 运维（看板 / LLM 日志）
│       │   └── share/                    # 分享页
│       ├── App.vue
│       ├── main.js
│       └── styles.css                    # 全局设计令牌 + Element Plus 主题
├── docs/
│   ├── 2026-11-17-intelligent-query-platform-design.md    # 详细设计
│   ├── 2026-11-17-iqp-unimplemented-features.md           # 实现进度清单
│   └── logo-candidates/                  # logo 候选与选定稿
└── README.md
```

> 后端按**业务模块**划分包，模块内统一 `controller / service / mapper / entity` 分层；枚举、Prompt、Trace、Helper 等非分层类放 `support`，安全过滤器与 Spring 配置分别放 `filter` / `config`。

## 🗺️ Roadmap

**V1 进行中** —— 当前进度详见 [实现进度清单](docs/2026-11-17-iqp-unimplemented-features.md)

- [x] 数据源管理 + 元数据自动采集
- [x] 统一指标体系（SIMPLE / RATIO / DERIVED，比率对齐 dbt ratio 语义）
- [x] NL2SQL 双通道 + 澄清式交互（基础版）
- [x] 智能图表推荐 + 反馈闭环 + 评测案例标注
- [ ] SSE 流式输出（当前为同步 REST）
- [ ] 行/列级数据权限（DDL 已建表，网关注入逻辑待补）
- [ ] 表关联配置（跨表 JOIN 问数）
- [ ] 回归评测运行（批量回放 → 准确率报告）
- [ ] 运营看板（赞踩比/准确率趋势）
- [ ] Redis 短期缓存 + 并发限流 + query_log 全链路留痕

**V2 规划**

- [ ] ClickHouse / Doris / StarRocks 等 OLAP 数据源
- [ ] 自动归因分析（指标波动下钻）
- [ ] 报表/看板沉淀（问数结果一键固化）
- [ ] 数据血缘
- [ ] 多租户支持
- [ ] Agent 模式（多步自主分析）

## 📝 说明

- Logo 及 IP 形象（海盐浅蓝数据小鲸，F4 机灵歪嘴笑表情）为纯手写 SVG，候选与选定稿见 `docs/logo-candidates/v2-ip-as-logo-svg/`
- 详细设计文档：[docs/2026-11-17-intelligent-query-platform-design.md](docs/2026-11-17-intelligent-query-platform-design.md)
- 本项目为内部项目，未设开源许可证

---

<div align="center">

**用自然语言，让数据开口说话** 💬

</div>

> AI生成
