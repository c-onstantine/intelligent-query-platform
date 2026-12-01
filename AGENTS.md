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
- SQLBot 对标能力设计：`docs/2026-11-25-sqlbot-feature-parity-design.md`（**当前开发依据**，批次 1/2/3）

## 二、核心约定（最高优先级）

1. **验证标准 = 编译通过**：每项能力开发完成后，`mvn compile`（后端）与 `npm run build`（前端）编译通过即视为完成。**不需要运行验证**（不启动后端、不连数据库、不起前端）。
2. **静态逻辑正确**：代码必须从静态分析角度保证逻辑正确——空指针防御、边界条件、资源关闭、异常路径、SQL 拼接安全（标识符白名单 + 字面量转义 + 参数化）。
3. **Flyway 迁移只增不改**：已执行的迁移脚本禁止修改；新变更一律新增 `V{N}__xxx.sql`。
4. **不主动提交 Git**，除非用户明确要求。
5. **代码不加多余注释**，自解释为主；中文注释仅在关键算法处。
6. **禁止硬编码魔法值**：可调参数进 `app_config` 表（见 `common/config/AppConfigService`）。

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
2. **查询统一出口**：所有对目标库的查询必须走 `security/SecurityQueryExecutor`（行权限注入 + 列 MASK/DENY + query_log 记录）。
3. **LLM 不算数不拼 SQL**：数字计算（预测、聚合校验）由代码完成，LLM 只解读；语义层 SQL 由 `MetricQueryEngine` 模板拼装（LLM 只填白名单槽位）。
4. **SQL 安全三件套**：标识符白名单（`q()`/`^[_a-zA-Z][_a-zA-Z0-9]*$`）、字面量转义（`escapeLiteral`）、AST 只读校验（`SqlSecurityGate`，仅 NL2SQL 通道）。
5. **埋点贯穿**：每次 LLM 调用必须经 `LlmCallLogService` 埋点（step/tokens/耗时/错误），消息级 traceId 贯穿全链路。

## 五、代码组织

| 包 | 职责 |
|----|------|
| `com.iqp.llm` | LlmClient（OpenAI 协议） |
| `com.iqp.chat` | ChatService（编排）、Prompts、EmbeddingService、Terminology*、RecommendationService、ForecastService、ObservabilityController |
| `com.iqp.semantic` | MetricQueryEngine、SemanticModel/Metric/Dimension/Measure 实体与 Controller |
| `com.iqp.nl2sql` | Nl2SqlService、SqlSecurityGate、TargetQueryExecutor、SqlExample* |
| `com.iqp.security` | PermissionService、PermissionSqlCompiler、SecurityQueryExecutor、PermissionController |
| `com.iqp.common.config` | AppConfigService、IqpProperties |

- 后端分层：Controller（参数校验+R 封装）→ Service（业务）→ Mapper（继承 BaseMapper，@Select 注解式）
- 前端：`src/api/index.js` 统一 API 封装；`src/views/admin/` 各管理 Tab；`src/views/chat/` 问数页
- Flyway 脚本：`iqp-backend/src/main/resources/db/migration/`，当前已到 V4

## 六、命名规范

- 表名 snake_case；Java PascalCase；前端组件 PascalCase.vue
- API 基础路径 `/api/v1`，资源 kebab-case 复数
- 统一返回 `com.iqp.common.api.R`；业务异常 `BizException`
