# 指标管理配置与使用教程

> 适用版本：intelligent-query-platform V3+（统一指标模型 SIMPLE / RATIO / DERIVED）
> 相关代码：`iqp-backend/src/main/java/com/iqp/semantic/`（controller / service / entity / mapper / support 分层，后端）、`iqp-frontend/src/views/data/MetricTab.vue`（前端）
> 更新记录：2026-12-02 修正 sys_user 举例与物理表对齐（删除虚构字段 login_days/dept_id/last_login）；补充「从表生成模型」的自动推断规则与人工确认要求；**RATIO 对齐 dbt ratio 语义：分子分母改为引用指标（而非模型度量），口径筛选拆分为分子/分母两侧独立配置（存量旧版 RATIO 数据自动兼容）；「活跃用户占比」可直接用 RATIO 配置，不再必须绕道 DERIVED**；**输出列别名改用业务名（中文）而非英文指标名**（维度用维度业务名，安全校验+重名回退）；修复根表 FROM 缺别名 t0 导致的 bad SQL grammar；SQL 预览不再强制 LIMIT 10**；

---

## 1. 指标管理是什么

指标管理是平台**语义层的核心配置入口**，位于管理后台 → 数据管理 → 语义建模 → 指标管理。

平台问数链路有两条通道：

| 通道 | 触发条件 | SQL 来源 | 准确率 |
|------|---------|---------|--------|
| **语义层通道（SEMANTIC）** | 用户问句命中已配置的指标 | `MetricQueryEngine` 按指标定义**确定性生成** | 高（口径固定，LLM 不参与计算） |
| 自由 NL2SQL 通道 | 未命中指标（长尾问题） | LLM 生成 + AST 校验 | 依赖召回与模型 |

你在指标管理里配置的每一个指标，都会被**向量化存入 embedding 库**（`ref_type=METRIC`）。用户提问时，系统先按语义召回 Top-10 候选指标，由 LLM-1 判定是否命中。命中即走语义层通道，SQL 完全由引擎按配置拼装——**指标配置得越规范，问数口径就越准**。

### 问数完整链路

```
用户提问
  → ① 术语同义词扩展
  → ② 指标向量召回（pgvector Top-10）
  → ③ LLM-1 决策：matched_metric + 时间范围 + 维度 + 过滤器
  → ④ 语义层通道：MetricQueryEngine.build() → 确定性 SQL
     （失败/无命中 → 降级 NL2SQL 兜底）
  → ⑤ SecurityQueryExecutor 执行（行权限 + 列脱敏 + query_log）
  → ⑥ LLM-2 总结 + 图表推荐
```

---

## 2. 前置条件

配置指标前，必须先完成以下准备：

1. **数据源已创建**：在「数据管理 → 数据接入」中创建数据源并通过连通性测试
2. **表结构已同步**：在「数据管理 → 表结构」中同步目标表
3. **语义模型已配置**：在「数据管理 → 语义建模 → 语义模型」中为表创建语义模型，定义好**度量**（measures）和**维度**（dimensions）

> 指标依赖语义模型——SIMPLE 类型必须选择一个语义模型（度量和维度选项来自该模型的定义）；RATIO 类型引用已创建的指标（间接依赖语义模型）。没有语义模型就无法创建指标。

---

## 3. 度量与维度：语义模型的核心概念

> 度量（Measure）和维度（Dimension）是语义模型的两大构件。度量回答"**算多少**"，维度回答"**按什么拆**"。理解这两个概念，是配置指标的前提。

### 3.1 一句话区分

| 概念 | 回答的问题 | SQL 中的角色 | 举例 |
|------|-----------|------------|------|
| **度量** | "算多少" | 被聚合的列 + 聚合函数 → SELECT 中的数值 | `SUM(amount)` = 总销售额 |
| **维度** | "按什么拆" | 分组/过滤的列 → GROUP BY / WHERE 中的分组键 | `GROUP BY region` = 按地区拆 |

### 3.2 生活化例子：超市收银台

想象你在分析超市的收银数据。每一笔交易（行）记录包含：商品、金额、地区、时间。

| 维度（拆分的轴） | 度量（被聚合的值） |
|:--------------|:-----------------|
| 按地区拆 → 看每个地区卖了多少钱 | 总销售额 = SUM(金额) |
| 按时间拆 → 看每天卖了多少 | 订单数 = COUNT(订单号) |
| 按商品拆 → 看每个商品卖了多少件 | 总销量 = SUM(件数) |
| 按地区+时间拆 → 看每个地区每天卖多少 | 客单价 = AVG(金额) |

> **维度是"横轴"，度量是"纵轴"。** 维度决定了数据怎么分组，度量决定了每个组里算什么数。

### 3.3 代码中的实际定义

在「语义模型」页面为一张表配置好度量和维度后，它们被存储为两条记录：

**度量（Measure）**——定义"对哪列做什么聚合"：

| 字段 | 含义 | 示例 |
|------|------|------|
| `name` | 度量名（模型内唯一） | `total_amount` |
| `label` | 业务名 | 总销售额 |
| `agg` | 聚合函数 | `SUM` |
| `columnName` | 被聚合的列 | `amount` |
| `unit` | 单位 | 元 |

**维度（Dimension）**——定义"按哪列分组/过滤"：

| 字段 | 含义 | 示例 |
|------|------|------|
| `name` | 维度名（模型内唯一） | `region` |
| `label` | 业务名 | 地区 |
| `columnName` | 对应的列 | `region` |
| `dimType` | 类型：`CATEGORICAL`（普通）/ `TIME`（时间） | `CATEGORICAL` |
| `enumDict` | 枚举字典（值翻译，可选） | `[{"value":"01","label":"华东"}]` |

> **度量可以有多个**（一个表可以定义 SUM、COUNT、AVG 等多个度量），**维度也可以有多个**（一个表可以按地区、时间、品类等多个维度拆分）。指标配置时从这些已定义的度量/维度中选取。

### 3.4 从表生成模型时的自动推断

在「语义模型」页点「从表生成模型」时，系统会按**列名 + 数据类型**给出一版草稿，规则如下：

| 列的特征 | 推断为 | 说明 |
|---------|-------|------|
| 主键列，或列名是 `id` | 主键（ID） | 同时作为主实体 join key 候选 |
| 日期/时间类型 | 时间维度（TIME） | 自动设为默认时间维度 |
| `status` / `state` / `type` / `flag` / `deleted` / `is_xxx` / `*_status` 等状态语义的数值列 | 维度 | 数值类型不等于被聚合的值，这类列是分组/过滤的轴 |
| 其余数值列 | 度量 | 按列名推断默认聚合 |
| 文本类列 | 维度 | |

默认聚合函数的推断：

| 列名特征 | 默认聚合 |
|---------|---------|
| `id` / `*_id` / `*_cnt` / `count` | COUNT（统计实体个数，而不是把 ID 加起来） |
| `distinct_*` / `unique_*` / `*_distinct` | COUNT_DISTINCT |
| `*_rate` / `*_ratio` / `*_percent` / `avg` / `score` / `price` | AVG |
| `max_*` / `min_*` | MAX / MIN |
| `amount` / `amt` / `gmv` / `cost` / `qty` / `quantity` / `num` / `total` 等 | SUM |
| **其它（判断不出来）** | **留空**，必须人工确认后才能保存 |

> **草稿只是起点**：自动推断只认列名和类型，不认业务语义。`password`、`nickname` 这类没有分析价值的列会被判成维度，直接删掉即可；推断不出的聚合会留空，保存时会提示「度量 xxx 未选择聚合函数」。
>
> **界面上的聚合下拉是中文**：求和、计数、去重计数、平均、最大、最小、不聚合，分别对应 `SUM`、`COUNT`、`COUNT_DISTINCT`、`AVG`、`MAX`、`MIN`、`NONE`，存储值仍是英文枚举。
>
> **以人工配置为准**：「表结构」页字段的「角色」列是权威配置，自动推断只用于新同步的字段，不会覆盖人工改过的角色。

### 3.5 完整示例：销售表

假设有一张 `sales_order` 表，已配置语义模型「销售订单 (sales_order)」：

**已定义的度量：**

| 度量名 | 业务名 | 聚合 | 统计列 | 单位 |
|--------|--------|------|--------|------|
| `total_amount` | 总销售额 | SUM | amount | 元 |
| `order_count` | 订单数 | COUNT | id | 单 |
| `avg_amount` | 客单价 | AVG | amount | 元 |
| `customer_count` | 客户数 | COUNT_DISTINCT | customer_id | 人 |

**已定义的维度：**

| 维度名 | 业务名 | 列名 | 类型 | 枚举字典 |
|--------|--------|------|------|---------|
| `region` | 地区 | region | CATEGORICAL | `[{"value":"01","label":"华东"},{"value":"02","label":"华北"}]` |
| `order_date` | 下单日期 | order_date | TIME | — |
| `category` | 品类 | category | CATEGORICAL | — |

**用户问句 → 引擎生成的 SQL：**

用户问"各地区总销售额是多少"，LLM-1 抽取到度量 `total_amount` + 维度 `region`，引擎生成：

```sql
SELECT
  CASE region WHEN '01' THEN '华东' WHEN '02' THEN '华北' ELSE region END AS region,
  SUM(so.amount) AS total_amount
FROM sales_order so
GROUP BY region
ORDER BY total_amount DESC
```

用户问"今年华东地区的订单数"，引擎生成：

```sql
SELECT
  COUNT(so.id) AS order_count
FROM sales_order so
WHERE region = ? AND order_date >= ? AND order_date < ?
-- 参数：['01', '2026-01-01', '2027-01-01')
```

> **维度在 SQL 中的三种用法**：
> 1. **GROUP BY**：分组维度 → 每个维度值输出一行（如"按地区拆"）
> 2. **WHERE**：过滤维度 → 限定范围（如"只看华东"）
> 3. **CASE WHEN 翻译**：维度配了枚举字典 → 原始值翻译为业务标签（如 `01` → `华东`）

### 3.6 度量 vs 维度的常见混淆

| 混淆场景 | 正解 |
|---------|------|
| "金额"是度量还是维度？ | **度量**——金额是被聚合的值（SUM/AVG），不是分组键 |
| "地区"是度量还是维度？ | **维度**——地区是分组/过滤的轴，不是被聚合的值 |
| "COUNT(1)"需要指定列吗？ | 需要——度量定义时选一列做统计字段，COUNT 对该列计数 |
| 同一列能既是度量又是维度吗？ | 可以——如 `amount` 可定义为 SUM 度量（总销售额），也可定义为维度（按金额区间拆），但通常不这么做 |
| 时间字段是维度吗？ | **是**——时间字段标记为 `TIME` 类型维度，用于时间范围过滤和按时间分组 |

---

## 4. 三种指标类型

平台采用统一指标模型，三种类型覆盖从简单到复杂的全部场景：

| 类型 | 英文 | 一句话 | 需要语义模型 | 需要度量 | 支持口径筛选 |
|------|------|--------|:-----------:|:-------:|:-----------:|
| **单度量** | SIMPLE | 一个聚合度量，如 SUM(amount) | 是 | 1 个 | 是 |
| **比率** | RATIO | 分子指标 / 分母指标，如 活跃用户 / 总用户 | 否（引用指标） | 否（引用指标） | 分子/分母各自独立 |
| **表达式** | DERIVED | 用方括号引用其它指标做四则运算 | 否 | 否（引用其它指标） | 否 |

### 4.1 SIMPLE（单度量）——最基础的可查询口径

**含义**：对一个度量字段做一次聚合（SUM / COUNT / AVG / MAX / MIN / COUNT_DISTINCT），是用户最常问的"总量""均值"类问题。

**配置步骤**：

1. 类型选「单度量」
2. 填写指标名（英文，同一数据源内唯一）和业务名称（中文，参与向量召回）
3. 选择语义模型（下拉来自已创建的语义模型）
4. 选择度量（下拉来自该模型的 measures 定义）
5. 可选：配置口径筛选器（固化过滤条件）
6. 保存

**以 `sys_user` 表为例**：

`sys_user` 是 IQP 系统的用户表，实际字段如下（与 `SysUser.java` 实体类、V1 建表 + V9 迁移完全对应）：

| 字段名 | 类型 | 说明 |
|--------|------|------|
| id | BIGSERIAL | 自增主键 |
| username | VARCHAR(64) | 登录用户名（唯一） |
| password | VARCHAR(128) | 加密密码 |
| nickname | VARCHAR(64) | 显示昵称 |
| email | VARCHAR(128) | 邮箱 |
| status | SMALLINT | 账户状态：1=启用，0=禁用 |
| deleted | SMALLINT | 逻辑删除标记：0=未删除 |
| department | VARCHAR(128) | 所属部门 |
| created_at | TIMESTAMP | 注册时间 |
| updated_at | TIMESTAMP | 最后更新时间 |

假设语义模型「用户表 (sys_user)」已定义好以下度量和维度：

**已定义的度量：**

| 度量名 | 业务名 | 聚合函数 | 对应列 | 单位 |
|--------|--------|---------|--------|------|
| user_count | 用户总数 | COUNT | id | 人 |
| active_count | 启用用户数 | COUNT | id | 人 |
| email_count | 有邮箱用户数 | COUNT | email | 人 |

**已定义的维度：**

| 维度名 | 业务名 | 对应列 | 类型 | 枚举字典 |
|--------|--------|--------|------|---------|
| status | 账户状态 | status | CATEGORICAL | [{"value":"1","label":"启用"},{"value":"0","label":"禁用"}] |
| department | 部门 | department | CATEGORICAL | — |
| created_at | 注册时间 | created_at | TIME | — |

**示例 1：用户总数**

```
类型：单度量 (SIMPLE)
指标名：total_users
业务名称：用户总数
描述：系统中的用户总数
语义模型：用户表 (sys_user)
度量：user_count
```

生成的 SQL（预览可见）：

```sql
SELECT COUNT(su.id) AS "用户总数"
FROM sys_user su
```

**示例 2：启用用户数（带口径筛选）**

```
类型：单度量 (SIMPLE)
指标名：active_users
业务名称：活跃用户数
描述：状态为启用的用户总数
语义模型：用户表 (sys_user)
度量：user_count
口径筛选器：status = 1
```

生成的 SQL（口径筛选编译为条件聚合）：

```sql
SELECT COUNT(CASE WHEN su.status = ? THEN su.id END) AS "活跃用户数"
FROM sys_user su
-- 参数：[1]
```

> **口径筛选器的作用**：把"活跃用户"这类带过滤条件的口径固化进指标定义。用户问"活跃用户数有多少"时自动带上 `status = 1`，不需要每次都问。查询时的过滤器（用户在对话中指定的条件）则编译为 WHERE 子句，与口径筛选分离。

---

### 4.2 RATIO（比率）——两个指标相除（dbt ratio 语义）

**含义**：分子指标 / 分母指标，用于计算占比、率、比值。分子分母**引用的是已创建的指标**（通常是 SIMPLE），而非模型裸度量，因此分子分母可以各自带不同口径。系统自动用 `NULLIF(分母, 0)` 保护，分母为 0 时返回空而非报错。

**配置步骤**：

1. 类型选「比率」
2. 填写指标名和业务名称
3. 选择分子指标、分母指标（下拉来自已创建的指标，不能相同；可来自不同模型，但须同一数据源）
4. 可选：分别为分子、分母配置口径筛选器（追加在该指标自身口径之上）
5. 保存

> **口径筛选拆分到两侧**：分子筛选只作用于分子，分母筛选只作用于分母——这正是 RATIO 与 DERIVED 的分工：RATIO 管「两个指标相除且各自口径可控」，DERIVED 管「任意四则运算组合」。
>
> **分子分母指标自身已固化的口径自动生效**：如分子选「活跃用户数」（自身口径 status=1），无需重复配置。
>
> **限制**：分子/分母口径筛选仅支持引用**单度量（SIMPLE）指标**；若引用了比率/表达式指标，需改用 DERIVED。

**以 `sys_user` 表为例**：

先创建好两个 SIMPLE 指标：`total_users`（用户总数 = COUNT(id)）和 `email_users`（有邮箱用户数 = COUNT(email)）。

**示例 3：技术部邮箱覆盖率**

```
类型：比率 (RATIO)
指标名：tech_email_rate
业务名称：技术部邮箱覆盖率
描述：技术部中拥有邮箱的用户占比
分子指标：email_users
分母指标：total_users
分子口径筛选器：department = '技术部'
分母口径筛选器：department = '技术部'
```

生成的 SQL（两侧筛选各自编译为条件聚合）：

```sql
SELECT
  COUNT(CASE WHEN su.department = ? THEN su.email END)        -- 分子：技术部有邮箱的用户数
  /
  NULLIF(COUNT(CASE WHEN su.department = ? THEN su.id END), 0) -- 分母：技术部全部用户数
  AS "技术部邮箱覆盖率"
FROM sys_user su
-- 参数：['技术部', '技术部']
```

**示例 4：技术部和市场部邮箱覆盖率（多条件筛选）**

```
类型：比率 (RATIO)
指标名：dept_email_rate
业务名称：技术部市场部邮箱覆盖率
分子指标：email_users
分母指标：total_users
分子口径筛选器：department IN ('技术部', '市场部')
分母口径筛选器：department IN ('技术部', '市场部')
```

> **为什么分子分母要选不同指标**：分子 `email_users` 统计 email 列（COUNT 自动忽略 NULL），分母 `total_users` 统计 id 列（主键非空，统计全量）。同一组筛选下两个指标天然产生不同数值——这就是比率的分子分母差异来源。
>
> **度量本身没有内置筛选**：语义模型中的度量只是聚合定义（`agg` + `columnName`），口径一律配置在指标层（指标自身口径 + RATIO 侧筛选叠加）。

---

### 4.3 DERIVED（表达式）——引用其它指标做四则运算

**含义**：用方括号 `[指标名]` 引用已创建的其他指标，通过 `+ - * / ( )` 组合出更复杂的指标。可以递归引用（DERIVED 引用 DERIVED），引擎自动做环检测。
>
> **典型用途**：两个指标直接相除（RATIO 覆盖）；需要更复杂的四则运算（如乘 100、加减组合）时用 DERIVED，见示例 5/6。

**配置步骤**：

1. 类型选「表达式」
2. 填写指标名和业务名称
3. 填写表达式，用方括号引用其它指标名
4. 可用「插入引用」下拉快速插入
5. 保存（系统自动校验引用指标存在且启用，检测循环引用）

**以 `sys_user` 表为例**：

**示例 5：活跃用户占比（百分比）——分子分母带不同口径的典型场景**

想算「活跃用户占总用户的占比」。因为分子（活跃用户）带 `status = 1` 口径、分母（全部用户）不带，两个口径不同——RATIO 的分子分母各自引用带口径的指标即可直接表达：

第 1 步：语义模型上定义度量（「语义模型」页）

| 度量名 | 业务名 | 聚合 | 统计列 |
|--------|--------|------|--------|
| `user_count` | 用户总数 | COUNT | id |

> 度量只有「聚合 + 列」两个要素，**没有内置筛选**。「活跃」的口径不在度量里，在下面的指标层。

第 2 步：创建两个 SIMPLE 指标（「指标管理」页）——同一份度量定义，叠上不同口径变成两个业务指标：

```
类型：单度量 (SIMPLE)
指标名：active_users
业务名称：活跃用户数
描述：状态为启用的用户总数（口径：status=1）
语义模型：用户表 (sys_user)
度量：user_count
口径筛选器：status = 1
```

```
类型：单度量 (SIMPLE)
指标名：total_users
业务名称：用户总数
描述：系统全部用户总数（无筛选）
语义模型：用户表 (sys_user)
度量：user_count
```

第 3 步：创建 RATIO 指标组合（分子分母各自带自己的口径）：

```
类型：比率 (RATIO)
指标名：active_user_ratio
业务名称：活跃用户占比
描述：活跃用户数占总用户数的百分比
分子指标：active_users
分母指标：total_users
```

生成的 SQL（分子指标自带 status=1 口径，分母无筛选，内联到主查询）：

```sql
SELECT
  COUNT(CASE WHEN su.status = ? THEN su.id END)   -- 分子：活跃用户
  / NULLIF(COUNT(su.id), 0)                        -- 分母：全部用户
  AS "活跃用户占比"
FROM sys_user su
-- 参数：[1]
```

> 也可以用 DERIVED（`[active_users] / [total_users] * 100`）实现同样效果，还支持乘 100 之类的任意四则运算；RATIO 适用于不需要额外运算的纯比率场景。

**示例 6：邮箱覆盖率（指标组合）**

先创建两个基础指标：
- `total_users`（SIMPLE）：用户总数 = COUNT(id)
- `email_users`（SIMPLE）：有邮箱的用户数 = COUNT(email)（COUNT 自动忽略 NULL，无需口径筛选）

然后：

```
类型：表达式 (DERIVED)
指标名：email_coverage_rate
业务名称：邮箱覆盖率
描述：有邮箱的用户数占总用户数的百分比
表达式：[email_users] / [total_users] * 100
```

生成的 SQL（引擎递归解析引用，展开为子查询后计算）：

```sql
SELECT
  (
    (SELECT COUNT(su_inner.email) FROM sys_user su_inner)
    /
    NULLIF((SELECT COUNT(su_den.id) FROM sys_user su_den), 0)
  ) AS "邮箱覆盖率"
```

> **DERIVED 不支持口径筛选**：过滤条件应配置在底层 SIMPLE/RATIO 指标上。DERIVED 的口径由它引用的底层指标决定。

---

## 5. 表单字段说明

| 字段 | 必填 | 说明 |
|------|:----:|------|
| **类型** | 是 | 单度量 / 比率 / 表达式，创建后不可修改 |
| **指标名** | 是 | 英文，同一数据源内唯一，仅字母数字下划线 |
| **业务名称** | 是 | 中文，参与向量召回，用用户嘴里的叫法 |
| **描述** | 否 | 拼入向量文本，写清口径能显著提升召回准确率 |
| **语义模型** | SIMPLE 必填 | 下拉来自已创建的语义模型 |
| **度量** | SIMPLE 必填 | 下拉来自所选模型的 measures |
| **分子指标** | RATIO 必填 | 下拉来自已创建的指标（通常是单度量指标），口径筛选作用于分子 |
| **分母指标** | RATIO 必填 | 下拉来自已创建的指标，不能与分子相同；口径筛选作用于分母 |
| **分子口径筛选器** | 否 | RATIO 可配，追加在分子指标口径之上，只作用于分子 |
| **分母口径筛选器** | 否 | RATIO 可配，追加在分母指标口径之上，只作用于分母 |
| **口径筛选器** | 否 | SIMPLE 可配。固化过滤条件，查询时自动生效，只作用于本指标 |
| **表达式** | DERIVED 必填 | 用 `[指标名]` 引用，四则运算 + 括号 |
| **负责人** | 否 | 标注指标归属人 |
| **标签** | 否 | 逗号分隔的标签文本，拼入向量描述提升召回 |
| **启用** | 否 | 创建后默认启用，可随时停用/启用 |

### 标签的作用

标签字段（如 `账户,用户,活跃`）会拼入指标的向量化文本：

```
[METRIC] tech_email_rate（技术部邮箱覆盖率），技术部中拥有邮箱的用户占比 = email_count / user_count（口径筛选:department = '技术部'），邮箱,覆盖率,技术部
```

当用户问"活跃用户相关的指标有哪些"时，标签中的"活跃""用户"能提高向量相似度召回命中率。**建议给每个指标加 2-3 个业务标签**。

### 口径筛选器详解

#### 什么是"口径"

"口径"是数据分析中的常用术语，指**统计的范围和条件**。同一个指标名，不同的口径会算出不同的结果。

举例：问"活跃用户数"——

| 口径 | 条件 | 结果 |
|------|------|------|
| 口径 A：注册用户 | 无过滤 | 10000 人 |
| 口径 B：近 30 天注册的用户 | `created_at >= 近30天` | 3200 人 |
| 口径 C：启用的用户 | `status = 1` | 8500 人 |

三个都叫"活跃用户数"，但口径不同、结果不同。如果不固化口径，每次问数都可能算出不同的数——这就是口径不统一的问题。

#### 口径筛选器做什么

口径筛选器把**固定的过滤条件固化进指标定义**，使得：

1. **用户问"活跃用户数"时自动带上条件**，不需要每次都问"活跃的定义是什么"
2. **同类指标口径统一**，不会出现"张三算的活跃用户"和"李四算的活跃用户"结果不同
3. **查询时用户额外指定的条件**编译为 WHERE 子句，与口径筛选（编译为 CASE WHEN 条件聚合）分离，互不影响

#### 编译为 CASE WHEN 条件聚合

口径筛选器不是简单加一个 WHERE，而是编译为**条件聚合**——在聚合函数内部用 CASE WHEN 过滤：

```
口径筛选器：status = 1
度量：user_count（COUNT, id）
```

生成的 SQL：

```sql
-- 没有口径筛选器
SELECT COUNT(su.id) AS user_count FROM sys_user su

-- 有口径筛选器 status = 1
SELECT COUNT(CASE WHEN su.status = ? THEN su.id END) AS user_count FROM sys_user su
-- 参数：[1]
```

区别：
- **没有口径筛选**：COUNT 统计全表所有行
- **有口径筛选**：COUNT 只统计 `status = 1` 的行，其余行 CASE WHEN 返回 NULL 被 COUNT 跳过

#### 与查询时过滤器的区别

| | 口径筛选器 | 查询时过滤器 |
|--|-----------|------------|
| **配置位置** | 指标定义中（固化） | 用户问句中（运行时） |
| **SQL 编译** | `AGG(CASE WHEN cond THEN col END)` | `WHERE cond` |
| **作用范围** | 只作用于本指标 | 作用于整条查询 |
| **变更频率** | 极少改（口径定义） | 每次问数可变 |
| **举例** | "退款GMV" = status=refunded 的 GMV | "只看华东地区" = region=华东 |

> **两者叠加**：口径筛选器（CASE WHEN）和查询过滤器（WHERE）可以同时存在，互不干扰。例如指标"退款GMV"（口径 status=refunded），用户再问"华东的退款GMV"时，SQL 同时包含 CASE WHEN status=refunded 和 WHERE region=华东。

#### 配置示例

**示例：退款GMV 指标**

```
类型：单度量 (SIMPLE)
指标名：refund_gmv
业务名称：退款GMV
描述：状态为已退款的订单总金额
语义模型：销售订单 (sales_order)
度量：total_amount（SUM, amount）
口径筛选器：status = refunded
```

用户问"退款GMV是多少"→ 自动带上 `status = refunded`，无需额外说明。

用户问"华东的退款GMV"→ 口径筛选器（CASE WHEN status=refunded）+ 查询过滤器（WHERE region=华东）同时生效。

操作符白名单：`= != >= <= > < LIKE IN`

---

## 6. 配置实战：从零创建三个指标

以下以 `sys_user` 表为例，完整演示三种类型的配置过程。

### 前置：确认语义模型已就绪

在「语义模型」页面，确认「用户表 (sys_user)」已创建，包含：
- 度量：`user_count`（COUNT, id，用户总数）、`active_count`（COUNT, id，启用用户数）、`email_count`（COUNT, email，有邮箱用户数）
- 维度：`status`（账户状态，CATEGORICAL，枚举 1=启用/0=禁用）、`department`（部门，CATEGORICAL）、`created_at`（注册时间，TIME）

### 第 1 步：创建 SIMPLE 指标——用户总数

1. 进入「指标管理」→ 点「+ 新增指标」
2. 类型选「单度量」
3. 填写：

```
指标名：total_users
业务名称：用户总数
描述：系统中的用户总数
语义模型：用户表 (sys_user)
度量：user_count
标签：用户,总量,系统
```

4. 点「保存」→ 列表中出现该指标
5. 点「SQL预览」验证生成的 SQL

### 第 2 步：创建 RATIO 指标——技术部邮箱覆盖率

先创建两个 SIMPLE 指标：`email_users`（有邮箱用户数 = COUNT(email)）和 `total_users`（用户总数 = COUNT(id)）。

1. 点「+ 新增指标」
2. 类型选「比率」
3. 填写：

```
指标名：tech_email_rate
业务名称：技术部邮箱覆盖率
描述：技术部中拥有邮箱的用户占比
分子指标：email_users
分母指标：total_users
分子口径筛选器：department = '技术部'
分母口径筛选器：department = '技术部'
标签：邮箱,覆盖率,技术部
```

4. 点「保存」→ 点「SQL预览」验证

> 分子筛选只作用于分子（技术部有邮箱的用户数），分母筛选只作用于分母（技术部全部用户数），两者相除即覆盖率。

### 第 3 步：创建 DERIVED 指标——活跃用户占比（乘 100 变体）

1. 点「+ 新增指标」
2. 类型选「表达式」
3. 填写：

```
指标名：active_user_ratio
业务名称：活跃用户占比
描述：活跃用户数占总用户数的百分比
表达式：[active_users] / [total_users] * 100
标签：活跃,占比,百分比
```

> 注意：表达式中引用的 `[active_users]` 和 `[total_users]` 需先创建为 SIMPLE 指标。如果还没创建，系统会报错"表达式引用的指标不存在"。
>
> 不带 `* 100` 的纯比率也可以直接用 RATIO（分子 `active_users`、分母 `total_users`）配置，两种方式等价。

4. 点「保存」→ 点「SQL预览」验证

### 第 4 步：验证问数命中

在对话端选择同一数据源，提问：
- "用户总数是多少" → 命中 `total_users`（SIMPLE）
- "技术部邮箱覆盖率是多少" → 命中 `tech_email_rate`（RATIO）
- "活跃用户占比多少" → 命中 `active_user_ratio`（DERIVED）

命中后走语义层通道，SQL 完全由引擎按指标定义确定性生成，LLM 不参与计算。

---

## 7. 引擎如何把指标翻译成 SQL

`MetricQueryEngine.build()` 是唯一的 SQL 生成出口，规则全部确定性：

| 类型 | SQL 生成规则 |
|------|------------|
| **SIMPLE** | `SELECT agg(col) FROM table [WHERE 查询过滤器]`，口径筛选编译为 `AGG(CASE WHEN cond THEN col END)`；输出列别名用指标业务名（中文） |
| **RATIO** | `SELECT 分子指标 / NULLIF(分母指标, 0) FROM table`，分子/分母各自展开为引用指标的 SQL 片段，侧口径筛选编译为各自一份 `AGG(CASE WHEN cond THEN col END)`；输出列别名用指标业务名 |
| **DERIVED** | 递归解析表达式树，每个 `[指标名]` 展开为对应指标的 SQL 片段，四则运算拼接；输出列别名用指标业务名 |

**安全约束**：
- 所有标识符只允许 `[a-zA-Z_][a-zA-Z0-9_]*`（防注入）
- 字面量全部参数化（`?` 占位）
- 口径筛选操作符白名单：`= != >= <= > < LIKE IN`
- RATIO 侧口径筛选仅支持引用单度量（SIMPLE）指标
- DERIVED 表达式自动环检测，防止循环引用
- 停用/删除前检查是否被 DERIVED / RATIO 引用

---

## 8. 最佳实践

### 8.1 命名与描述

1. **指标名**用稳定的英文蛇形命名（`tech_email_rate`），**业务名称**用用户嘴里的叫法（「技术部邮箱覆盖率」）
2. **描述写口径差异点**：多个近似指标并存时，把差异写进 description，提升召回精度
3. **标签加 2-3 个业务关键词**，提高向量召回命中率

### 8.2 配置顺序

推荐落地顺序：**数据源 → 表同步 → 语义模型 → SIMPLE 指标 → RATIO 指标 → DERIVED 指标**

- DERIVED 依赖 SIMPLE/RATIO，必须先建底层指标
- 每步用「SQL预览」即时验证

### 8.3 口径治理

1. 同一口径只建一个指标，时间/范围变化通过查询时参数（维度、过滤器、时间范围）表达
2. 口径筛选器用于"固化"口径（如"退款GMV"= status=refunded 的 GMV），不要把所有过滤都塞进指标
3. 修改描述想生效需要重新保存指标（触发重新向量化）

### 8.4 引用保护

1. DERIVED 引用的指标被停用时，该 DERIVED 也会无法查询
2. 停用/删除指标前，系统会检查是否被 DERIVED 引用，有引用则拒绝操作
3. 编辑时类型不可修改（创建后锁死）

---

## 9. 常见问题

| 现象 | 原因与处理 |
|------|-----------|
| 保存时报"指标类型不能为空" | 前后端字段名不匹配（已修复）。确保前端版本与后端一致 |
| 保存时报"该数据源下指标名已存在" | 指标名在同一数据源内唯一，换一个名字或删除同数据源下的同名指标 |
| RATIO 保存时报"分子分母不能相同" | 分子和分母选了同一个指标，需选不同的 |
| DERIVED 保存时报"表达式引用的指标不存在" | 先创建被引用的 SIMPLE/RATIO 指标 |
| DERIVED 保存时报"指标循环引用" | A 引用 B，B 又引用 A，需打破循环 |
| 保存时报"DERIVED 指标不支持口径筛选" | 口径筛选只支持 SIMPLE/RATIO，在底层指标上配置 |
| 想算「活跃用户占比」却不知怎么配 | 先用语义模型定义 `user_count`（COUNT, id）→ 建 `active_users`（SIMPLE + 口径 status=1）和 `total_users`（SIMPLE 无筛选）→ 建 RATIO（分子 `active_users`、分母 `total_users`）即可；需要乘 100 等运算时用 DERIVED，详见 4.3 示例 5 |
| RATIO 保存时报"RATIO 引用的指标已停用" | 分子/分母引用的指标被停用了，先启用被引用指标 |
| RATIO 侧口径筛选报"不是单度量指标" | 侧口径筛选仅支持引用 SIMPLE 指标；引用了比率/表达式指标时改用 DERIVED |
| 预览 SQL 为空或报错 | 检查语义模型是否存在、度量/维度名是否匹配 |
| 问数不命中指标 | 业务名称/描述与问法差异过大，改写描述使其贴近用户问法，重新保存刷新向量 |
| 编辑时类型不可选 | 类型创建后锁定，如需改类型需删除重建 |

---

## 10. API 参考

```
# 列表
GET    /api/v1/metrics?metricType=SIMPLE&keyword=用户

# 详情
GET    /api/v1/metrics/{id}

# 创建
POST   /api/v1/metrics
Body: {
  "name": "total_users",
  "label": "用户总数",
  "metricType": "SIMPLE",
  "modelId": 1,
  "measureName": "user_count",
  "tags": "用户,总量",
  "enabled": 1
}

# 更新
PUT    /api/v1/metrics/{id}

# 删除
DELETE /api/v1/metrics/{id}

# SQL 预览（不执行）
POST   /api/v1/metrics/{id}/preview
```

前端封装见 `iqp-frontend/src/api/index.js`（`listMetrics / getMetric / createMetric / updateMetric / deleteMetric / previewMetric`）。

> AI生成
