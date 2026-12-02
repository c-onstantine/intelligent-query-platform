# 智能问数平台（IQP）未实现功能清单

> 记录时间：2026-11-17  
> 依据：设计文档 `2026-11-17-intelligent-query-platform-design.md` §2.1 V1 功能清单 + 全量后端代码逐项比对  
> 后端工程：`iqp-backend`（58 个 Java 文件，编译通过）  
> 前端工程：`iqp-frontend`（Vite 构建通过）

---

## 一、部分完成（有壳但缺关键逻辑）

| # | 功能 | 现状 | 缺口 |
|---|------|------|------|
| P1 | 澄清应答 | LLM-1 返回 `need_clarification` + options，前端展示；走"下一轮重新 ask" | 设计文档要求独立 clarification 表 + `POST /chat/clarifications/{id}/answer`；当前无 clarification Entity/Mapper/Service，无独立应答通道 |
| P2 | 元数据同步 | `POST /datasources/{id}/sync` 全量拉取 information_schema | 缺：① 定时/增量同步（DDL 变更检测）② 变更后自动重新向量化 ③ 无 `@Scheduled` 或 cron 配置 |
| P3 | 评测案例 | 有列表 + 标注（expectedSql）+ 状态管理（PENDING/ANNOTATED） | 缺：**运行评测**（批量回放→SQL 比对→准确率报告），仅有"标注能力"无"跑能力" |
| P4 | IqpProperties 配置 | 定义了 `cache.enabled/ttl` 和 `sql.maxUserConcurrent` | 配置项存在但代码中无任何使用处（无 Redis 缓存读写、无并发限流拦截器） |

---

## 二、未实现（设计文档明确要求但代码中完全缺失）

### P0 - 核心功能缺口

| # | 功能 | 说明 | 涉及设计章节 |
|---|------|------|-------------|
| 1 | **SSE 流式输出** | 设计文档 §7 明确 `POST /chat/conversations/{id}/messages` 为 SSE 响应（边生成边推）；当前为同步 REST 一次性返回，无 `SseEmitter` / `text/event-stream` | §7 API |
| 2 | **数据权限（行/列级注入）** | DDL 已建 `row_permission` / `column_permission` / `data_permission_binding` 三张表；但 `SqlSecurityGate` 中无任何 WHERE 注入（行级）或 SELECT 列剔除/脱敏（列级）逻辑 | §5.7 |
| 3 | **回归评测运行** | 无 `POST /evaluations/run` + `GET /evaluations/runs/{id}` 端点；标注了 expectedSql 的案例无法批量回放比对出准确率报告 | §7 API |
| 4 | **表关联配置** | DDL 有 `table_relation` 表，但无 Entity/Mapper/Controller；NL2SQL prompt 中未注入 JOIN 关系，跨表查询能力受限 | §5.1 / §7 API |

### P1 - 运营与可观测

| # | 功能 | 说明 | 涉及设计章节 |
|---|------|------|-------------|
| 5 | **运营/准确率看板** | 无 `GET /stats/dashboard`（按天/数据源/通道的赞踩比与准确率趋势统计）；无 stats 包 | §7 API |
| 6 | **query_log 写入** | DDL 已建 `query_log` 表 + trace_id 索引，但代码中无任何 insert 逻辑，无法追溯每次问数的全链路（token 消耗/耗时/召回命中率） | §9.3 |
| 7 | **Redis 短期缓存** | application.yml 有 Redis 连接配置、IqpProperties 有 `cache.enabled/ttl`；但无 CacheManager 或 RedisTemplate 使用，相同问句+数据源+权限指纹不会命中缓存 | §9.1 |
| 8 | **限流与并发控制** | `maxUserConcurrent=2` 配置存在但无 Semaphore/RateLimiter 实现；无全局限流、无 LLM token 预算告警 | §9.4 |

### P2 - 完善性

| # | 功能 | 说明 | 涉及设计章节 |
|---|------|------|-------------|
| 9 | **指标更新/删除/校验** | MetricController 仅有 create/list/preview；缺 `PUT /metrics/{id}`、`DELETE /metrics/{id}`、`POST /metrics/{id}/validate`（字段存在性/表达式/维度集校验） | §7 API |
| 10 | **用户/角色管理前端** | 设计文档 §8 要求 /system 页面（用户 CRUD、角色权限、行列级规则配置、枚举字典维护）；当前 Admin.vue 仅 4 Tab（数据源/表/指标/评测），无 system Tab | §8 |
| 11 | **指标管理向导式前端** | 设计文档要求"主题域树 + 创建向导（选原子→配派生→写表达式）"；当前为平铺列表 + 简单表单 | §8 |
| 12 | **表结构配置增强前端** | 设计文档要求"主题域树 + 字段批量编辑 + 表关联配置"；当前为平铺列表 + 抽屉编辑，无关联配置 UI | §8 |
| 13 | **logout 端点** | 设计文档列出 `POST /auth/logout`；JWT 无状态可不实现，但 token 黑名单/前端清除逻辑未实现 | §7 API |
| 14 | **sys_role_permission 表 + RBAC** | DDL 中未建此表；角色权限体系仅 AdminInitRunner 初始化 admin，无细粒度 RBAC（设计文档 §6 列出） | §6 |

---

## 三、已确认完成（无需再补）

| 模块 | 实现内容 |
|------|---------|
| 认证 | login / me，JWT + BCrypt + 自动建 admin |
| 数据源管理 | CRUD + AES-GCM 加密密码 + 连接测试 + 手动全量元数据采集（PG/MySQL）+ HikariCP 动态池 |
| 语义层-表 | 表/字段 CRUD、字段角色/枚举字典/时间格式编辑、chatEnabled 开/关自动写/删 TABLE 向量 |
| 语义层-指标 | 统一指标（SIMPLE / RATIO / DERIVED，RATIO 引用指标 + 两侧口径筛选）创建 + 列表 + SQL 预览，创建即写 METRIC 向量 |
| 问数主链路 | 指标向量召回 → LLM-1 → 双通道路由（SEMANTIC / NL2SQL）→ 安全执行 → LLM-2 |
| NL2SQL | 两阶段 pgvector 表/字段召回 → LLM 生成 → JSqlParser 4.9 AST 白名单校验 → 自修复重试 |
| SQL 安全网关 | 单条 SELECT 白名单、禁止写/DDL/危险函数、注释剥离、规范化输出 |
| 目标库执行 | 动态池、queryTimeout、maxRows 截断、列名+行数据返回 |
| 会话 | 创建/列表/删除/历史消息/单条消息详情 |
| 反馈 | 赞/踩（踩必选原因）→ 自动沉淀 bad case、快捷查询增删查、评测案例列表+标注 |
| 前端 | Login / Chat（问数+澄清+图表+SQL 折叠+反馈+快捷查询）/ Admin（数据源+表+指标+评测 4 Tab） |

---

## 四、建议实施顺序

1. **P0 先补齐**（SSE、数据权限、评测运行、表关联）→ 平台才能对外演示"安全 + 可评测 + 跨表"
2. **P1 跟进**（query_log、Redis 缓存、限流、运营看板）→ 生产可用
3. **P2 按排期**（指标 CRUD 补全、前端增强、RBAC）

---

## 五、量化总结

- 设计文档 V1 功能点：约 35 项
- 已完成：~18 项（51%）
- 部分完成：~4 项（11%）
- 未实现：~14 项（40%）

> AI生成
