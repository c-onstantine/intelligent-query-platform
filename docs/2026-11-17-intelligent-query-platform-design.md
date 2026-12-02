# 智能问数平台（Intelligent Query Platform）详细设计

- 文档日期：2026-11-17
- 版本：V1.0（设计稿）
- 状态：已评审通过

> ⚠️ 本文为初始设计稿，其中「三层指标体系（原子/派生/复合）」部分已被 2026-11-23 重构方案取代并落地：现行指标模型为统一指标（SIMPLE / RATIO / DERIVED），详见 [2026-11-23 重构设计](2026-11-23-metric-module-semantic-layer-redesign.md) 与 [指标配置教程](2026-12-01-metric-config-guide.md)。

## 1. 概述

### 1.1 背景与目标

构建一个独立的智能问数平台，让**不会 SQL 的业务人员**通过自然语言直接查询业务数据并获得可视化结果。平台核心价值：

1. **口径统一**：通过三层指标体系（语义层）保证核心业务指标在任何问法下口径一致
2. **长尾覆盖**：未建模的数据通过自由 NL2SQL 通道兜底，平台冷启动即可用
3. **持续进化**：澄清式交互 + 反馈闭环 + 评测集，准确率随使用持续提升

### 1.2 目标用户

- **主要**：业务人员（自助取数，不懂 SQL，重易用性与准确率）
- **次要**：管理员/数据管理员（数据源接入、表结构配置、指标建模、评测运营）

### 1.3 设计原则

- 混合架构：语义层优先 + 自由 NL2SQL 兜底（对齐阿里 Quick BI 智能小Q、网易有数 ChatBI 的工业界主流路线）
- 确定性优先：同环比、占比、复合指标计算由语义层引擎确定性生成，LLM 不参与计算逻辑
- LLM 可替换：走 OpenAI 协议（base-url/model/api-key 配置化），不绑定任何模型厂商
- SQL 安全：AST 级只读白名单校验，两通道统一过安全网关

## 2. 需求与范围

### 2.1 V1 功能清单

| 模块 | 功能 |
|------|------|
| 数据源管理 | PG/MySQL 数据源 CRUD、密码加密存储、连通性测试、元数据自动采集与同步 |
| 表结构配置 | 自动采集表/字段、人工补全业务语义（业务名/维度度量标记/枚举字典）、表间关联配置、主题域/标签、向量化 |
| 指标建模 | 三层指标体系：原子指标、派生指标、复合指标；指标校验、SQL 预览试跑 |
| 智能问数 | NL2SQL 双通道、多轮对话追问（指代消解）、澄清式交互、答案总结 |
| 可视化 | 智能图表推荐、图表类型一键切换、数据表格展示 |
| 反馈闭环 | 问答赞/踩、bad case 沉淀、评测集管理、回归评测、准确率看板 |
| 数据权限 | 数据源可见性、行级权限（规则配置化）、列级权限（剔除/脱敏） |
| 快捷查询 | 问答收藏、一键重问 |
| 用户体系 | 自建独立用户/角色/权限（JWT） |

### 2.2 V1 明确不做（边界）

- 实时数据源接入（Kafka 等）
- ETL / 数据建模加工（平台只读查询）
- 固定报表/看板搭建
- 多租户 SaaS 化
- ClickHouse / Doris / StarRocks 等 OLAP 数据源（V2）
- 自动归因分析 / 波动洞察（V2）
- 数据血缘（V2）

## 3. 总体架构

```
┌───────────────────────────────────────────────────────────────┐
│  前端层  Vue 3 + TypeScript + Element Plus + ECharts + SSE      │
│  问数对话端 │ 指标管理端 │ 数据源/表配置端 │ 评测运营端 │ 系统管理 │
├───────────────────────────────────────────────────────────────┤
│  应用服务层  Spring Boot 3.2 + Java 17（单体模块化，按包分包）    │
│  对话管理 │ 澄清交互 │ 问答历史/收藏 │ 反馈闭环 │ 权限(行/列级)   │
├───────────────────────────────────────────────────────────────┤
│  AI 引擎层  Spring AI 1.x（OpenAI 协议）                         │
│  问句改写/指代消解 │ 意图识别与路由 │ 澄清问题生成 │ 答案总结      │
├───────────────────────────────────────────────────────────────┤
│  语义层引擎（确定性，无 LLM）                                     │
│  指标匹配 → 指标口径解析 → SQL 确定性生成（同环比/占比/复合指标）   │
├───────────────────────────────────────────────────────────────┤
│  NL2SQL 引擎（LLM 通道）                                        │
│  两阶段向量召回(pgvector) → Schema 组装 → SQL 生成 → 自修复重试   │
├───────────────────────────────────────────────────────────────┤
│  SQL 安全网关（两通道共用出口）                                   │
│  只读校验(AST白名单) │ 注入检测 │ 方言适配(PG/MySQL) │ 权限注入    │
│  超时(30s) / 行数上限(10万) / 单语句限制                          │
├───────────────────────────────────────────────────────────────┤
│  存储层                                                         │
│  PostgreSQL 16 + pgvector(平台库) │ Redis(缓存/会话) │ 目标库     │
└───────────────────────────────────────────────────────────────┘
```

## 4. 技术选型

| 领域 | 选型 | 说明 |
|------|------|------|
| 后端框架 | Spring Boot 3.2.x + Java 17 | 与团队现有技术栈一致 |
| LLM 接入 | Spring AI 1.x（spring-ai-openai） | `spring.ai.openai.base-url / api-key / chat.options.model` 配置化，OpenAI 协议兼容任意模型（GLM/DeepSeek/Qwen/vLLM 本地部署等） |
| ORM | MyBatis-Plus 3.5.x | 与团队现有习惯一致 |
| 平台库 | PostgreSQL 16 + pgvector 扩展 | 平台自身元数据存储 + 向量召回，不引入独立向量库 |
| 目标数据源 | PostgreSQL / MySQL（HikariCP 动态连接池） | 按数据源配置隔离池化，运行时增删 |
| SQL 解析 | JSqlParser | AST 级安全校验与权限注入改写 |
| 前端框架 | Vue 3 + TypeScript + Vite | 与团队现有技术栈一致 |
| UI 组件 | Element Plus | 与团队现有习惯一致 |
| 图表 | ECharts 5 | 图表推荐结果渲染 |
| 认证 | Spring Security + JWT | 自建用户体系 |
| 缓存 | Redis | 问数短缓存、会话态 |
| 数据库迁移 | Flyway | DDL 版本化管理 |
| API 文档 | SpringDoc OpenAPI (Swagger) | 接口自文档 |
| 实时推送 | SSE（Server-Sent Events） | 对话流式输出 |

### 4.1 LLM 配置约定（application.yml）

```yaml
spring:
  ai:
    openai:
      base-url: ${LLM_BASE_URL:https://api.example.com}
      api-key: ${LLM_API_KEY:}
      chat:
        options:
          model: ${LLM_MODEL:gpt-4o}
          temperature: ${LLM_TEMPERATURE:0.1}
iqp:
  llm:
    rewrite-timeout: 15s
    generate-timeout: 30s
    max-retry: 2
  retrieval:
    table-top-k: 20        # 表级粗召回
    column-top-k: 5        # 字段级精召回保留表数
  sql:
    query-timeout: 30s
    max-rows: 100000
  cache:
    enabled: true
    ttl: 5m
```

## 5. 核心模块设计

### 5.1 数据源与表结构元数据管理

**核心流程**：`配置数据源 → 自动采集表结构 → 人工补全业务语义 → 向量化 → 可用`

1. **数据源接入**
   - 管理员录入 PG/MySQL 连接信息，密码 AES 加密存储（密钥环境变量注入）
   - HikariCP 动态连接池，按数据源隔离，支持运行时创建/销毁
   - 连通性测试接口（含权限探测：只读账号校验）

2. **元数据自动采集**
   - 通过 `information_schema` + JDBC DatabaseMetaData 拉取：表名/表注释/字段名/类型/注释/主键/索引
   - 采集记录快照，支持 DDL 变更检测（定时增量同步，变更表重新向量化）

3. **人工补全业务语义**（决定召回与生成质量的关键）
   - 表/字段**业务中文名**（如 `amt` → `订单实付金额`）与业务描述
   - 字段语义角色标记：**维度 / 度量 / 时间字段**
   - **枚举字典**：字段值 + 含义（如 `status: 1=待支付, 2=已支付`）
   - 表间**关联关系**：`order.user_id = user.id`（join 类型：INNER/LEFT），支撑跨表问数
   - 表打标：主题域（订单域/用户域/商品域…）、标签、**是否启用问数**

4. **向量化入库**
   - 表级 embedding：表名+业务名+描述+主题域
   - 字段级 embedding：字段名+业务名+描述+枚举值
   - 指标级 embedding：指标名+口径描述
   - 元数据变更自动触发重新向量化（异步任务）

### 5.2 三层指标体系（语义层）

| 层级 | 定义 | 示例 |
|------|------|------|
| **原子指标** | 聚合函数 + 度量字段 + 所属表，绑定可用统计维度集 | `GMV = SUM(order.pay_amount)` @订单表；可用维度：日期/大区/渠道/品类 |
| **派生指标** | 原子指标 + 时间周期 + 修饰词（业务限定过滤）+ 统计粒度 | `近30天华东大区GMV` = GMV + 近30天 + `region='华东'` + 按天粒度 |
| **复合指标** | 指标间四则运算表达式；内置**同环比**（YoY/MoM/DoD）与**占比**计算模式 | `毛利率 = (GMV - 退款额) / GMV`；`GMV同比增长率` |

**设计要点**：

- 原子指标创建时强制绑定维度集（从该表已标记为维度的字段中多选），派生指标可从原子指标维度集取交集/子集
- 修饰词 = 可复用的过滤条件模板（字段 + 操作符 + 值），支持参数化（如 `region = :region`）
- 指标定义存储为结构化 JSON，创建/修改时执行校验：
  - 字段存在性校验（表/字段是否仍存在）
  - 表达式合法性校验（复合指标四则运算括号配平、除零防护）
  - 维度交集校验（派生指标粒度必须在原子指标维度集内）
- **SQL 确定性生成**：指标命中后，语义层引擎按模板组装参数化 SQL；同环比/占比由引擎以窗口函数（PG `lag`/`over`）或日期函数（MySQL）确定性生成；LLM 不参与计算逻辑
- **相对时间动态解析**：`上个月` → `[2026-10-01, 2026-10-31)`，随执行日期漂移；支持绝对时间

### 5.3 NL2SQL 双通道引擎

**问数主链路**：

```
用户问句
  ↓
[LLM-1] 问句改写 + 意图识别 + 路由（单次调用，结构化 JSON 输出）
  {
    "rewritten_query": "2026年10月华东大区GMV是多少",   // 多轮指代消解后的独立问句
    "intent": "QUERY_METRIC | QUERY_TABLE | GREETING | OUT_OF_SCOPE",
    "matched_metric_ids": [...],                      // 指标向量+精确匹配结果
    "need_clarification": true/false,
    "clarification_reason": "..."
  }
  ↓
┌───────────────────────────────┬───────────────────────────────────┐
│ 通道1：语义层（命中指标）          │ 通道2：自由 NL2SQL（长尾兜底）        │
│ 指标匹配 → 口径解析               │ ① 表级粗召回 top-20（pgvector）      │
│ → 确定性 SQL 生成                │ ② 字段级精召回，保留 top-5 表         │
│（同环比/占比由引擎生成）           │ ③ Prompt 组装（DDL+业务名+枚举值）    │
│                                │ ④ LLM 生成 SQL → AST 校验            │
│                                │ ⑤ 校验失败自修复重试（≤2 次）          │
└───────────────┬───────────────┴───────────────┬───────────────────┘
                ↓        SQL 安全网关（统一出口）    ↓
  只读校验(AST白名单) → 注入检测 → 行级权限注入(WHERE) → 列级权限剔除/脱敏
  → 方言适配(PG/MySQL) → 超时(30s)/行数上限(10万) → 执行
  ↓
[LLM-2] 答案总结 + 图表推荐（单次调用，结构化输出）
```

**通道选择规则**：

- `QUERY_METRIC` 且指标匹配唯一/可选唯一 → 语义层通道
- `QUERY_TABLE`（未命中指标、问明细/清单类问题）→ 自由 NL2SQL 通道
- 指标模糊匹配多个（如"销售额"命中含税/不含税两个指标）→ 澄清式交互
- `GREETING`/`OUT_OF_SCOPE` → 友好回复，不进 SQL 链路

**自由 NL2SQL 通道细节**：

- 两阶段召回控制上下文规模：千张表级别不全量进 prompt
- 召回依据：问句 embedding 与表/字段/指标 embedding 余弦相似度 + 主题域/标签加权
- Prompt 组装要素：改写后问句、相关表 DDL（含注释/业务名）、字段枚举值、表关联关系、目标方言、时间上下文（当前日期）、few-shot 示例
- SQL 生成失败（语法/AST 校验不过）→ 携带错误信息自修复重试，最多 2 次
- 生成结果缓存原始 LLM 输出，供 bad case 分析

### 5.4 对话与澄清式交互

- **会话模型**：conversation（会话）→ message（消息，含问句、改写问句、路由决策、SQL、结果摘要、图表配置、反馈）
- **多轮对话**：最近 N 轮（默认 5）进入 LLM-1 上下文做指代消解；改写后的独立问句是后续链路的唯一输入
- **澄清式交互**：

| 触发场景 | 交互形式 |
|---------|---------|
| 模糊匹配多个指标（"销售额"含税/不含税） | 选项卡片：指标名 + 口径说明，点选即续问 |
| 时间范围缺失（"GMV是多少"） | 反问 + 选项：[近7天 / 近30天 / 本月 / 自定义] |
| 维度歧义（"门店数"开业口径 vs 营业口径） | 展示两指标口径说明供选择 |
| 问句过于宽泛（无任何限定） | 引导式反问：建议补时间/维度/范围 |

- 澄清上下文（clarification）挂在会话上，用户点选后合并原问句续走链路，**不重新发起澄清**
- 澄清最多连续 2 轮，超过则按默认口径执行并明确告知用户假设

### 5.5 智能图表推荐

- LLM-2 依据查询结果列结构（维度数/度量数/是否时序/维度基数）输出结构化推荐：

```json
{
  "summary": "2026年10月华东大区GMV为1.2亿元，环比增长8%...",
  "chart": {
    "type": "line | bar | pie | stacked_bar | table",
    "x": "dt", "y": ["gmv"], "series": null
  },
  "suggestions": ["按渠道拆分", "看同环比趋势", "对比其他大区"]
}
```

- 推荐规则（内置 + LLM 兜底）：单度量+时序→折线；单度量+低基数维度→柱/饼；多度量/多维度→分组柱/堆叠柱；明细行数大→表格
- 前端渲染 ECharts，支持用户一键切换图表类型；`suggestions` 作为追问建议 chips 展示

### 5.6 反馈闭环与评测集

- 每次问答支持赞/踩；点踩必选原因（`SQL 报错 / 口径错误 / 数据不对 / 图表不当 / 其他`）+ 可补充说明
- 点踩消息自动进入 **evaluation_case**（bad case 池）
- 管理员在评测运营端：复核 bad case → 标注正确 SQL（形成黄金集）→ 修改指标口径/补 few-shot/优化 prompt
- **回归评测**：prompt / few-shot / 召回策略变更后，管理端触发评测集批量跑（评测模式：给定问句集 → 执行链路 → 与黄金 SQL 的结果集比对），输出准确率报告，防优化退化
- **运营看板**：按天/数据源/通道统计赞踩比与准确率趋势，定位低准确率场景

### 5.7 数据权限（行/列级）

- **数据源可见性**：用户 ↔ 数据源绑定，不可见数据源的表不参与召回与问数
- **行级权限**：规则配置化（`维度字段 in (值集合)`，支持按角色批量配置）；安全网关在 AST 级向 WHERE 注入条件，**两通道统一生效**，LLM 无感知（prompt 不含权限信息）
- **列级权限**：字段可标记敏感级别；无权限字段在 AST 级从 SELECT 与条件中剔除；标记"可脱敏"的字段返回掩码值（如 `138****8000`）
- 权限规则变更即时生效（下次查询重新解析）

## 6. 数据模型设计（核心表）

```
-- 用户体系
sys_user / sys_role / sys_user_role / sys_role_permission

-- 数据源与元数据
datasource                数据源（type: PG/MySQL，加密密码，pool 配置）
table_meta                表元数据（物理名/业务名/描述/主题域/标签/启用问数/向量化状态/DDL快照）
column_meta               字段元数据（物理名/业务名/类型/角色:维度|度量|时间/枚举字典/是否主键）
table_relation            表关联（左表.字段 = 右表.字段，join 类型）
embedding                 向量表（ref_type: table|column|metric, ref_id, vector vector(1536)）

-- 三层指标体系
metric_atomic             原子指标（表/聚合函数/度量字段/维度集 JSON）
metric_derived            派生指标（原子指标引用/时间周期/修饰词/统计粒度）
metric_composite          复合指标（表达式：指标引用四则运算/同环比/占比模式）

-- 对话
conversation              会话（用户/数据源/标题/状态）
message                   消息（问句/改写问句/intent/路由决策/SQL/结果摘要/图表配置/LLM原始输出/token用量/耗时）
clarification             澄清上下文（触发原因/选项 JSON/用户选择/状态）

-- 反馈与评测
feedback                  赞/踩（消息引用/原因/说明）
evaluation_case           评测集（bad case 池 + 黄金集：问句/期望 SQL/标注状态）
quick_query               收藏/快捷查询（问句/会话引用/用户）

-- 权限
row_permission            行级权限规则（数据源/维度字段/值集合/角色绑定）
column_permission         列级权限规则（表.字段/敏感级别/可否脱敏/角色绑定）
data_permission_binding   用户↔数据源可见性绑定

-- 运营
query_log                 查询执行日志（traceId/SQL/耗时/行数/状态/通道）
```

## 7. API 设计（REST + SSE，核心接口）

```
# 数据源管理
POST   /api/v1/datasources                 创建（含密码加密）
PUT    /api/v1/datasources/{id}            更新
DELETE /api/v1/datasources/{id}            删除（级联停用相关表/指标）
GET    /api/v1/datasources                 列表（分页）
POST   /api/v1/datasources/{id}/test       连通性测试
POST   /api/v1/datasources/{id}/sync       元数据同步（全量/增量）

# 表结构配置
GET    /api/v1/tables                      表列表（数据源/主题域过滤+搜索）
GET    /api/v1/tables/{id}                 表详情（含字段与关联）
PUT    /api/v1/tables/{id}                 更新表元数据（业务名/描述/主题域/标签/启用问数）
PUT    /api/v1/tables/{id}/columns         批量更新字段（业务名/角色/枚举字典）
POST   /api/v1/tables/{id}/relations       配置表关联
POST   /api/v1/tables/{id}/revector        手动重新向量化

# 指标管理（三类指标统一资源）
POST   /api/v1/metrics                     创建（body.level: atomic|derived|composite）
PUT    /api/v1/metrics/{id}                更新
GET    /api/v1/metrics                     列表（level/主题域/关键词过滤）
POST   /api/v1/metrics/{id}/validate       校验（字段存在性/表达式/维度集）
POST   /api/v1/metrics/{id}/preview        SQL 预览 + 试跑（限量返回）

# 对话问数
POST   /api/v1/chat/conversations                          创建会话
GET    /api/v1/chat/conversations                          会话列表
DELETE /api/v1/chat/conversations/{id}                     删除会话
POST   /api/v1/chat/conversations/{id}/messages            发问（SSE 流式响应）
POST   /api/v1/chat/clarifications/{id}/answer             澄清应答（点选选项后续走）
GET    /api/v1/chat/messages/{id}                          消息详情（SQL/图表配置/原始输出）

# 反馈与收藏
POST   /api/v1/feedbacks                   赞/踩（消息 id + 原因）
POST   /api/v1/quick-queries               收藏问句
GET    /api/v1/quick-queries               收藏列表
DELETE /api/v1/quick-queries/{id}          取消收藏

# 评测运营
GET    /api/v1/evaluations/cases           评测集列表（bad case 池/黄金集）
PUT    /api/v1/evaluations/cases/{id}      标注（正确 SQL/口径修正记录）
POST   /api/v1/evaluations/run             触发回归评测（异步任务）
GET    /api/v1/evaluations/runs/{id}       评测任务状态与报告
GET    /api/v1/stats/dashboard             准确率/用量看板数据

# 认证
POST   /api/v1/auth/login                  登录（JWT）
POST   /api/v1/auth/logout                 登出
GET    /api/v1/auth/me                     当前用户信息与权限
```

## 8. 前端页面设计

| 页面 | 路由 | 核心交互 |
|------|------|---------|
| 问数对话端（核心） | `/chat` | 左栏：会话列表 + 快捷问数（收藏 chips）；主区：SSE 流式打字机对话、**澄清选项卡片**（点选续问）、SQL 可展开折叠、**图表/表格一键切换**、赞/踩按钮、追问建议 chips |
| 数据源管理 | `/datasources` | CRUD 表单 + 连通性测试按钮 + 最近同步状态/手动同步 |
| 表结构配置 | `/tables` | 左：主题域树；中：表列表（搜索/启用开关）；右/详情：字段批量编辑（业务名/维度度量/枚举字典）、表关联配置 |
| 指标管理 | `/metrics` | 指标目录树（主题域）+ 三层指标列表 + 创建向导（选原子→配派生→写表达式）+ 校验/SQL 预览 |
| 评测运营 | `/evaluations` | bad case 列表（原始对话上下文 + 标注正确 SQL）、黄金集管理、评测任务触发与报告、准确率看板 |
| 系统管理 | `/system` | 用户/角色、行级列级权限规则、枚举字典维护 |

**对话端消息卡片结构**（业务人员视角，默认隐藏技术细节）：

```
┌────────────────────────────────────┐
│ Q: 2026年10月华东大区GMV是多少？        │
│ ┌ 澄清卡片（如有）────────────────┐   │
│ │ 您想看：[含税GMV] [不含税GMV]      │   │
│ └───────────────────────────────┘   │
│ A: 2026年10月华东大区GMV为1.2亿元…    │
│ ┌ ECharts 图表 ──────────────────┐  │
│ │ [折线] [柱状] [饼图] [表格] 切换    │  │
│ └───────────────────────────────┘   │
│ 📊 生成SQL（可展开）  👍 👎           │
│ 💡 按渠道拆分 | 看同环比 | 对比其他大区 │
└────────────────────────────────────┘
```

## 9. 非功能设计

### 9.1 性能

- **LLM 调用预算**：单次问数最多 5 次调用（LLM-1 改写+意图路由 1 次、SQL 生成 1 次、自修复 ≤2 次、LLM-2 总结+图表 1 次）；典型路径 3 次（语义层命中且无自修复时 2 次）
- **延迟目标**：P50 < 8s，P95 < 15s（瓶颈在 LLM 生成，SSE 流式输出缓解等待感知）
- **缓存**：相同（改写问句 + 数据源 + 参数 + 权限指纹）短期 Redis 缓存（默认 5min TTL，可配置关闭）
- **召回性能**：pgvector 毫秒级，配合 HNSW 索引

### 9.2 SQL 安全

- AST 白名单校验：**仅允许 SELECT**，禁止 INSERT/UPDATE/DELETE/DDL/多语句/注释注入
- 参数化拼接，禁止字符串直接拼接用户输入
- 执行超时（默认 30s，超时 kill）与返回行数上限（默认 10 万）
- 只读数据库账号要求（接入时探测提示）
- SQL 执行日志全量留痕（query_log）

### 9.3 可观测性

- traceId 贯穿：会话 → 消息 → LLM 调用 → SQL 执行全链路
- 打点：LLM token 用量/耗时/模型、召回命中率、SQL 执行耗时/行数、缓存命中率、准确率（赞踩比）
- 日志分级：业务日志（INFO）与链路调试日志（DEBUG，含 prompt 原文，默认关闭）

### 9.4 限流与配额

- 每用户并发问数上限（默认 2），全局限流保护目标库
- LLM 月度 token 预算告警（可配置阈值）

### 9.5 部署

- docker-compose 三容器：`iqp-app`（Spring Boot）、`iqp-postgres`（PostgreSQL 16 + pgvector 镜像）、`iqp-redis`
- LLM 不进 compose，走外部 API 或独立部署的 OpenAI 兼容服务
- 配置全部支持环境变量覆盖，适配容器化部署

## 10. 工程结构

```
intelligent-query-platform/
├── iqp-backend/                         # Spring Boot 后端（Maven）
│   ├── pom.xml
│   └── src/main/java/com/iqp/
│       ├── IqpApplication.java
│       ├── chat/                        # 对话/消息/澄清/Embedding/术语/推荐/预测（controller/service/mapper/entity/support）
│       ├── semantic/                    # 语义层：表/字段/模型/指标 + 确定性 SQL（controller/service/mapper/entity/support）
│       ├── nl2sql/                      # LLM 通道：召回/SQL 生成/自修复（controller/service/mapper/entity）
│       ├── datasource/                  # 数据源、动态连接池、元数据采集（controller/service/mapper/entity）
│       ├── feedback/                    # 反馈、快捷查询、评测（controller/service/mapper/entity）
│       ├── security/                    # 认证授权 + SQL 安全网关 + 行/列权限（controller/service/mapper/entity/filter/config/support）
│       ├── share / workspace / user / mcp / llm/  # 分享、工作空间、用户、MCP、LLM 客户端
│       └── common/                      # 通用：api/config/db/exception/sql/util + 应用配置
│   └── src/main/resources/
│       ├── application.yml
│       ├── db/migration/                # Flyway DDL
│       └── prompts/                     # LLM prompt 模板（外部化管理）
├── iqp-frontend/                        # Vue 3 前端
│   └── src/
│       ├── api/ components/{base,common,business}/ composables/ layouts/ router/ store/ utils/
│       └── views/{auth,chat,data,system,ops,share}/
├── docker-compose.yml
├── docs/
│   └── 2026-11-17-intelligent-query-platform-design.md   # 本文档
└── README.md
```

## 11. 后续规划（V2 方向）

- ClickHouse / Doris / StarRocks 等 OLAP 数据源接入
- 自动归因分析（指标波动自动下钻归因）
- 报表/看板沉淀（问数结果一键固化为看板）
- 数据血缘展示
- 多租户支持
- Agent 模式（多步自主分析）

## 12. 风险与对策

| 风险 | 对策 |
|------|------|
| 千张表规模下召回噪音大 | 两阶段召回 + 主题域/标签加权 + 启用问数开关控制面 |
| LLM 生成 SQL 准确率不达标 | 语义层优先覆盖核心指标；自修复重试；澄清式交互前置消歧；bad case 持续优化 |
| 相对时间解析错误（"上个月"歧义） | 引擎确定性解析 + 澄清确认；答案中明示时间范围假设 |
| 目标库慢查询拖垮业务库 | 只读账号 + 超时 kill + 行数上限 + 并发限流 |
| 指标口径配置错误污染语义层 | 指标创建强制校验 + SQL 预览试跑 + 灰度启用开关 |

> AI生成
