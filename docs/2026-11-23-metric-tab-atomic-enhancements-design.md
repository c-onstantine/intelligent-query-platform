# 原子指标建模体验增强 — 设计说明

日期：2026-11-23
范围：指标管理页（MetricTab）原子指标表单 + 语义层 SQL 生成

> ⚠️ 本文为历史设计：原子指标表单随后被统一指标模型（SIMPLE / RATIO / DERIVED）取代，现行表单与语义见 [统一指标重构设计](2026-11-23-metric-module-semantic-layer-redesign.md) 与 [指标配置教程](2026-12-01-metric-config-guide.md)。其中 NONE 聚合与列名下拉等改进已并入现行实现。

## 背景

用户在指标管理页创建原子指标时遇到 4 个体验问题：

1. 聚合函数必须六选一（SUM/COUNT/COUNT_DISTINCT/AVG/MAX/MIN），无法表达"不聚合、原样展示指标数据"
2. 数据源/表下拉不可搜索，数据源和表多时难以定位
3. 统计字段需要手工输入列名，无法根据所选表级联选择
4. "维度ID"字段含义不明（考古结论：`dimension_ids` 为死字段——后端全代码零消费、设计文档零提及，仅 DDL/实体占位）；单位无提示

## 设计决策（已与用户确认）

| 决策点 | 结论 |
|--------|------|
| 可下钻维度存储格式 | **存字段名**（逗号分隔，如 `region,channel`），与派生指标 granularity 的字段名格式一致 |
| NONE 聚合 + 分组粒度冲突 | **建模时明确报错**："不聚合指标不支持配置分组粒度" |

## 改动清单

### 后端

1. `MetricController.insertAtomic`：聚合函数校验正则增加 `NONE`
2. `SemanticSqlBuilder`：
   - `aggExpr` 增加 `NONE` 分支 → 直接返回列名（`SELECT "col" AS metric_value ...`，无聚合、无 GROUP BY）
   - `buildAtomicSql`：`aggFunction == NONE` 且 `granularity` 非空 → 抛 `BizException`

### 前端（MetricTab.vue，仅原子指标表单）

1. 数据源/表下拉增加 `filterable`（本地过滤）
2. 表选择变化 → 调 `GET /api/v1/tables/{id}` 拉字段列表（API/前端封装均已存在）
3. 统计字段：`el-input` → `el-select`（filterable），按角色排序（度量 > 时间 > 维度 > ID），显示字段名+业务名+角色 tag
4. 聚合函数选项增加 `NONE（不聚合）`
5. "维度ID" → "可下钻维度"：multiple `el-select`，候选为当前表 DIMENSION/TIME 角色字段，存字段名；表单说明："声明该指标支持按哪些维度分组查看，供派生建模与智能问数参考"
6. 单位：placeholder 增加示例（元 / 人 / 次 / % / 单）

### 语义说明

- NONE 聚合：适合"原样取列值"场景（如状态、明细清单）；不参与聚合时多行返回属正常行为，不适合直接被复合表达式以标量子查询引用（会因多行报错，属 SQL 语义自然约束，无需额外拦截）
- 可下钻维度：当前不参与 SQL 生成，是建模元信息（声明指标支持的下钻分组维度），为后续问数路由/派生建模提供依据

## 验证

- 后端：`mvn compile`；NONE 指标经"预览SQL"接口验证生成 SQL 正确；NONE+粒度组合在派生指标创建时报错
- 前端：`npm run build`；手工验证下拉搜索、级联、多选维度

> AI生成
