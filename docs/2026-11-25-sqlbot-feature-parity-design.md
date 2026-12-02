# SQLBot 对标能力补齐设计文档

> 版本：v1.0（2026-11-25）
> 来源：SQLBot（飞致云 DataEase 团队开源 ChatBI）对比分析结论，经用户确认范围后的详细设计。
> 定位：本文档是后续开发的**唯一依据**，每个能力项包含目标、表设计、API、核心逻辑、前端改动、验收标准。
> 原则：**不改变现有双通道架构**（语义层 MetricQueryEngine 优先 + NL2SQL 兜底），所有新能力挂在既有链路上；每批次独立交付可验证。

---

## 0. 总览

### 0.1 背景与差距结论

| 维度 | SQLBot | IQP 现状 | 结论 |
|------|--------|----------|------|
| 架构 | 纯 NL2SQL + RAG 多步流水线 | 语义层 + NL2SQL 双通道 | **IQP 路线更先进**（口径一致性是 ChatBI 核心痛点，SQLBot 未解决） |
| 检索增强 | 术语库 + 关键词提取 + 同义词扩展 + M-Schema | 仅表/指标向量召回 | **差距大**，批次 1/2 补齐 |
| few-shot | data_training 独立示例库，字面+向量双路召回，阈值可配 | GOLDEN 案例单路向量 top-2 | 差距中，批次 2 补齐 |
| 权限 | 行级（树形条件编译 SQL）+ 列级 | V1 建表零实现（row_permission 单列 IN 简化版 + column_permission MASK） | **欠账**，批次 1 按树形重建实现 |
| 可观测 | 每步 LLM 调用日志（messages/tokens/reasoning/耗时持久化） | query_log 表已建零实现，LLM 明细无记录 | **欠账**，批次 1 补齐 |
| 问题补全 | complete_question 逐轮重建意图，显式撤销/替换语义 | LLM-1 内 rewritten_query 单次调用 | 差距中，批次 2 补齐 |
| 集成 | MCP 服务 + API Key + assistant 嵌入 + g2-ssr | 无 | 批次 3 补齐 |
| 体验 | 猜你想问 + 数据预测 + 图表 | 无 | 批次 2/3 补齐 |

### 0.2 交付批次（已确认范围）

| 批次 | 能力项 | 迁移脚本 |
|------|--------|----------|
| **批次 1（P0 基础与治理）** | ① 系统配置表（基础设施）② 术语库（注入+同义词扩展）③ 全链路可观测 ④ 行/列级数据权限（树形条件） | V5、V6 |
| **批次 2（P1 准确率与体验）** | ⑤ SQL 示例库 ⑥ 问题补全精细化（撤销语义）⑦ 多数据源自动路由 ⑧ 猜你想问 | V7 |
| **批次 3（P2 预测与集成）** | ⑨ 数据预测 ⑩ MCP 服务（含 API Key）⑪ 图表分享与出图 | V8 |

### 0.3 依赖关系

```
app_config（①）──┬──> ⑤ few-shot 配置项
                 ├──> ⑥ 补全历史轮数
                 └──> ⑨ 预测窗口

② 术语库 ──> 改造 ChatService 指标召回 + Nl2SqlService 表召回（同义词扩展）
③ 可观测 ──> 后续所有能力统一埋点（llm_call_log）
④ 权限 ──> SecurityQueryExecutor 成为查询统一出口 ──> ⑨ 预测 / ⑪ 分享复用
```

### 0.4 暂缓清单（本设计不做）

- 工作空间多租户（单租户企业内部场景）
- Excel 数据源
- M-Schema 格式化 schema 表示（现有 schema 上下文够用）
- 多库方言 few-shot 模板（SQLBot 的 13 种 DB YAML 示例库）
- g2-ssr 独立 Node SSR 服务（⑪ 用前端 ECharts 导出替代）

---

## 1. 能力①：系统配置表 app_config（批次 1 基础设施）

### 1.1 目标

后续能力（few-shot 阈值、补全轮数、预测窗口等）需要运行时可调配置，避免改代码重启。参照 SQLBot system_config。

### 1.2 表设计（V5 迁移）

```sql
CREATE TABLE IF NOT EXISTS app_config (
    config_key VARCHAR(128) PRIMARY KEY,
    config_value TEXT,
    description VARCHAR(255),
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
```

### 1.3 初始配置项（V5 中 INSERT）

| config_key | 默认值 | 说明 | 使用方 |
|------------|--------|------|--------|
| chat.rewrite.history-rounds | 5 | 问题补全携带的历史轮数 | ⑥ |
| chat.followup.enabled | true | LLM-2 是否生成追问建议 | ⑧ |
| nl2sql.fewshot.topk | 2 | few-shot 注入条数上限 | ⑤ |
| nl2sql.fewshot.similarity-threshold | 0.75 | 向量召回相似度阈值 | ⑤ |
| nl2sql.fewshot.literal-enabled | true | 是否启用字面双路召回 | ⑤ |
| terminology.auto-expand | true | 术语同义词是否参与召回扩展 | ② |
| forecast.history-days | 90 | 预测使用的历史天数 | ⑨ |
| recommendation.topn | 5 | 猜你想问返回条数 | ⑧ |

### 1.4 后端设计

- 新增 `common/entity/AppConfigEntity.java`、`common/mapper/AppConfigMapper.java`（复用 MyBatis 现有模式）
- 新增 `common/service/AppConfigService.java`：
  - `String get(String key, String defaultValue)`（DB 优先，miss 用默认值，进程内缓存 60s）
  - `int getInt(String key, int def)` / `boolean getBool(String key, boolean def)`
- API（挂 `TableMetaController` 风格，新建 `common/controller/SystemConfigController.java`）：
  - `GET /api/v1/configs` → 全量配置列表
  - `PUT /api/v1/configs/{key}` body `{ "value": "..." }` → 更新并清缓存

### 1.5 前端

- `views/system/ConfigTab.vue`：key-value 表格（key、值、说明、行内编辑），挂 Admin.vue 新 Tab「系统配置」。

### 1.6 验收

1. 修改 `nl2sql.fewshot.topk` 为 3 后，不重启，下次 NL2SQL 注入 3 条示例。
2. 无效 key 返回默认值不报错。

---

## 2. 能力②：术语库（批次 1）

### 2.1 目标与价值

业务黑话/同义词是问数准确率最大瓶颈（"GMV=成交额=销售额"）。对标 SQLBot terminology：术语匹配后**注入 prompt 解释口径** + **同义词扩展参与表/指标向量召回**（用户已确认全量深度）。

### 2.2 表设计（V5 迁移）

```sql
CREATE TABLE IF NOT EXISTS terminology (
    id BIGSERIAL PRIMARY KEY,
    datasource_id BIGINT,                    -- NULL = 全局生效（所有数据源）
    main_word VARCHAR(128) NOT NULL,         -- 主术语，如 "GMV"
    synonyms TEXT,                           -- 同义词，英文逗号分隔，如 "成交额,商品交易总额"
    description TEXT NOT NULL,               -- 口径说明（注入 prompt），如 "指已支付订单的金额总和，不含退款"
    enabled SMALLINT NOT NULL DEFAULT 1,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_terminology_ds ON terminology (datasource_id);
```

设计取舍：不做 SQLBot 的父子两级表结构——主词+同义词单表即可覆盖（SQLBot 子节点本质就是同义词组）；术语表量级通常 < 500，**字面匹配为主，不做向量召回**。

### 2.3 核心逻辑

新增 `chat/TerminologyService.java`：

```java
public class MatchedTerm {
    private TerminologyEntity term;        // 命中的术语
    private String hitWord;                // 命中的词（main_word 或任一 synonym）
}

// 匹配：question 中包含 main_word 或任一 synonym（contains，大小写不敏感）
public List<MatchedTerm> match(Long datasourceId, String question)

// 同义词扩展：把命中术语的 main_word+synonyms 全部并入召回 query
// 例：query "GMV 按月" → "GMV 按月 成交额 商品交易总额"
public String expandQuery(Long datasourceId, String question, List<MatchedTerm> matched)
```

匹配规则：`datasource_id = ? OR datasource_id IS NULL`，enabled=1，deleted=0；同一术语多个词命中只计一次。

### 2.4 链路接入点（3 处）

| 位置 | 改动 | 效果 |
|------|------|------|
| `ChatService.applyDecision` LLM-1 前 | `match()` 结果注入 LLM-1 user prompt 术语块：`<terms><term word="GMV">口径说明</term>...` | 帮 LLM-1 理解口径、正确匹配指标/抽取参数 |
| `ChatService` 指标向量召回前 | `expandQuery()` 扩展 query 后再 embedding 召回 | "GMV"能召回描述含"成交额"的指标 |
| `Nl2SqlService` 表召回前 | 同上扩展 query；术语块注入 NL2SQL system prompt | "GMV"能召回 businessName 含"成交额"的表 |

开关：`terminology.auto-expand=false` 时跳过 expandQuery（仅保留 prompt 注入）。

### 2.5 API

新建 `chat/TerminologyController.java`：

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | `/api/v1/terminologies?datasourceId=` | 列表（可按数据源筛选，含全局） |
| POST | `/api/v1/terminologies` | 新建（校验 main_word 非空、datasource 存在） |
| PUT | `/api/v1/terminologies/{id}` | 编辑 |
| DELETE | `/api/v1/terminologies/{id}` | 逻辑删除 |
| POST | `/api/v1/terminologies/{id}/toggle` | 启停 |

### 2.6 前端

- 新建 `views/data/TerminologyTab.vue`：顶部数据源筛选（含"全局"），表格列：主术语/同义词/口径说明/作用域/状态 switch/编辑/删除；新建与编辑用 dialog（主术语、同义词 tags 输入、口径说明 textarea、作用域下拉）。
- Admin.vue 挂 Tab「术语库」。
- `api/index.js` 增加 terminologies CRUD 封装。

### 2.7 验收

1. 配置术语 GMV（同义词：成交额，说明：已支付订单金额总和），问"上月 GMV"：LLM-1 意图识别 prompt 中出现该术语说明；指标召回能命中描述含"成交额"的指标。
2. 术语停用后不再注入。
3. 无术语命中时行为与现状完全一致（回归）。

---

## 3. 能力③：全链路可观测（批次 1）

### 3.1 目标

对齐 SQLBot 的每步日志能力：**每次 LLM 调用的输入/输出/tokens/耗时/错误全部持久化**，回答"这条 SQL 为什么错"。同时启用 V1 已建未用的 `query_log` 表。

### 3.2 表设计（V5 迁移）

```sql
CREATE TABLE IF NOT EXISTS llm_call_log (
    id BIGSERIAL PRIMARY KEY,
    trace_id VARCHAR(64) NOT NULL,           -- 消息级 trace（每次用户提问生成一个 UUID）
    message_id BIGINT,
    conversation_id BIGINT,
    user_id BIGINT,
    step VARCHAR(32) NOT NULL,               -- INTENT / NL2SQL / SUMMARY / RECOMMEND / FORECAST / MCP_QUERY
    model VARCHAR(128),
    input_text TEXT,                         -- 完整 user prompt（含 system 拼接后截断？见 3.3）
    output_text TEXT,
    input_tokens INT,
    output_tokens INT,
    elapsed_ms BIGINT,
    status VARCHAR(16) NOT NULL,             -- SUCCESS / ERROR
    error_msg TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_llm_call_trace ON llm_call_log (trace_id);
CREATE INDEX IF NOT EXISTS idx_llm_call_time ON llm_call_log (created_at);
```

`query_log`（V1 已有，字段够用，直接启用）：trace_id/user_id/conversation_id/message_id/datasource_id/route_channel/sql_text/row_count/elapsed_ms/status/error_msg。

### 3.3 埋点设计

新增 `chat/LlmCallLogService.java`（insert 单条 + 按 trace/message 查询）。

**埋点方式**：调用侧包装（不侵入 LlmClient）。ChatService/Nl2SqlService 的每次 `llmClient.chat(...)` 调用统一走以下模式：

```java
long start = System.currentTimeMillis();
LlmClient.ChatResult result;
String status = "SUCCESS", error = null;
try {
    result = llmClient.chat(systemPrompt, userPrompt);
} catch (RuntimeException e) {
    status = "ERROR"; error = e.getMessage(); throw e;
} finally {
    llmCallLogService.log(LlmCallLog.of(traceId, messageId, conversationId, userId,
        "INTENT", model, systemPrompt + "\n---USER---\n" + userPrompt,
        result != null ? result.getContent() : null,
        result != null ? result.getInputTokens() : null, result != null ? result.getOutputTokens() : null,
        System.currentTimeMillis() - start, status, error));
}
```

**input_text 存储策略**：`system 摘要（前 200 字）+ 完整 user prompt`（完整 system prompt 每 step 固定，查日志时按 step 索引模板即可，避免每条存 2KB+ 重复 system）。

**trace_id 生成**：`ChatService.ask()` 入口 `String traceId = UUID.randomUUID().toString()`，整条链路传递（LLM-1 → 语义层/NL2SQL → LLM-2 → query_log）。

**埋点位置清单**：

| step | 位置 | 现状 |
|------|------|------|
| INTENT | ChatService LLM-1 调用 | 新增 |
| NL2SQL | Nl2SqlService SQL 生成调用 | 新增 |
| SUMMARY | ChatService LLM-2 调用 | 新增 |
| RECOMMEND | ⑧ 追问生成（批次 2） | 预留 |
| FORECAST | ⑨ 预测解读（批次 3） | 预留 |
| MCP_QUERY | ⑩ MCP 工具调用（批次 3） | 预留 |

**query_log 写入**：`TargetQueryExecutor.execute` 包装层（新增 `chat/QueryLogService`）在执行完成后写入：route_channel（SEMANTIC/NL2SQL）、sql_text、row_count、elapsed_ms、status、error_msg。语义层与 NL2SQL 两条通道都经过它。

### 3.4 API

新建 `chat/controller/ObservabilityController.java`：

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | `/api/v1/messages/{id}/trace` | 消息详情：message 字段 + 该 trace 的 llm_call_log 列表 + query_log 列表（按时间排序） |
| GET | `/api/v1/observability/llm-logs?page=&size=&step=&status=&start=&end=&keyword=` | Admin 调用日志分页检索 |
| GET | `/api/v1/observability/query-logs?page=&size=&channel=&status=&start=&end=&keyword=` | 查询日志分页检索 |

### 3.5 前端

1. **消息详情 Drawer（聊天页）**：assistant 消息气泡加"详情"图标按钮 → el-drawer 展示：
   - 基本信息：意图/路由通道/匹配指标/最终 SQL/行数/耗时
   - LLM 调用时间线：每步卡片（step 名称、状态、tokens、耗时、可展开看 input/output 全文）
   - 查询执行记录：sql/rows/elapsed/status
2. **Admin「调用日志」Tab**（`views/ops/LlmLogTab.vue`）：双表切换（LLM 调用日志 / 查询日志），筛选条 + 分页表格，行点击弹窗看全文。

### 3.6 验收

1. 问一个问题后，llm_call_log 出现 INTENT + SUMMARY 两条（走 NL2SQL 时为 INTENT + NL2SQL + SUMMARY），query_log 出现一条，trace_id 一致。
2. 消息详情 Drawer 能完整还原本次提问的处理链路。
3. LLM 报错时 llm_call_log 记录 status=ERROR 与 error_msg。

---

## 4. 能力④：行/列级数据权限——树形条件（批次 1）

### 4.1 目标

对标 SQLBot row_permission（用户已确认选**树形条件**形态）：管理员为角色/用户配置 AND/OR 组合的行过滤条件，编译为 SQL WHERE 注入所有查询通道；列级 MASK 脱敏。企业落地刚需。

### 4.2 表设计（V6 迁移，重建 row_permission）

```sql
-- 树形条件版行权限（替换 V1 简化版）
DROP TABLE IF EXISTS row_permission;
CREATE TABLE row_permission (
    id BIGSERIAL PRIMARY KEY,
    datasource_id BIGINT NOT NULL,
    role_id BIGINT,                           -- 二选一，都空 = 对所有人生效
    user_id BIGINT,
    rule_name VARCHAR(128) NOT NULL,
    filter_tree TEXT NOT NULL,                -- JSON 树，见 4.3
    enabled SMALLINT NOT NULL DEFAULT 1,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_row_permission_ds ON row_permission (datasource_id);

-- 列权限（V1 已有，增强）
ALTER TABLE column_permission ADD COLUMN IF NOT EXISTS enabled SMALLINT NOT NULL DEFAULT 1;
ALTER TABLE column_permission ADD COLUMN IF NOT EXISTS deleted SMALLINT NOT NULL DEFAULT 0;
ALTER TABLE column_permission ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP;
-- action 取值约束：MASK（脱敏）/ DENY（隐藏）
```

`data_permission_binding`（user↔datasource 访问绑定）保留不动，本批不实现其功能（数据源访问控制已由前端会话绑定隐式实现），文档记录为后续项。

### 4.3 filter_tree JSON 规范

```json
{
  "type": "group",
  "logic": "AND",                            // group 内子条件连接方式：AND / OR
  "children": [
    { "type": "condition", "field": "region", "op": "IN", "value": ["华东", "华南"] },
    { "type": "group", "logic": "OR", "children": [
        { "type": "condition", "field": "city", "op": "=", "value": "杭州" },
        { "type": "condition", "field": "city", "op": "=", "value": "上海" }
    ]}
  ]
}
```

- condition 的 op 白名单：`=`、`!=`、`IN`、`NOT IN`、`LIKE`、`NOT LIKE`、`>`、`<`、`>=`、`<=`、`IS NULL`、`IS NOT NULL`
- group 至少含 1 个 child；树最大深度 5；单树节点数 ≤ 50
- 第一版**不支持系统变量**（如 `${user.department}`），value 为静态字面值，文档记录为后续项

### 4.4 核心逻辑

#### 4.4.1 规则解析（新增 `security/service/PermissionService.java`）

```java
// 取当前用户在某数据源生效的行权限规则（user 优先：用户有规则则忽略其角色的规则）
public List<RowPermissionEntity> effectiveRowRules(Long userId, Long datasourceId)
// 1. 查 user_id = userId 且 enabled 的规则
// 2. 若无，查该用户所有角色（sys_user_role join sys_role）的规则
// 3. 都无 → 返回空列表（不限制）

// 取生效的列权限
public List<ColumnPermissionEntity> effectiveColumnRules(Long userId, Long datasourceId)
```

#### 4.4.2 树形条件编译器（新增 `security/PermissionSqlCompiler.java`）

```java
// 编译单棵树为带括号的 SQL 片段（不带头尾 AND）
// 字段名白名单校验：field 必须匹配 ^[a-zA-Z_][a-zA-Z0-9_]*$（复用 MetricQueryEngine.q() 同规则）
// 字面值转义：复用 MetricQueryEngine.escapeLiteral 规则（单引号翻倍、拒反斜杠/控制字符）
// IN/NOT IN 的 value 为数组；IS NULL/IS NOT NULL 无 value
public String compileTree(JsonNode tree)
// 多规则合并：(tree1) AND (tree2) AND ...
public String compileRules(List<RowPermissionEntity> rules)
```

#### 4.4.3 SQL 注入器（扩展 `nl2sql/service/SqlSecurityGate.java` 或新类）

```java
// 用 JSqlParser 把行过滤片段 AND 进最外层 SELECT 的 WHERE（无 WHERE 则新建）
// 只注入最外层（不碰子查询，聚合完整性优先）
public String injectRowFilter(String sql, String rowFilterSql)
```

#### 4.4.4 统一查询出口（新增 `security/service/SecurityQueryExecutor.java`）

包装 `TargetQueryExecutor`，成为**所有查询的唯一出口**：

```java
public QueryResult execute(Long userId, Long datasourceId, String sql,
                           String routeChannel, Long messageId, String traceId, List<Object> params) {
    List<RowPermissionEntity> rules = permissionService.effectiveRowRules(userId, datasourceId);
    if (!rules.isEmpty()) sql = gate.injectRowFilter(sql, compiler.compileRules(rules));
    QueryResult r = queryLogService.record(targetQueryExecutor.execute(datasourceId, sql, params), ...);  // 顺带写 query_log
    return columnMask(r, permissionService.effectiveColumnRules(userId, datasourceId));  // 列脱敏
}
```

列 MASK 规则（结果集后处理）：value 保留首尾各 1 字符，中间以 `****` 代替（长度 ≤ 2 全遮蔽）；列 DENY：该列从 columns/rows 中整体剔除。

#### 4.4.5 接入点改造

| 调用点 | 改动 |
|--------|------|
| ChatService 语义层结果执行 | `targetQueryExecutor.execute` → `securityQueryExecutor.execute` |
| ChatService NL2SQL 结果执行 | 同上 |
| TableMetaController 数据预览 | 同上（预览同样受权限约束） |
| NL2SQL schema 注入 prompt | 命中 DENY 的列从 schema 文本中剔除（LLM 不可见，从源头避免生成引用被拒列的 SQL） |
| ⑨ 数据预测（批次 3） | 预测查询同样走 SecurityQueryExecutor |
| ⑪ 分享页（批次 3） | 分享读取时按 creator 的权限快照执行（见 11.4） |

### 4.5 API

新建 `security/PermissionController.java`：

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | `/api/v1/permissions/row?datasourceId=` | 行权限规则列表 |
| POST | `/api/v1/permissions/row` | 新建规则（服务端校验 filter_tree 结构/深度/op 白名单/字段名格式） |
| PUT | `/api/v1/permissions/row/{id}` | 编辑 |
| DELETE | `/api/v1/permissions/row/{id}` | 删除 |
| POST | `/api/v1/permissions/row/{id}/toggle` | 启停 |
| POST | `/api/v1/permissions/row/{id}/test` | 试跑：给定样例 SQL 返回注入后的完整 SQL（预览效果，不执行） |
| GET/POST/PUT/DELETE | `/api/v1/permissions/column...` | 列权限同套路 CRUD + toggle |
| GET | `/api/v1/permissions/users-roles?datasourceId=` | 返回可绑定的 user/role 下拉数据（sys_user + sys_role） |

### 4.6 前端

新建 `views/system/PermissionTab.vue`：

1. 顶部数据源选择；下方两个区块（行权限卡片列表 / 列权限表格）。
2. **树形条件编辑器**（dialog 内嵌套组件 `FilterTreeEditor.vue`）：
   - 根节点 group 卡片：logic 单选 AND/OR + 子节点列表 + 「+条件」「+条件组」按钮
   - condition 行：字段下拉（该数据源 table_meta 的 column_meta 检索选择）、op 下拉、值输入（IN 用 tags 多值；IS NULL 无值）
   - 递归渲染子 group；删除按钮；保存前前端校验（深度/节点数/空值）
3. 列权限表格：表名.列名选择器 + action（MASK/DENY）+ 绑定 user/role + 启停。
4. 「试跑」按钮：选一条样例 SQL → 展示注入后的 SQL 文本。

### 4.7 验收

1. 配置规则「region IN (华东,华南)」绑定用户 A：A 问"各区域销售额"→ 语义层 SQL 与 NL2SQL SQL 的 WHERE 均含该条件；表结构预览同样被过滤。
2. 配置列 MASK（phone）：查询结果 phone 列脱敏；配置 DENY（salary）：schema 注入与结果集中 salary 均不可见。
3. 用户 A 有 user 级规则时，其角色规则被忽略。
4. filter_tree 含非法字段名（`region; DROP TABLE`）时保存被拒。
5. 无任何规则用户行为与现状一致（回归）。

---

## 5. 能力⑤：SQL 示例库（批次 2）

### 5.1 目标

GOLDEN few-shot 已有雏形（评测案例 EVAL 向量化 top-2 注入）。本能力对标 SQLBot data_training，升级为**独立管理的示例库**：人工录入 + 评测转入、字面+向量**双路召回**、topK/阈值/开关可配（用户已确认新建独立表）。

### 5.2 表设计（V7 迁移）

```sql
CREATE TABLE IF NOT EXISTS sql_example (
    id BIGSERIAL PRIMARY KEY,
    datasource_id BIGINT NOT NULL,
    title VARCHAR(255),                      -- 可选标题，如"退款示例"
    question TEXT NOT NULL,                  -- 标准问法
    sql_text TEXT NOT NULL,                  -- 标准 SQL
    status VARCHAR(16) NOT NULL DEFAULT 'ENABLED',   -- ENABLED / DISABLED
    priority INT NOT NULL DEFAULT 0,         -- 大者先注入
    source VARCHAR(16) NOT NULL DEFAULT 'MANUAL',    -- MANUAL / FROM_EVALUATION
    ref_case_id BIGINT,                      -- 来源评测案例 id（转入时记录）
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_sql_example_ds ON sql_example (datasource_id);
```

向量复用现有 `embedding` 表：ref_type=`FEWSHOT`，ref_id=example.id，ref_text=question（与 EVAL 同一套 EmbeddingService）。

### 5.3 双路召回（改造 `Nl2SqlService`）

```
buildFewShotBlock(datasourceId, question, queryVector):
  1. 字面路（nl2sql.fewshot.literal-enabled=true 时）：
     取 question 中 2-gram 以上关键词（按现有 extractKeywords 逻辑），
     SELECT ... WHERE status='ENABLED' AND (question ILIKE '%kw1%' OR ...) ORDER BY priority DESC, id DESC
  2. 向量路：embedding 表 ref_type='FEWSHOT' AND datasource_id=?，
     相似度 >= nl2sql.fewshot.similarity-threshold ORDER BY 相似度 DESC
  3. 合并：字面命中优先（priority 排序），向量补足，按 id 去重，
     截取 nl2sql.fewshot.topk 条
  4. 注入块（沿用现有 <sql-examples> 格式）：
     "以下是与当前问题相似的标准 SQL 示例，供口径与写法参考（不要照抄，需按当前问题调整）"
```

GOLDEN 评测案例（ref_type=EVAL）**不再注入 NL2SQL prompt**（由本库承接 few-shot 职责；评测案例回归纯评测用途）。FeedbackController.annotate 中 GOLDEN 的 EVAL 向量化逻辑保留（评测召回仍用），但 `retrieveGoldenCases` 从 Nl2SqlService 移除。

### 5.4 API

新建 `nl2sql/SqlExampleController.java`：

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | `/api/v1/sql-examples?datasourceId=&status=&keyword=` | 列表 |
| POST | `/api/v1/sql-examples` | 新建（立即向量化 FEWSHOT） |
| PUT | `/api/v1/sql-examples/{id}` | 编辑（question 变更时重新向量化） |
| DELETE | `/api/v1/sql-examples/{id}` | 删除（清 FEWSHOT 向量） |
| POST | `/api/v1/sql-examples/{id}/toggle` | 启停 |
| POST | `/api/v1/sql-examples/from-evaluation/{caseId}` | 从评测 GOLDEN 转入（question + actual_sql→sql_text，source=FROM_EVALUATION，ref_case_id 记录） |

### 5.5 前端

1. 新建 `views/data/SqlExampleTab.vue`：数据源筛选 + 列表（问题/SQL 摘要/优先级/来源/状态 switch/操作），编辑 dialog（问题、SQL textarea、优先级）。
2. EvalTab 的 GOLDEN 行加「转示例」按钮（调 from-evaluation 接口，成功提示）。
3. Admin.vue 挂 Tab「SQL 示例」。

### 5.6 验收

1. 录入示例"查退款订单 → SELECT ..."，问"有多少退款"时 NL2SQL prompt 注入该示例（llm_call_log 的 input_text 可见）。
2. 字面未命中但语义相似时，向量路召回（threshold 调 0.7 验证）。
3. topK=2 时最多注入 2 条，priority 大者优先。
4. 评测 GOLDEN 转入后示例库出现新记录且自动向量化。

---

## 6. 能力⑥：问题补全精细化——撤销语义（批次 2）

### 6.1 目标

对标 SQLBot complete_question 的核心价值：多轮对话中"不对，换成上月"这类**条件修改/撤销**语义，当前单次 rewritten_query 会丢失。升级 LLM-1 的意图重建指令为逐轮累积模式。

### 6.2 设计

**不新增 LLM 调用**（SQLBot 是独立一步，我们内联进 LLM-1，省一次调用与延迟），只改 `Prompts.INTENT_SYSTEM` 与 LLM-1 user prompt 组装：

1. **user prompt 增加历史块**：查当前会话最近 `chat.rewrite.history-rounds`（默认 5）轮 user 消息及其 assistant 消息摘要：

```
<conversation-history>
  <round index="1">
    <user-question>上月各区域销售额</user-question>
    <assistant-answer context="意图:METRIC_QUERY; 指标:销售额; 维度:区域; 时间:上个月"/>
  </round>
  ...
</conversation-history>
<current-question>不对，换成 GMV</current-question>
```

2. **INTENT_SYSTEM 增加「意图更新规则」**（对齐 SQLBot template.yaml:9 语义）：

```
## 意图重建规则（基于对话历史）
1. 以最近一轮已确认的完整意图为基础，应用 current-question 的修改
2. 延续仍适用的条件（维度/筛选/时间）；明确修改的条件用新值；明确撤销的条件移除
3. 同一条件以最近一次修改为准；后续未提及不代表恢复旧值
4. 明确切换话题时，清除旧话题全部条件，围绕新话题重建
5. rewritten_query 必须是自足完整的分析问题（含时间/维度/筛选），不依赖历史
6. 补全仅依据历史与当前提问中的信息，不编造条件
```

3. ChatService 组装历史时，assistant-answer context 从 message 表读取（intent/matched_metric_id/sql_text 摘要 + summary）。

### 6.3 验收（多轮对话用例）

| 轮次 | 提问 | 预期 rewritten_query |
|------|------|---------------------|
| 1 | 上月各区域销售额 | 上个月各区域的销售额 |
| 2 | 换成 GMV | 上个月各区域的 GMV（换指标，保留维度/时间） |
| 3 | 只看华东 | 上个月华东区域的 GMV（加筛选，保留其余） |
| 4 | 不要华东了，看最近 7 天 | 最近 7 天的 GMV（撤销区域，改时间） |
| 5 | 换个话题，昨天订单量多少 | 昨天的订单量（清空旧条件） |

---

## 7. 能力⑦：多数据源自动路由（批次 2）

### 7.1 目标

conversation.datasource_id 允许 NULL=自动模式，LLM-1 根据问题从可用数据源中选择，省去手动切换。

### 7.2 设计

1. **DB 无改动**（conversation.datasource_id 本来就 nullable）。
2. **LLM-1 prompt（自动模式时）**注入数据源列表块：

```
<available-datasources>
  <datasource id="1" name="销售库" description="订单、支付、退款业务数据"/>
  <datasource id="2" name="库存库" description="库存、仓储、物流数据"/>
</available-datasources>
输出 schema 的 JSON 增加 "datasource_id" 字段（整数，从上述列表选择最匹配的一个；无法判断时输出 null）
```

3. **ChatService 处理**：自动模式下 LLM-1 输出 datasource_id 非 null 且存在 → 用之；null → 报错让用户手动选择（返回澄清消息，前端弹出数据源选择）。手动模式（conversation.datasource_id 非 NULL）行为完全不变。
4. **指标/表召回限定**：选定数据源后再做指标匹配与召回（现有逻辑已按 datasourceId 过滤，无需改）。
5. **消息记录**：message 表加 `datasource_id` 列（V7 迁移 `ALTER TABLE message ADD COLUMN IF NOT EXISTS datasource_id BIGINT`），记录每轮实际使用的数据源；消息详情与前端展示用。

### 7.3 前端

1. 会话创建/侧栏数据源下拉增加「自动」选项（value=null，默认选中）。
2. assistant 消息卡片显示本轮实际数据源名（如「销售库」小标签）。
3. 自动模式且 LLM 无法判断时，前端弹数据源选择 dialog，选择后重发。

### 7.4 验收

1. 双数据源（销售库/库存库），自动模式问"库存周转率" → 路由到库存库，消息标签显示。
2. 问无关问题 LLM-1 输出 null → 前端弹选择框。
3. 手动模式行为不变（回归）。

---

## 8. 能力⑧：猜你想问（批次 2）

### 8.1 目标

输入框上方推荐 3-5 个问题（chips），降低使用门槛；回答卡片下方给 2-3 个追问建议。**规则生成为主，不额外调 LLM**（省 token 省延迟）。

### 8.2 设计

新增 `chat/RecommendationService.java`：

```java
public List<String> recommend(Long datasourceId, Long conversationId) {
    // 权重合并去重，取 recommendation.topn（默认 5）：
    // 1. 指标模板（权重 3）：enabled 指标 → "最近30天{指标名}的整体表现" / "按{第一个维度}看最近30天{指标名}"
    // 2. 示例问题（权重 2）：sql_example 的 question（批次⑤表）
    // 3. 本会话历史热词（权重 1）：本 conversation 中 user question 按相似度抽 top（同问法不重复推荐）
}
```

**追问建议**：LLM-2（SUMMARY step）prompt 增加输出字段 `follow_up_questions`（2-3 个与本回答相关的追问，如"要看各区域的对比吗"），受 `chat.followup.enabled` 开关控制；存 message 表新列（V7 迁移 `ALTER TABLE message ADD COLUMN IF NOT EXISTS follow_up_questions TEXT`，JSON 数组字符串）。

### 8.3 API

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | `/api/v1/recommendations?datasourceId=&conversationId=` | 推荐问题列表（新会话/切换数据源时调用） |

### 8.4 前端

1. 聊天输入框上方 chips 横排（超出滚动），点击即填入发送；发送后刷新。
2. assistant 回答卡片下方「猜你想问」折叠区（follow_up_questions 渲染为可点击 chips）。

### 8.5 验收

1. 配置 3 个指标 + 2 个示例后，chips 出现对应推荐且不重复。
2. 回答完成显示追问建议，点击可发起下一轮。
3. followup 开关关闭时无追问区（回归项）。

---

## 9. 能力⑨：数据预测（批次 3）

### 9.1 目标

"下个月 GMV 会是多少"→ 基于历史时序的趋势预测。**代码算数（回归），LLM 只解读**，杜绝 LLM 算术错误。

### 9.2 设计

#### 9.2.1 意图识别

`Prompts.INTENT_SYSTEM` 的 intent 增加 `PREDICT`，输出 schema 增加：

```json
{ "intent": "PREDICT", "prediction": { "target": "GMV", "horizon_days": 30, "granularity": "day" } }
```

（horizon_days 从"下个月/未来 7 天"等解析，默认 30；granularity 支持 day/week/month，默认 day。）

#### 9.2.2 预测服务（新增 `chat/ForecastService.java`）

```java
public ForecastResult forecast(Long userId, Long datasourceId, Long metricId, int horizonDays, String granularity) {
    // 1. 经 SecurityQueryExecutor 拉取历史时序（forecast.history-days 默认 90 天，按粒度聚合）
    // 2. 最小二乘线性回归拟合趋势 + 最近一个周期的均值做季节因子
    // 3. 预测点 = trend(t) * seasonal；残差标准差 σ → 区间 [pred-1.28σ, pred+1.28σ]（80% 置信）
    // 4. 返回 { history: [...], forecast: [{date, value, lower, upper}], trendSlope, r2 }
}
```

数据点 < 14 个时返回错误："历史数据不足，无法预测"（LLM-2 转述）。

#### 9.2.3 链路

ChatService 识别 PREDICT → matched_metric 校验（必须有，预测针对指标）→ ForecastService.forecast → 结果注入 LLM-2 prompt（step=FORECAST）→ LLM-2 解读（趋势方向/幅度/区间，禁止改变数字）→ 前端图表。

### 9.3 前端

图表组件（ECharts）增加 forecast 数据系列：历史实线 + 预测虚线（`lineStyle.type:'dashed'`）+ 置信带（`markArea` 半透明），图例区分。

### 9.4 验收

1. 问"预测未来 7 天日销售额"：图表出现虚线预测段与置信带；总结含预测值与区间（数字与代码算出一致）。
2. 历史不足 14 点时报数据不足。
3. 指标匹配失败降级 NL2SQL（PREDICT 无指标时按普通查询处理，回归）。

---

## 10. 能力⑩：MCP 服务 + API Key（批次 3）

### 10.1 目标

把问数能力暴露为 MCP tool，供 Dify/n8n/Cursor 等外部 Agent 调用。**轻量自实现** MCP 协议子集（JSON-RPC 2.0 over HTTP POST），不引入 Spring AI 大依赖。

### 10.2 表设计（V8 迁移）

```sql
CREATE TABLE IF NOT EXISTS api_key (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(128) NOT NULL,              -- 用途备注，如 "Dify 集成"
    key_prefix VARCHAR(16) NOT NULL,         -- 展示用前缀（明文前 8 位）
    key_hash VARCHAR(128) NOT NULL,          -- SHA-256 全量哈希
    status SMALLINT NOT NULL DEFAULT 1,      -- 1 启用 0 吊销
    last_used_at TIMESTAMP,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
```

Key 生成规则：`iqp-` + 32 位随机 hex；**明文仅创建时返回一次**，DB 只存 SHA-256。

### 10.3 MCP 端点

`POST /api/v1/mcp`（Spring Security permitAll + `X-API-Key` header 校验，失败 401）。实现 JSON-RPC 2.0 三个方法：

| method | 说明 |
|--------|------|
| `initialize` | 返回 protocolVersion/capabilities/serverInfo |
| `tools/list` | 返回工具定义：`iqp_query`（问数）、`iqp_list_metrics`（指标目录） |
| `tools/call` | name=`iqp_query` 时 arguments={question} → 走 ChatService 完整链路（自动路由选数据源；无可用数据源时报错），返回 content=结论 + markdown 表格（前 50 行）；name=`iqp_list_metrics` 时返回指标清单 |

实现类 `mcp/McpController.java` + `mcp/McpService.java`（约 200 行：协议解析、分发、result/error 包装）；API Key 认证 `security/ApiKeyFilter.java`。MCP 调用链路埋点 step=MCP_QUERY，全链路走 SecurityQueryExecutor（权限：API Key 绑定一个内部服务用户，按其权限执行——V8 的 api_key 加 `user_id BIGINT NOT NULL`，创建时从现有用户中选择）。

### 10.4 前端

新建 `views/system/McpTab.vue`：API Key 管理（名称/绑定用户/前缀展示/状态/创建——明文仅弹窗展示一次/吊销）+ MCP 接入说明块（endpoint、JSON-RPC 示例、Dify 配置指引）。

### 10.5 验收

1. 创建 Key 后用 curl 调 initialize/tools/list 成功；错误 Key 401。
2. tools/call iqp_query 问"上月销售额"返回结论与数据表。
3. 吊销后调用 401；llm_call_log 有 MCP_QUERY 记录。

---

## 11. 能力⑪：图表分享与出图（批次 3）

### 11.1 目标

单条问答生成免登录分享链接（嵌入 wiki/群聊），支持导出图表 PNG。**前端 ECharts 导出替代 g2-ssr**（已确认暂缓清单），不引入 Node 服务。

### 11.2 表设计（V8 迁移）

```sql
CREATE TABLE IF NOT EXISTS share_link (
    id BIGSERIAL PRIMARY KEY,
    token VARCHAR(64) NOT NULL UNIQUE,       -- 随机 32 位 hex
    message_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,                 -- 创建人（权限快照依据）
    expires_at TIMESTAMP,                    -- NULL = 永久
    view_count BIGINT NOT NULL DEFAULT 0,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
```

### 11.3 设计

#### 11.3.1 分享链接

- `POST /api/v1/share` body `{messageId, expireDays?}` → 生成 token，返回 `/share/{token}`。
- 免登录路由：前端新增 `/share/:token` 页面（不进 Admin 布局）；`GET /api/v1/share/{token}`（permitAll）：校验未过期/未删除 → 返回该消息的**权限快照数据**。
- **权限快照**：分享读取时以**创建人 user_id** 经 SecurityQueryExecutor 重新执行消息 SQL（不存明文结果，防过期口径），获得与创建人一致的数据视图；view_count 自增。
- 分享页内容：问题 + 总结 + 图表（只读，无对话入口）+「数据截至 {执行时间}」标注。

#### 11.3.2 导出图片

- 图表卡片「导出 PNG」按钮：前端 `echartsInstance.getDataURL({pixelRatio:2})` + 标题/时间水印组装 → `POST /api/v1/share/{token}/image`（或消息级 `/api/v1/messages/{id}/image`）→ base64 存 `data/images/` 目录（IqpProperties 新增 `iqp.export-dir`，默认 `./data/images`）+ 静态资源映射 `/images/**` → 返回可外链 URL。
- 聊天页与分享页都可用。

### 11.4 前端

1. 聊天消息卡片「分享」按钮 → dialog（有效期选择：永久/7 天/30 天）→ 复制链接。
2. `/share/:token` 免登录只读页（复用图表组件）。
3. 图表右上角导出按钮。

### 11.5 验收

1. 分享链接未登录浏览器可打开，图表正常渲染，数据与创建人权限一致。
2. 过期链接返回「已失效」页。
3. 导出 PNG 可下载，含标题与时间水印。

---

## 12. 迁移脚本与配置汇总

| 脚本 | 批次 | 内容 |
|------|------|------|
| `V5__terminology_observability_config.sql` | 1 | terminology、llm_call_log、app_config 表 + app_config 初始数据 |
| `V6__permission_tree.sql` | 1 | 重建 row_permission（树形 filter_tree）、column_permission 增强（enabled/deleted/updated_at） |
| `V7__sql_example.sql` | 2 | sql_example 表、message 加 datasource_id/follow_up_questions 列 |
| `V8__share_apikey.sql` | 3 | share_link、api_key 表 |

application.yml 新增：`iqp.export-dir`（默认 `./data/images`）。

## 13. 新增文件清单

| 批次 | 后端 | 前端 |
|------|------|------|
| 1 | common/config/{AppConfigEntity,AppConfigMapper,AppConfigService,SystemConfigController}.java、chat/{TerminologyEntity,TerminologyMapper,TerminologyService,TerminologyController,LlmCallLogEntity,LlmCallLogMapper,LlmCallLogService,QueryLogService,ObservabilityController}.java、security/{PermissionService,PermissionSqlCompiler,SecurityQueryExecutor,RowPermissionEntity,RowPermissionMapper,ColumnPermissionEntity,ColumnPermissionMapper,PermissionController}.java | admin/{TerminologyTab,LlmLogTab,PermissionTab,ConfigTab}.vue、chat 消息详情 Drawer |
| 2 | nl2sql/SqlExample{Entity,Mapper,Controller}.java、chat/RecommendationService.java | admin/SqlExampleTab.vue、聊天页 chips/追问区/自动数据源 |
| 3 | chat/ForecastService.java、mcp/{McpController,McpService}.java、security/ApiKeyFilter.java、share/Share{Entity,Mapper,Controller}.java | admin/McpTab.vue、/share/:token 页、图表导出/分享按钮 |

## 14. 开发顺序与验证

每批次内顺序（依赖驱动）：

- **批次 1**：app_config → 可观测（埋点先行，后续改动全程可查）→ 术语库 → 权限
- **批次 2**：SQL 示例库 → 问题补全 → 自动路由 → 猜你想问
- **批次 3**：数据预测 → MCP → 分享出图

每能力完成标准：迁移执行通过 + `mvn compile` 绿 + `npm run build` 绿 + 本能力验收项逐条自测通过 + 埋点在 llm_call_log 可见。

## 15. 后续迭代候选（本次不做，记录）

- `data_permission_binding` 的数据源访问控制（前端数据源可见性过滤）
- filter_tree 系统变量（`${user.department}` 等）
- filter_tree 条件引用其他表（子查询形式）
- g2-ssr 服务端图表渲染（分享场景若前端导出不满足再评估）
- SQLBot 式 13 库方言 few-shot 模板、Excel 数据源、工作空间多租户

> AI生成
