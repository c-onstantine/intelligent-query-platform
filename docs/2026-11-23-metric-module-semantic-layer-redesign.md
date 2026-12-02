# 指标模块重构 — 现代语义层设计

日期：2026-11-23
状态：已确认（与产品负责人逐项澄清后批准）；2026-12-02 更新：RATIO 对齐 dbt ratio 语义（分子分母引用指标、口径筛选拆分两侧），见文末更新记录
范围：指标建模 / 管理 / SQL 生成 / 问数链路适配

## 1. 背景与问题

当前三层指标体系（原子/派生/复合）沿袭阿里 OneData 命名，但对照 dbt Semantic Layer（MetricFlow）、Cube、Looker 三个语义层事实标准，存在两处根本性偏差与多处缺口：

1. **派生指标固化**：时间周期/修饰词/粒度存进指标定义（"近30天销售额"成为独立指标）→ 指标目录爆炸，业界是查询时参数
2. **维度与指标割裂**：`dimension_ids` 死字段，维度不能自由组合
3. 实体/Join 缺失：指标只能单表，跨表指标（"按用户地区看订单金额"）不支持
4. 管理面缺口：无编辑/删除/启停/目录
5. 复合指标交互差：手填 JSON 引用

## 2. 已确认决策

| 决策点 | 结论 |
|--------|------|
| 重构范围 | 只重构指标模块；问数链路仅做接口适配 |
| 跨表指标 | 本期实现：实体/join 图 + 多表 SQL 生成 |
| 存量数据 | 弃旧建新（V3 迁移重建，无存量包袱） |
| UI 概念 | 现代直译：语义模型 + 统一指标（不保留三层皮） |
| 同环比 | 查询参数（comparison），不是指标类型 |
| 版本化/审批流 | 不做（enabled 开关 + updated_at 即可） |

## 3. 数据模型（5 张表）

```
semantic_model（语义模型，1:1 业务表）
 ├─ datasource_id / table_meta_id(UNIQUE) / name(UNIQUE) / label
 ├─ primary_entity（主实体列） / default_time_dim（默认时间维度）
 └─ enabled / description

sm_dimension（维度）
 ├─ model_id / name(模型内唯一) / label / column_name
 └─ dim_type: CATEGORICAL | TIME   enum_dict

sm_measure（度量）★取代原子指标
 ├─ model_id / name(模型内唯一) / label / description
 ├─ agg: SUM|COUNT|COUNT_DISTINCT|AVG|MAX|MIN|NONE / column_name
 └─ unit / non_additive(字段预留，引擎不实现)

sm_join（模型关联）★激活 table_relation
 └─ left_model_id / right_model_id / left_column / right_column
    join_type: LEFT|INNER / UNIQUE(四元组)

metric（统一指标）★取代三层指标
 ├─ name(全局唯一) / label / description / metric_type
 ├─ metric_type: SIMPLE | RATIO | DERIVED
 ├─ SIMPLE → model_id + measure_name + metric_filters（口径筛选）
 ├─ RATIO  → numerator_measure + denominator_measure（引用指标名，dbt ratio 语义）
 │         + numerator_filters / denominator_filters（两侧口径筛选）
 ├─ DERIVED → expression（引用其它指标名）+ ref_metric_names
 ├─ owner / tags / enabled / created_at / updated_at
```

> 2026-12-02 更新：RATIO 分子分母由「同模型度量」改为「引用指标」，口径筛选由共享一份拆分为分子/分母两侧（新增 numerator_filters / denominator_filters 两列，V13 迁移）；旧版 RATIO 数据（引用度量名 + metric_filters）查询时自动走兼容分支。

### 指标类型语义

| 类型 | 定义 | 示例 |
|------|------|------|
| SIMPLE | 引用一个度量（+ 可选口径筛选） | 订单金额 = orders.order_amount(SUM) |
| RATIO | 分子指标 / 分母指标（引用指标，各自可带口径筛选） | 退款率 = refunded_orders / total_orders |
| DERIVED | 表达式引用其它指标 | 履约率 = (指标A - 指标B) / 指标A |

设计约束：
- RATIO 分子/分母引用指标（须同一数据源；侧口径筛选仅支持引用 SIMPLE 指标，跨模型/复杂口径比率用 DERIVED 组合）
- DERIVED 表达式仅指标名 + 四则运算 + 括号；引用指标必须 enabled 且无环（保存时校验 DAG）
- NONE 聚合的度量可直接查询原样值，但不参与分组聚合

## 4. 统一查询引擎（MetricQueryEngine）

```
POST /api/v1/queries
{
  "metrics": ["order_amount", "refund_rate"],      // ≥1 个
  "dimensions": ["region"],                        // 可选，分组维度
  "timeDim": "order_date",                         // 可选，缺省用模型默认时间维度
  "timeRange": {"period": "last_30d"} 或 {"start":"2026-11-01","end":"2026-11-30"},
  "filters": [{"dim": "channel", "op": "=", "value": "alipay"}],
  "comparison": "YOY|MOM|DOD",                     // 可选同环比
  "limit": 100
}
```

生成流程：
1. 解析 metrics → 依赖模型/度量/表达式树（DERIVED 递归展开，检测环）
2. 收集 involved models → **BFS 构建 join 图**（经 sm_join 边，最短路径；不可达 → BizException"模型 X 与 Y 未定义关联"）
3. SELECT = dimensions + 聚合表达式（度量内联；DERIVED 引用展开为内联聚合或标量子查询）
4. WHERE = 时间过滤（timeDim >= start AND < end+1d）+ 维度过滤
5. GROUP BY = dimensions（有聚合时）
6. comparison 存在 → 本期/上期双子查询 + 变化率列（沿用现有 buildCompareSql 模式）
7. 参数化 SQL → 现有 SQL 安全网关执行（超时/行数上限/AST 白名单）

周期枚举：last_7d/last_30d/last_90d/today/yesterday/this_week/this_month/last_month/this_year/last_year（兼容现有 resolvePeriod 中文词法映射）。

## 5. API 设计

```
# 语义模型
GET/POST          /api/v1/semantic-models?datasourceId=
GET/PUT/DELETE    /api/v1/semantic-models/{id}
POST              /api/v1/semantic-models/generate    {tableMetaId, dims:[...], measures:[...]}  一键生成
GET/POST/DELETE   /api/v1/semantic-models/{id}/dimensions|measures|joins  子资源 CRUD

# 指标（复用旧路径，旧三层接口同 PR 删除）
GET/POST          /api/v1/metrics?metricType=&keyword=
GET/PUT/DELETE    /api/v1/metrics/{id}
POST              /api/v1/metrics/{id}/preview     生成 SQL 预览（不执行）

# 统一查询
POST              /api/v1/queries                     引擎查询（试运行 + 问数共用）
```

> filters 的 op 枚举：`=|!=|<>|>=|<=|>|<|LIKE|IN`（沿用现有 qualifiers 校验）。
> 旧 `/api/v1/metrics` 三层接口删除（无存量依赖方，问数链路同 PR 适配）。

## 6. 前端界面

### 语义模型页（新 SemanticModelTab）
- 左：模型列表（按数据源过滤、关键字搜索）
- 右：详情三区——基本信息（主实体/默认时间维度/启停）、维度列表（增删改、CATEGORICAL/TIME 切换、枚举字典）、度量列表（增删改、聚合函数含 NONE、单位）、关联配置（目标模型 + 字段 + join 类型）
- "从表生成模型"向导：读 table_meta/column_meta 预填（主键→主实体、时间标记列→TIME 维度、字符列→维度、数值列候选→度量勾选）

### 指标页（重构 MetricTab）
- 指标目录：名称/业务名/类型 tag/所属模型/负责人/状态开关/操作（编辑/删除/预览）
- 新增/编辑对话框：类型选择 → SIMPLE（模型+度量）| RATIO（模型+分子+分母）| DERIVED（表达式编辑器 + 指标名 @ 联想）
- SQL 预览 + 试运行（表格展示样例数据）
- 全部下拉 filterable（沿用上轮改进）

### 顶部导航
Admin 页 Tab 增加"语义模型"入口。

## 7. 问数链路适配（不重构）

- ChatService 指标匹配：metric_atomic → metric 表（name/label/描述 向量化召回 + 精确匹配）
- LLM 意图路由输出 schema：`{metrics:[], dimensions:[], timeRange:{}, filters:[], comparison?}` → MetricQueryEngine
- NL2SQL 通道不动（长尾兜底）
- embedding ref_type：新增 MODEL / MEASURE / METRIC（模型保存时向量化，复用 EmbeddingService）

## 8. V3 迁移（弃旧建新）

```sql
DROP TABLE IF EXISTS metric_atomic, metric_derived, metric_composite, table_relation;
CREATE TABLE semantic_model / sm_dimension / sm_measure / sm_join / metric ...;
-- embedding 表不动；旧向量引用的 ref_type=METRIC 数据由 V3 清理后由新保存重建
DELETE FROM embedding WHERE ref_type = 'METRIC';
```

旧代码删除：MetricController 三层逻辑、SemanticSqlBuilder（保留可复用的周期解析/引号工具）。

## 9. 验收标准

1. 从表元数据一键生成模型 → 配置维度/度量/join → 创建 SIMPLE/RATIO/DERIVED 指标 → 预览 SQL 正确
2. 跨模型查询（维度在关联模型上）自动 join，SQL 正确执行出数
3. 同环比 comparison=YOY 生成双期对比列
4. 指标编辑/启停/删除全链路可用；禁用指标不被查询/召回
5. 问数"上月订单金额按地区"走语义层出数（适配后回归）
6. 环引用 DERIVED 保存被拦截；模型间无 join 路径查询报友好错误
7. mvn compile + npm run build 通过

## 10. 不做清单（YAGNI）

版本 diff/审批流、累积指标、non-additive 引擎逻辑（字段预留）、指标订阅/告警、指标级数据权限（行列权限模块另管）

## 11. 业界差距补齐（2026-11-23 第二轮）

对照 dbt MetricFlow / Looker / Cube / ThoughtSpot 盘点后补齐 7 项：

| # | 差距 | 业界做法 | 补齐实现 |
|---|------|---------|---------|
| 1 | NL2SQL 通道无表名白名单（LLM 可查任意表/系统表） | 数据范围硬边界 | SqlSecurityGate 全 AST 节点（FROM/JOIN/子查询/WITH/表达式内子查询）表名白名单校验；白名单 = 召回的 chat_enabled 表（schema.table + 裸名两形态） |
| 2 | 无指标级筛选器（"退款GMV"口径无法固化） | MetricFlow filter 参数 / Looker measure filters | V4 加 metric_filters 列（JSON 数组）；引擎编译为条件聚合 `SUM(CASE WHEN cond THEN col END)`——只作用于本指标，不影响同查询的其它指标；NONE 度量拒绝 |
| 3 | 维度值不翻译（分组出编码） | Looker dimension value label | sm_dimension.enum_dict 编译为 `CASE col WHEN 'code' THEN '中文' ELSE col END`，分组键=翻译后标签；筛选值同样翻译（用户可用中文筛） |
| 4 | NL2SQL 无 few-shot | ChatBI 标配 Golden SQL 注入 | 评测案例标注 GOLDEN 时向量化（ref_type='EVAL'）；问数时向量召回 top-2 相似问题 → 标准 SQL 注入 prompt；点踩自动回填 question/actualSql/datasourceId |
| 5 | 空结果硬答 | 空集诊断 | 0 行不调 LLM-2，直接给三条可操作建议（放宽时间/去筛选/核对取值） |
| 6 | 同环比缺差值 | Looker delta | comparison 输出加 change_value（绝对差）列 |
| 7 | 默认排序不友好 | TopN 视图 | 有分组维度时 ORDER BY 第一个指标 DESC |

指标级筛选 JSON：`[{"dim":"status","op":"=","value":"refunded"}]`，op 白名单同查询过滤（=/!=/>=/LIKE/IN…），dim 必须为模型维度，保存时校验 + 查询时二次校验（防直改库）。

涉及文件：V4__metric_semantic_gaps.sql、MetricQueryEngine（Measure.filters + dimColumnExpr + change_value）、MetricController（validateMetricFilters + filterSummary 入向量）、SqlSecurityGate（白名单）、Nl2SqlService（白名单 + few-shot）、FeedbackController（GOLDEN 向量化 + bad case 回填 + 案例删除）、ChatService（空结果诊断）、MetricTab.vue（口径筛选器编辑器）。

> AI生成
