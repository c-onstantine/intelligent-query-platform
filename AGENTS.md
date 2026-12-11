# AGENTS.md — 智能问数平台（IQP）项目规则

> 本文件是 AI 助手在本项目中的最高行为准则，优先级高于 workspace 级通用规则（`docs/AGENTS.md` 描述的是另一个项目，不适用于本项目）。

## 一、项目概述

**项目名称**：智能问数平台（Intelligent Query Platform，IQP）

**项目定位**：企业内部 ChatBI 平台。双通道架构：语义层（指标口径统一，MetricQueryEngine 确定性 SQL 生成）优先 + NL2SQL 兜底。

**技术栈**：
- 后端：JDK 17 / Spring Boot 3.2 / MyBatis / PostgreSQL / Flyway / JSqlParser / Spring Security (JWT)
- 前端：Vue 3 + Vite + Element Plus + ECharts + Pinia

**关键文档**：
- 架构设计：`docs/2026-11-17-intelligent-query-platform-design.md`
- 语义层重构：`docs/2026-11-23-metric-module-semantic-layer-redesign.md`（含第 11 节业界差距补齐）
- SQLBot 对标能力设计：`docs/2026-11-25-sqlbot-feature-parity-design.md`（批次 1/2/3 已交付）
- 指标波动归因：`docs/2026-12-11-metric-attribution-design.md`

## 二、核心约定（最高优先级）

1. **验证标准 = 编译通过**：每项能力开发完成后，`mvn compile`（后端）与 `npm run build`（前端）编译通过即视为完成。**不需要运行验证**（不启动后端、不连数据库、不起前端）。
2. **静态逻辑正确**：代码必须从静态分析角度保证逻辑正确——空指针防御、边界条件、资源关闭、异常路径、SQL 拼接安全（标识符白名单 + 字面量转义 + 参数化）。
3. **Flyway 迁移只增不改**：已执行的迁移脚本禁止修改；新变更一律新增 `V{N}__xxx.sql`。
4. **不主动提交 Git**，除非用户明确要求。
5. **代码不加多余注释**，自解释为主；中文注释仅在关键算法处。
6. **禁止硬编码魔法值**：可调参数进 `app_config` 表（见 `common/service/AppConfigService`）。

## 三、构建与验证命令

```powershell
# 后端编译（必须先切 JDK 17，默认 JAVA_HOME 是 1.8 会报"无效的标记: --release"）
$env:JAVA_HOME = "E:\Env\Java\jdk-17.0.15"; $env:Path = "$env:JAVA_HOME\bin;" + $env:Path; mvn compile
# 工作目录：iqp-backend

# 前端构建
npm run build
# 工作目录：iqp-frontend
```

## 四、架构铁律

1. **双通道路由不可破坏**：LLM-1（意图识别+指标匹配+参数抽取，`Prompts.INTENT_SYSTEM`）→ 语义层通道（`MetricQueryEngine.build` 确定性 SQL）→ `BizException` 自动降级 NL2SQL 兜底 → LLM-2（总结+图表推荐）。任何改动必须保持「无命中/校验失败 → 降级」语义。
2. **查询统一出口**：所有对目标库的查询必须走 `security/service/SecurityQueryExecutor`（行权限注入 + 列 MASK/DENY + query_log 记录）。
3. **LLM 不算数不拼 SQL**：数字计算（预测、聚合校验）由代码完成，LLM 只解读；语义层 SQL 由 `MetricQueryEngine` 模板拼装（LLM 只填白名单槽位）。
4. **SQL 安全三件套**：标识符白名单（`q()`/`^[_a-zA-Z][_a-zA-Z0-9]*$`）、字面量转义（`escapeLiteral`）、AST 只读校验（`SqlSecurityGate`，仅 NL2SQL 通道）。
5. **埋点贯穿**：每次 LLM 调用必须经 `LlmCallLogService` 埋点（step/tokens/耗时/错误），消息级 traceId 贯穿全链路。

## 五、代码组织

| 模块包 | 职责 | 分层 |
|----|------|------|
| `com.iqp.chat` | 会话/消息/澄清、Embedding、术语、推荐、预测、可观测 | controller / service / mapper / entity / support |
| `com.iqp.semantic` | 表/字段元数据、语义模型（维度/度量/Join）、指标、MetricQueryEngine | controller / service / mapper / entity / support |
| `com.iqp.nl2sql` | Nl2SqlService、SqlSecurityGate、TargetQueryExecutor、SqlExample* | controller / service / mapper / entity |
| `com.iqp.datasource` | 数据源、动态连接池、元数据同步 | controller / service / mapper / entity |
| `com.iqp.insight` | 指标波动归因：AttributionService（总量 + 维度贡献度拆解 + 结论）、AttributionController | controller / service |
| `com.iqp.feedback` | 反馈、快捷查询、评测案例 | controller / service / mapper / entity |
| `com.iqp.security` | JWT/RBAC、行/列权限、PermissionSqlCompiler、SecurityQueryExecutor | controller / service / mapper / entity / filter / config / support |
| `com.iqp.share` / `workspace` / `user` / `mcp` / `llm` | 分享、工作空间、用户、MCP、LLM 客户端 | 按模块分层 |
| `com.iqp.common` | 通用基座：api/config/db/exception/sql/util + 应用配置 | controller / service / mapper / entity |

- **包结构约定**：后端按业务模块划分包（`com.iqp.<module>`），模块内再按 `controller / service / mapper / entity` 分层；枚举、Prompt、Trace、Helper 等非分层类放 `support`，安全过滤器放 `filter`，Spring 配置放 `config`。新增类请放入对应分层子包，不要在模块根包堆放。
- 后端分层：Controller（参数校验+R 封装）→ Service（业务）→ Mapper（继承 BaseMapper，@Select 注解式）
- 前端：`src/api/index.js` 统一 API 封装；`src/views/{auth,chat,data,system,ops,share}/` 按页面域组织；`src/components/{base,common,business}/` 组件分层（base 原子 / common 通用 / business 业务）；`src/store/` Pinia
- Flyway 脚本：`iqp-backend/src/main/resources/db/migration/`，当前已到 V17（V17 = 归因配置项）

## 六、命名规范

- 表名 snake_case；Java PascalCase；前端组件 PascalCase.vue
- API 基础路径 `/api/v1`，资源 kebab-case 复数
- 统一返回 `com.iqp.common.api.R`；业务异常 `BizException`

## 七、Git 提交规范

采用 Conventional Commits 格式：**`type(scope): subject`**，subject 用中文、不加句号、不超过 50 字。

| type | 用途 |
|------|------|
| `feat` | 新功能 |
| `fix` | 修复缺陷 |
| `refactor` | 重构（功能不变） |
| `perf` | 性能优化 |
| `docs` | 文档变更 |
| `test` | 测试 |
| `chore` | 构建/依赖 |
| `revert` | 回退 |

scope 按模块缩写：`chat`/`metric`/`nl2sql`/`semantic`/`security`/`datasource`/`table`/`frontend`/`db`/`api`。

示例：`fix(security): SSE 异步分发时恢复 SecurityContext 避免 AccessDenied`

> AI生成

## 八、语义层与安全边界（2026-12-02 整改后）

- 指标类型：`SIMPLE / RATIO / DERIVED / CUMULATIVE / CONVERSION`。`CONVERSION` 复用 RATIO 的分子/分母语义；`CUMULATIVE` 的 `measureName` 存基础指标名。
- 时间粒度：`QueryRequest.granularity` 支持 `day/week/month/quarter/year`，时间维度由 `metricTimeDim` 或模型 `defaultTimeDim` 决定；累计指标必须在时间粒度查询下执行。
- 同环比：支持多指标同时对比；单指标输出 `cur_value/prev_value/change_value/change_rate`，多指标输出 `<metric>_cur/_prev/_change_rate`；`alignSamePeriod` 控制同期对齐。
- 维度白名单：`metric.allowedDimensions` 同时约束维度、筛选维度和时间维度；违规返回 400。
- SQL 安全：所有目标库查询走 `SecurityQueryExecutor`；列 DENY 在执行前 AST 预检并 403，列 MASK 在结果集按 SELECT 表达式源列匹配后置零/脱敏，聚合表达式同样生效。
- 查询计划：`BuiltSql.plan/metadata` 随查询接口返回，并写入 `message.plan_json` / `query_log.plan_json`。
- 认证：JWT 带 `ver` claim，改密/禁用用户会 bump `token_version` 使旧 token 立即失效；登录失败按 `security.login.maxAttempts/lockMinutes` 锁定。
- 指标归因：`POST /insights/attribute` 复用 `MetricQueryEngine` 取总量与维度成员，贡献度、残差「其他」全部由 `AttributionService` 计算。**只有可加指标（`SIMPLE` + 度量 `agg ∈ {SUM,COUNT}` 且 `nonAdditive≠1`）才做贡献度拆分**，其余返回 `mode=NON_ADDITIVE` 仅做成员对比，避免比率类指标出现错误的残差与贡献度。归因结论可交给 LLM 改写（`insight.attribution.llm-*` 配置，失败即熔断回规则文案），LLM 不参与任何数值计算。