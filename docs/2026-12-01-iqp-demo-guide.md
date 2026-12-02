# IQP 测试库使用指南：从导入到问数全流程

> 适用版本：intelligent-query-platform V3+
> 测试库：电商销售分析场景（12 张表，约 10 万行数据）
> SQL 文件：`docs/iqp_demo_data.sql`

---

## 目录

1. [准备工作](#1-准备工作)
2. [创建测试数据库并导入数据](#2-创建测试数据库并导入数据)
3. [配置数据源](#3-配置数据源)
4. [同步表结构](#4-同步表结构)
5. [配置语义模型：度量与维度](#5-配置语义模型度量与维度)
6. [定义指标：SIMPLE / RATIO / DERIVED](#6-定义指标simple--ratio--derived)
7. [问数验证：覆盖全部场景](#7-问数验证覆盖全部场景)
8. [常见问题排查](#8-常见问题排查)

---

## 1. 准备工作

### 1.1 确认环境

- IQP 平台已部署并可访问（默认 `http://localhost:5173` 或实际部署地址）
- 有一个可用的 PostgreSQL 实例（IQP 元数据库之外，**单独**的 PG 实例或同实例不同库均可）
- PostgreSQL 客户端工具（psql / pgAdmin / DBeaver 任一即可）

### 1.2 获取 SQL 文件

SQL 文件位于项目 `docs/iqp_demo_data.sql`，包含：
- 12 张表的 DDL（建表语句）
- 使用 `generate_series` + `random()` 生成的模拟数据
- 索引语句
- 数据量约：客户 5000、商品 200、订单 20000、订单明细 60000、支付记录 17000、发货记录 13000、评价 10000、库存 2000、退款 2000

---

## 2. 创建测试数据库并导入数据

### 2.1 创建数据库

```sql
-- 用超级用户连接 PostgreSQL，执行：
CREATE DATABASE iqp_demo;
```

### 2.2 导入数据

**方式一：命令行 psql**

```bash
psql -U postgres -d iqp_demo -f docs/iqp_demo_data.sql
```

**方式二：pgAdmin / DBeaver**

1. 连接到 PostgreSQL 实例
2. 打开 `iqp_demo` 数据库
3. 新建查询窗口，粘贴 `docs/iqp_demo_data.sql` 全部内容
4. 执行（F5 或 ▶ 按钮）

### 2.3 验证数据导入

```sql
-- 在 iqp_demo 库中执行
SELECT 'customers' AS 表名, count(*) AS 行数 FROM customers
UNION ALL SELECT 'products', count(*) FROM products
UNION ALL SELECT 'orders', count(*) FROM orders
UNION ALL SELECT 'order_items', count(*) FROM order_items
UNION ALL SELECT 'payments', count(*) FROM payments
UNION ALL SELECT 'shipments', count(*) FROM shipments
UNION ALL SELECT 'reviews', count(*) FROM reviews
UNION ALL SELECT 'inventory', count(*) FROM inventory
UNION ALL SELECT 'refunds', count(*) FROM refunds
UNION ALL SELECT 'categories', count(*) FROM categories
UNION ALL SELECT 'warehouses', count(*) FROM warehouses
UNION ALL SELECT 'suppliers', count(*) FROM suppliers;
```

预期结果：

| 表名 | 行数（约） |
|------|-----------|
| customers | 5000 |
| products | 200 |
| orders | 20000 |
| order_items | 60000 |
| payments | 17000 |
| shipments | 13000 |
| reviews | 10000 |
| inventory | 2000 |
| refunds | 2000 |
| categories | 30 |
| warehouses | 10 |
| suppliers | 50 |

> 如果行数与预期不符，检查 SQL 是否完整执行、是否有报错。

---

## 3. 配置数据源

### 3.1 进入数据源配置页面

1. 登录 IQP 平台
2. 左侧菜单：**数据管理 → 数据接入**
3. 点击「+ 新增数据源」

### 3.2 填写数据源信息

| 字段 | 值 | 说明 |
|------|-----|------|
| 数据源名称 | `电商测试库` | 自定义名称 |
| 数据库类型 | `POSTGRES` | |
| 主机地址 | `localhost` 或实际 PG 地址 | |
| 端口 | `5432` | PG 默认端口 |
| 数据库名 | `iqp_demo` | 第 2 步创建的库 |
| 用户名 | `postgres` | PG 超级用户或只读账号 |
| 密码 | `你的PG密码` | |
| 连接池上限 | `10` | 测试够用 |

### 3.3 保存并测试

1. 点击「保存」
2. 系统自动执行连通性测试
3. 看到「连接成功」提示即可

---

## 4. 同步表结构

### 4.1 同步所有表

1. 进入 **数据管理 → 表结构**
2. 选择刚创建的数据源「电商测试库」
3. 点击「同步表结构」
4. 等待同步完成（12 张表应全部显示为「已同步」状态）

### 4.2 检查同步结果

同步后应看到以下表：

| 表名 | 说明 | 建议开启问数 |
|------|------|:----------:|
| customers | 客户信息 | 是 |
| products | 商品信息 | 是 |
| orders | 订单主表 | 是 |
| order_items | 订单明细 | 是 |
| payments | 支付记录 | 是 |
| shipments | 物流发货 | 是 |
| reviews | 商品评价 | 是 |
| inventory | 库存快照 | 是 |
| refunds | 退款记录 | 是 |
| categories | 商品分类 | 否（辅助表） |
| warehouses | 仓库信息 | 否（辅助表） |
| suppliers | 供应商 | 否（辅助表） |

> categories / warehouses / suppliers 作为关联表，不需要单独开启问数，但表结构仍需同步（用于语义模型关联）。

### 4.3 设置表业务名和描述

对每张表点击「编辑」，补充：
- **业务名**：如「订单表」「客户表」
- **描述**：如「记录客户下单信息，包含金额、状态、渠道等」
- **标签**：如 `订单,销售,交易`
- **开启问数**：勾选

---

## 5. 配置语义模型：度量与维度

> 语义模型是指标的前置条件。SIMPLE 指标直接依赖语义模型；RATIO 指标引用已创建的指标（间接依赖语义模型）。

### 5.1 订单模型（orders 表）

进入 **数据管理 → 语义建模 → 语义模型**，新建：

**模型名称**：`订单模型`
**业务名**：`订单`
**描述**：`记录客户下单信息，包含订单金额、优惠、运费、支付方式、渠道、地区、状态等`
**主实体列**：`customer_id`
**默认时间维度**：`order_date`

**度量（Measures）**：

| 度量名 | 业务名 | 聚合函数 | 统计列 | 单位 |
|--------|--------|---------|--------|------|
| `total_amount` | 总销售额 | SUM | total_amount | 元 |
| `pay_amount` | 实付金额 | SUM | pay_amount | 元 |
| `discount_amount` | 优惠总额 | SUM | discount_amount | 元 |
| `freight` | 运费总额 | SUM | freight | 元 |
| `order_count` | 订单数 | COUNT | id | 单 |
| `avg_order_value` | 客单价 | AVG | pay_amount | 元 |
| `customer_count` | 下单客户数 | COUNT_DISTINCT | customer_id | 人 |

**维度（Dimensions）**：

| 维度名 | 业务名 | 对应列 | 类型 | 枚举字典 |
|--------|--------|--------|------|---------|
| `region` | 地区 | region | CATEGORICAL | `[{"value":"华东","label":"华东"},{"value":"华北","label":"华北"},{"value":"华南","label":"华南"},{"value":"西南","label":"西南"},{"value":"华中","label":"华中"},{"value":"西北","label":"西北"},{"value":"东北","label":"东北"}]` |
| `order_date` | 下单日期 | order_date | TIME | — |
| `status` | 订单状态 | status | CATEGORICAL | `[{"value":"1","label":"待付款"},{"value":"2","label":"已付款"},{"value":"3","label":"已发货"},{"value":"4","label":"已完成"},{"value":"5","label":"已取消"},{"value":"6","label":"退款中"},{"value":"7","label":"已退款"}]` |
| `payment_method` | 支付方式 | payment_method | CATEGORICAL | `[{"value":"alipay","label":"支付宝"},{"value":"wechat","label":"微信"},{"value":"credit_card","label":"信用卡"},{"value":"bank_transfer","label":"银行转账"}]` |
| `channel` | 下单渠道 | channel | CATEGORICAL | `[{"value":"app","label":"APP"},{"value":"web","label":"网页"},{"value":"mini_program","label":"小程序"},{"value":"third_party","label":"第三方"}]` |

### 5.2 客户模型（customers 表）

**模型名称**：`客户模型`
**业务名**：`客户`
**描述**：`记录客户基本信息，包含性别、年龄、地区、城市、注册时间、VIP等级、会员积分、账户状态等`
**主实体列**：`id`
**默认时间维度**：`register_date`

**度量**：

| 度量名 | 业务名 | 聚合函数 | 统计列 | 单位 |
|--------|--------|---------|--------|------|
| `customer_count` | 客户总数 | COUNT | id | 人 |
| `active_customer_count` | 正常客户数 | COUNT | id | 人 |
| `avg_age` | 平均年龄 | AVG | age | 岁 |
| `total_points` | 会员积分总额 | SUM | member_points | 分 |

**维度**：

| 维度名 | 业务名 | 对应列 | 类型 | 枚举字典 |
|--------|--------|--------|------|---------|
| `region` | 地区 | region | CATEGORICAL | 同上 |
| `gender` | 性别 | gender | CATEGORICAL | `[{"value":"1","label":"男"},{"value":"2","label":"女"}]` |
| `vip_level` | VIP等级 | vip_level | CATEGORICAL | `[{"value":"0","label":"普通"},{"value":"1","label":"银卡"},{"value":"2","label":"金卡"},{"value":"3","label":"钻石"}]` |
| `status` | 账户状态 | status | CATEGORICAL | `[{"value":"1","label":"正常"},{"value":"0","label":"冻结"}]` |
| `register_date` | 注册日期 | register_date | TIME | — |

### 5.3 商品模型（products 表）

**模型名称**：`商品模型`
**业务名**：`商品`
**描述**：`记录商品基本信息，包含名称、分类、品牌、价格、成本、库存、上架状态等`
**主实体列**：`id`
**默认时间维度**：`create_date`

**度量**：

| 度量名 | 业务名 | 聚合函数 | 统计列 | 单位 |
|--------|--------|---------|--------|------|
| `product_count` | 商品总数 | COUNT | id | 个 |
| `on_sale_count` | 在售商品数 | COUNT | id | 个 |
| `avg_price` | 平均售价 | AVG | price | 元 |
| `total_stock` | 库存总量 | SUM | stock | 件 |

**维度**：

| 维度名 | 业务名 | 对应列 | 类型 | 枚举字典 |
|--------|--------|--------|------|---------|
| `category_id` | 商品分类 | category_id | CATEGORICAL | — |
| `brand` | 品牌 | brand | CATEGORICAL | — |
| `status` | 上架状态 | status | CATEGORICAL | `[{"value":"1","label":"在售"},{"value":"0","label":"下架"}]` |
| `create_date` | 创建日期 | create_date | TIME | — |

### 5.4 订单明细模型（order_items 表）

**模型名称**：`订单明细模型`
**业务名**：`订单明细`
**描述**：`记录订单中的每一行商品明细，包含商品、数量、成交单价、优惠、小计等`
**主实体列**：`order_id`
**默认时间维度**：无（通过关联 orders 表获取时间）

**度量**：

| 度量名 | 业务名 | 聚合函数 | 统计列 | 单位 |
|--------|--------|---------|--------|------|
| `total_sales` | 销售总额 | SUM | amount | 元 |
| `total_quantity` | 销售总量 | SUM | quantity | 件 |
| `order_item_count` | 明细行数 | COUNT | id | 行 |
| `avg_unit_price` | 平均成交单价 | AVG | unit_price | 元 |

**维度**：

| 维度名 | 业务名 | 对应列 | 类型 |
|--------|--------|--------|------|
| `product_id` | 商品ID | product_id | CATEGORICAL |

### 5.5 设置模型关联（Join）

在语义模型页面设置表间关联：

| 左模型 | 左列 | 右模型 | 右列 | Join 类型 |
|--------|------|--------|------|----------|
| 订单模型 | customer_id | 客户模型 | id | LEFT |
| 订单明细模型 | order_id | 订单模型 | id | LEFT |
| 订单明细模型 | product_id | 商品模型 | id | LEFT |
| 商品模型 | category_id | categories 表 | id | LEFT |

> 关联配置后，指标查询可以跨表 JOIN。例如「各地区的客单价」需要订单模型按 region 分组，聚合 pay_amount。

---

## 6. 定义指标：SIMPLE / RATIO / DERIVED

> 进入 **数据管理 → 语义建模 → 指标管理**
> 推荐顺序：先建 SIMPLE → 再建 RATIO → 最后建 DERIVED（DERIVED 引用前两者）

### 6.1 SIMPLE 指标（单度量）

#### 6.1.1 订单总额

```
类型：单度量 (SIMPLE)
指标名：total_sales
业务名称：订单总额
描述：全部订单的实付金额总和
语义模型：订单模型
度量：pay_amount
标签：销售额,GMV,订单,收入
```

#### 6.1.2 订单总数

```
类型：单度量 (SIMPLE)
指标名：total_orders
业务名称：订单总数
描述：全部订单数量
语义模型：订单模型
度量：order_count
标签：订单,总量,订单数
```

#### 6.1.3 已完成订单数

```
类型：单度量 (SIMPLE)
指标名：completed_orders
业务名称：已完成订单数
描述：状态为已完成的订单数量
语义模型：订单模型
度量：order_count
口径筛选器：status = 4
标签：订单,完成,有效订单
```

#### 6.1.4 退款订单数

```
类型：单度量 (SIMPLE)
指标名：refunded_orders
业务名称：退款订单数
描述：状态为已退款的订单数量
语义模型：订单模型
度量：order_count
口径筛选器：status = 7
标签：退款,售后,异常订单
```

#### 6.1.5 客户总数

```
类型：单度量 (SIMPLE)
指标名：total_customers
业务名称：客户总数
描述：平台注册客户总数
语义模型：客户模型
度量：customer_count
标签：用户,客户,总量
```

#### 6.1.6 正常客户数

```
类型：单度量 (SIMPLE)
指标名：active_customers
业务名称：正常客户数
描述：账户状态为正常的客户数量
语义模型：客户模型
度量：active_customer_count
口径筛选器：status = 1
标签：用户,客户,活跃
```

#### 6.1.7 商品总数

```
类型：单度量 (SIMPLE)
指标名：total_products
业务名称：商品总数
描述：平台商品总数
语义模型：商品模型
度量：product_count
标签：商品,SKU,总量
```

#### 6.1.8 在售商品数

```
类型：单度量 (SIMPLE)
指标名：on_sale_products
业务名称：在售商品数
描述：状态为在售的商品数量
语义模型：商品模型
度量：on_sale_count
口径筛选器：status = 1
标签：商品,在售,可用
```

#### 6.1.9 销售总量

```
类型：单度量 (SIMPLE)
指标名：total_quantity_sold
业务名称：销售总量
描述：全部订单明细的销售件数总和
语义模型：订单明细模型
度量：total_quantity
标签：销量,件数,出货量
```

每次创建后点击「SQL预览」验证生成的 SQL 是否正确。

### 6.2 RATIO 指标（比率）

> RATIO 的分子/分母引用已创建的指标（上面 6.1 的 SIMPLE 指标），不再直接选模型度量；分子/分母可各自追加口径筛选器，只作用于自己一侧。

#### 6.2.1 订单完成率

```
类型：比率 (RATIO)
指标名：order_completion_rate
业务名称：订单完成率
描述：已完成订单占总订单的百分比
分子指标：completed_orders（已完成订单数，自带口径 status=4）
分母指标：total_orders（订单总数，无筛选）
标签：完成率,订单,转化率
```

#### 6.2.2 退款率

```
类型：比率 (RATIO)
指标名：refund_rate
业务名称：退款率
描述：已退款订单占总订单的百分比
分子指标：refunded_orders（退款订单数，自带口径 status=7）
分母指标：total_orders（订单总数，无筛选）
标签：退款率,售后,异常率
```

#### 6.2.3 客户活跃率

```
类型：比率 (RATIO)
指标名：customer_active_rate
业务名称：客户活跃率
描述：账户正常的客户占总客户的百分比
分子指标：active_customers（正常客户数，自带口径 status=1）
分母指标：total_customers（客户总数，无筛选）
标签：活跃率,客户,健康度
```

#### 6.2.4 在售率

```
类型：比率 (RATIO)
指标名：product_on_sale_rate
业务名称：在售率
描述：在售商品占总商品的百分比
分子指标：on_sale_products（在售商品数，自带口径 status=1）
分母指标：total_products（商品总数，无筛选）
标签：在售率,商品,可用率
```

### 6.3 DERIVED 指标（表达式）

> DERIVED 引用前面已创建的 SIMPLE/RATIO 指标，不需要语义模型。

#### 6.3.1 客单价

```
类型：表达式 (DERIVED)
指标名：avg_order_value
业务名称：客单价
描述：总销售额除以已完成订单数
表达式：[total_sales] / [completed_orders]
标签：客单价,ARPU,均值
```

#### 6.3.2 有效订单占比

```
类型：表达式 (DERIVED)
指标名：valid_order_ratio
业务名称：有效订单占比
描述：已完成订单占全部订单的百分比
表达式：[completed_orders] / [total_sales] * 0 + [completed_orders] / ([completed_orders] + [refunded_orders] + 1) * 100
```

> 注意：上面的表达式仅做示例。更直观的方式：

```
表达式：[completed_orders] / ([completed_orders] + [refunded_orders]) * 100
```

#### 6.3.3 人均消费

```
类型：表达式 (DERIVED)
指标名：spend_per_customer
业务名称：人均消费
描述：总销售额除以客户总数
表达式：[total_sales] / [total_customers]
标签：人均,消费,ARPU
```

#### 6.3.4 退款损失率

```
类型：表达式 (DERIVED)
指标名：refund_loss_ratio
业务名称：退款损失率
描述：退款订单数占完成+退款订单的比例
表达式：[refunded_orders] / ([completed_orders] + [refunded_orders]) * 100
标签：退款,损失,风险
```

---

## 7. 问数验证：覆盖全部场景

> 进入 **问数** 页面，选择数据源「电商测试库」，开始提问。

### 7.1 SIMPLE 指标验证

| 序号 | 问句 | 预期命中指标 | 预期 SQL 形态 |
|------|------|------------|-------------|
| 1 | 订单总额是多少 | `total_sales` | `SELECT SUM(pay_amount) FROM orders` |
| 2 | 已完成订单有多少 | `completed_orders` | `SELECT COUNT(CASE WHEN status=? THEN id END) FROM orders` |
| 3 | 退款订单数是多少 | `refunded_orders` | `SELECT COUNT(CASE WHEN status=? THEN id END) FROM orders` |
| 4 | 客户总数是多少 | `total_customers` | `SELECT COUNT(id) FROM customers` |
| 5 | 正常客户有多少 | `active_customers` | `SELECT COUNT(CASE WHEN status=? THEN id END) FROM customers` |
| 6 | 在售商品有多少 | `on_sale_products` | `SELECT COUNT(CASE WHEN status=? THEN id END) FROM products` |
| 7 | 销售总量是多少 | `total_quantity_sold` | `SELECT SUM(quantity) FROM order_items` |

### 7.2 带维度分组验证

| 序号 | 问句 | 预期维度 | 预期 SQL 形态 |
|------|------|---------|-------------|
| 8 | 各地区订单总额 | region | `SELECT region, SUM(pay_amount) FROM orders GROUP BY region` |
| 9 | 各渠道订单数 | channel | `SELECT channel, COUNT(id) FROM orders GROUP BY channel` |
| 10 | 各支付方式销售额 | payment_method | `SELECT payment_method, SUM(pay_amount) FROM orders GROUP BY payment_method` |
| 11 | 各VIP等级客户数 | vip_level | `SELECT vip_level, COUNT(id) FROM customers GROUP BY vip_level` |
| 12 | 各品牌商品数 | brand | `SELECT brand, COUNT(id) FROM products GROUP BY brand` |

### 7.3 带时间范围验证

| 序号 | 问句 | 预期时间范围 | 说明 |
|------|------|------------|------|
| 13 | 今年订单总额 | 2026-01-01 ~ 2027-01-01 | 时间维度过滤 |
| 14 | 上个月已完成订单数 | 上月整月 | 相对时间解析 |
| 15 | 2025年各地区销售额 | 2025-01-01 ~ 2026-01-01 | 绝对时间范围 |

### 7.4 带维度过滤验证

| 序号 | 问句 | 预期过滤条件 | 说明 |
|------|------|------------|------|
| 16 | 华东地区订单总额 | region = '华东' | WHERE 过滤 |
| 17 | APP渠道的已完成订单数 | channel = 'app' AND status = 4 | 多条件 AND |
| 18 | 钻石会员有多少人 | vip_level = 3 | 枚举维度过滤 |

### 7.5 RATIO 指标验证

| 序号 | 问句 | 预期命中指标 | 预期 SQL 形态 |
|------|------|------------|-------------|
| 19 | 订单完成率是多少 | `order_completion_rate` | `分子 / NULLIF(分母, 0)` |
| 20 | 退款率是多少 | `refund_rate` | `分子 / NULLIF(分母, 0)` |
| 21 | 客户活跃率是多少 | `customer_active_rate` | `分子 / NULLIF(分母, 0)` |
| 22 | 在售率是多少 | `product_on_sale_rate` | `分子 / NULLIF(分母, 0)` |
| 23 | 各地区的订单完成率 | region 分组 + RATIO | `SELECT region, 分子/NULLIF(分母,0) FROM orders GROUP BY region` |

### 7.6 DERIVED 指标验证

| 序号 | 问句 | 预期命中指标 | 说明 |
|------|------|------------|------|
| 24 | 客单价是多少 | `avg_order_value` | DERIVED 引用 SIMPLE |
| 25 | 人均消费是多少 | `spend_per_customer` | DERIVED 引用 SIMPLE |
| 26 | 退款损失率是多少 | `refund_loss_ratio` | DERIVED 引用 SIMPLE |

### 7.7 NL2SQL 兜底验证（未配置指标的问句）

| 序号 | 问句 | 预期通道 | 说明 |
|------|------|---------|------|
| 27 | 每个仓库的库存总量 | NL2SQL | 无对应指标，走兜底 |
| 28 | 评价最高的5个商品 | NL2SQL | 无对应指标，走兜底 |
| 29 | 退款金额最多的前10个客户 | NL2SQL | 无对应指标，走兜底 |

### 7.8 同环比验证（如已配置时间维度）

| 序号 | 问句 | 预期 comparison | 说明 |
|------|------|----------------|------|
| 30 | 今年订单总额同比去年 | YOY | 双查询计算同比 |
| 31 | 上月订单总额环比前月 | MOM | 双查询计算环比 |

---

## 进阶配置（可选）

### A. 配置术语库

进入 **数据管理 → 术语库**，添加同义词提升召回：

| 术语 | 同义词 |
|------|--------|
| GMV | 交易额,成交总额,成交额 |
| 客单价 | ARPU,人均消费 |
| 退款率 | 退货率,退款比例 |
| 在售 | 上架,有效商品 |

### B. 配置 SQL 示例（NL2SQL 辅助）

进入 **数据管理 → SQL 示例**，添加 few-shot 示例：

| 自然语言 | SQL |
|---------|-----|
| 每个仓库的库存总量 | SELECT w.name, SUM(i.stock) AS total_stock FROM inventory i JOIN warehouses w ON i.warehouse_id = w.id GROUP BY w.name |
| 评分最高的5个商品 | SELECT p.name, AVG(r.rating) AS avg_rating FROM reviews r JOIN products p ON r.product_id = p.id GROUP BY p.name ORDER BY avg_rating DESC LIMIT 5 |

### C. 配置快捷提问

进入 **问数** 页面，在快捷提问区添加常用问句，方便快速验证。

---

## 8. 常见问题排查

| 现象 | 原因与处理 |
|------|-----------|
| 数据源连接失败 | 检查 PG 地址/端口/用户名/密码；确认 PG 允许远程连接（`listen_addresses` 和 `pg_hba.conf`） |
| 同步后表数为 0 | 检查数据源连接的数据库名是否正确（应为 `iqp_demo`）；确认账号有 `information_schema` 查询权限 |
| 部分表显示「未同步」 | 点击单表「重新同步」；如反复失败，检查表名大小写（PG 默认小写） |
| 保存指标报「指标类型不能为空」 | 确保前端版本与后端一致（V3+），字段名 `metricType` 已对齐 |
| 保存指标报「指标名已存在」 | 指标名全局唯一，换一个名字或删除旧指标后重建 |
| 问数不命中指标 | 业务名称/描述与问法差异过大——改写描述使其贴近用户问法，重新保存刷新向量 |
| DERIVED 报「引用的指标不存在」 | 先创建被引用的 SIMPLE/RATIO 指标，再建 DERIVED |
| DERIVED 报「循环引用」 | A 引用 B，B 又引用 A——需打破循环 |
| 问数结果中时间为空 | 检查时间维度是否配置为 `TIME` 类型；检查问句中的时间表述是否被正确解析 |
| NL2SQL 通道报 SQL 校验失败 | SQL 安全网关拦截了非只读语句（如 DROP/UPDATE），检查 LLM 是否生成了写操作 |

---

## 附：测试库表结构速查

```
categories (30行)          -- 商品分类
products (200行)           -- 商品信息
customers (5000行)         -- 客户信息
warehouses (10行)          -- 仓库信息
suppliers (50行)          -- 供应商信息
orders (20000行)           -- 订单主表
order_items (~60000行)     -- 订单明细
payments (~17000行)        -- 支付记录
shipments (~13000行)       -- 物流发货
reviews (~10000行)         -- 商品评价
inventory (2000行)         -- 库存快照
refunds (~2000行)          -- 退款记录
```

**核心关联关系**：
- orders.customer_id → customers.id
- orders.id ← order_items.order_id
- order_items.product_id → products.id
- products.category_id → categories.id
- order_items.order_id → orders.id（反向关联）

> AI生成
