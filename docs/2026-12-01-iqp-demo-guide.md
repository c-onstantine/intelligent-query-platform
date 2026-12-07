# IQP 智能问数平台 · 电商演示库实操教程（2026-12 版）

> 适用版本：intelligent-query-platform，提交 `0d15402` 及之后的 P1/P2 整改版本  
> 配套数据：`docs/iqp_demo_data.sql`（2026-12 版，已按当前平台字段与口径重写）  
> 演示库：PostgreSQL 14+，独立数据库 `iqp_demo`  
> 数据窗口：2025-01-01 ~ 2026-11-30  
> 本文写作基准日：2026-12-03  
> 目标：不是“点一遍页面”，而是让你在跑通的同时理解平台为什么这样设计、每个配置项影响哪一段 SQL、结果为什么应该是这个数。

---

## 0. 先看结论：这份教程能带你验证什么

### 0.1 能力矩阵

| 能力 | 页面/入口 | 本文验证方式 | 当前边界 |
|---|---|---|---|
| 数据源接入、测试连接、元数据同步 | 数据接入 → 数据源 | 接入 `iqp_demo`，同步 12 张表 | 需要数据库网络可达 |
| Excel 导入建表 | 数据源列表 → 导入 Excel | 了解即可，不作为主线 | 只读第一个工作表、首行表头、上限 1 万行 |
| 表级业务信息、字段角色、问数开关 | 数据接入 → 表结构 | 配置 12 张表与关键字段 | `chat_enabled` 与“语义模型可查询”是两套开关 |
| 语义模型、维度、度量、Join、基数 | 数据接入 → 语义模型 | 建 6 个核心模型 + 4 个可选模型 | 一张表只能建一个模型；Join 只能指向模型 |
| 五种指标：单度量/比率/表达式/累计/转化 | 数据接入 → 指标管理 | 建 22 个核心指标 | 指标类型创建后不可改；比率返回 0~1 小数 |
| 指标口径过滤、依赖、删除保护、变更留痕 | 指标管理 | 筛选器、删除被引用指标、查 `metric_change_log` | 依赖删除保护是后端能力 |
| 时间粒度、同环比、多指标对比 | 智能问数 | 按月/季度、同比/环比、多指标一次问 | 数据只到 2026-11-30，本月为空是正常的 |
| 累计指标 MTD/YTD/ROLLING | 智能问数 | 2026 年按月累计实付销售额 | 累计必须带时间粒度；基础指标必须是单度量 |
| 转化指标 | 指标管理 + 智能问数 | 订单履约转化率 | 当前 SQL 与比率同构，实体/窗口是口径元数据 |
| 跨模型 Join 查询 | 智能问数 | 各品类商品销售额、各区域客户数 | 订单模型没有商品粒度，不能直接按品类拆 GMV |
| 语义通道 / NL2SQL 兜底 | 智能问数 | 指标问数、未建模表问数 | 通道标签会显示“语义指标”或“自由问数” |
| 多轮改写、澄清、推荐、追问 | 智能问数 | “那 2025 年呢”“只看华东” | 依赖 LLM，问法要尽量完整 |
| 趋势预测 | 智能问数 | “预测未来 30 天实付销售额” | 代码做线性回归，LLM 只解读；历史规律弱时会提示 |
| 图表、SQL 查看、导出 PNG、反馈 | 智能问数消息卡片 | 每类结果都操作一次 | 导出 PNG 依赖前端 ECharts |
| 分享链接 | 消息卡片 → 分享 | 7 天链接、无痕窗口打开 | 免登录只读；以创建人权限实时重跑；页面无撤销入口 |
| 用户、角色、工作空间 | 系统管理 | 建演示用户、空间、绑定数据源 | 新建用户默认普通用户，仅智能问数 |
| 行级权限 | 系统管理 → 数据权限 | 华东规则、试跑、演示用户验证 | 建议只绑演示用户，不要绑“所有人” |
| 列级 MASK/DENY | 数据权限 | 手机号脱敏、邮箱隐藏 | 按绑定对象生效；绑到 ADMIN 或“所有人”时 ADMIN 也会受限 |
| 数据源访问控制 | 系统配置 + 数据权限 | 开关、绑定、验证可见性 | 默认关闭；开启后普通用户无绑定即不可见 |
| API Key / MCP | 集成与配置 → MCP 对接 | curl 调用 `iqp_query`、`iqp_list_metrics` | 明文只展示一次；UI 没有过期时间输入 |
| 登录锁定、token 撤销 | 登录页/用户管理 | 错密码 5 次、重置密码后旧会话 401 | `security.login.*` 走默认值或手工补配置 |
| 术语库、SQL 示例、评测案例 | 数据接入 | 加同义词、示例、错题标注 | few-shot 主要服务 NL2SQL 通道 |
| 调用日志、运营看板 | 运维监控 | 查 LLM 调用、查询执行、7/30 天指标 | 运营看板是汇总视图，不是实时大屏 |
| 查询计划、缓存 | 智能问数详情 / 数据库 | 看 `plan_json`、重复提问命中缓存 | 缓存默认 5 分钟；指标变更会 bump 版本 |
| 审计日志 | 数据库 | 查 `audit_log`、`metric_change_log` | 当前没有独立审计页面；`audit_log` 主要记录登录/改密 |

### 0.2 建议学习路径

第一次跑，按“先通链路，再补能力”的顺序：

1. 第 1 章理解双通道和语义层，知道每个配置最终影响哪段 SQL。
2. 第 2 章导入数据，先用 SQL 核对基线，确保“数”是对的。
3. 第 3 章理解 12 张表的粒度、金额勾稽、状态机。
4. 第 4~6 章完成数据源、表结构、语义模型、指标配置。
5. 第 7 章按问句清单逐项验证，建立对平台能力的整体认知。
6. 第 8 章再做权限、分享、MCP、登录锁定，避免一开始把演示用户锁死。
7. 第 9 章看治理与运营，最后用第 11 章清单验收。

如果你只有 1 小时：做第 2、4、5、6 章的核心 6 个模型和 22 个指标，然后做 7.2~7.8。  
如果你有半天：再加第 8 章权限和 MCP。  
如果你要彻底吃透：把第 10 章常见问题也逐条复现一次。

### 0.3 版本前提与“干净环境”约定

- 后端默认 `http://localhost:8080`，前端默认 `http://localhost:5173`，登录页 `/login`。
- 平台元数据库是 `iqp`，演示分析库是 `iqp_demo`。**不要把演示表建到 `iqp` 的 `public` 下**，否则会和平台自身表混在一起，后续同步、权限、清理都容易误伤。
- 本文假设你的 IQP 元数据库里没有旧教程留下的同名语义模型/指标。如果你之前按旧教程建过 `orders`、`order_items` 等模型，请先删除旧指标，再删除旧模型；或者给新模型统一加 `demo_` 前缀，并同步修改指标引用。**不要同时保留两套同义指标**，否则向量召回会摇摆，问数结果不可复现。
- 管理账号密码见你本地环境，本文不写明文密码。演示用户密码请自行设置并记牢，下文用“你的演示密码”代指。
- 所有预期值都来自配套 SQL 的确定性生成。只要你是整段执行、没有改公式，结果应当一致；金额允许 0.01 的舍入误差。

---

## 1. 平台原理：为什么不是“直接让大模型写 SQL”

### 1.1 双通道：语义层优先，NL2SQL 兜底

一条问数的实际链路：

```text
用户问题
  │
  ├─ LLM-1：意图识别 + 指标匹配 + 维度/过滤/时间/粒度/对比抽取
  │
  ├─ 命中指标 ──→ 语义层通道
  │                 MetricQueryEngine 按模型/指标模板生成确定性 SQL
  │                 失败（无命中、校验不通过、口径不满足）→ 自动降级
  │
  └─ 未命中/降级 ──→ NL2SQL 通道
                      LLM 生成 SELECT，SqlSecurityGate 做 AST 只读校验
                      ↓
              SecurityQueryExecutor 统一执行
              （行权限注入 + 列 MASK/DENY + query_log）
                      ↓
              LLM-2：结果总结 + 图表推荐 + 追问建议
```

这个设计解决三个问题：

1. **口径统一**：`paid_gmv` 到底含不含退款、取 `total_amount` 还是 `pay_amount`，只在指标里定义一次，所有问数复用。
2. **可审计**：语义通道的 SQL 是模板拼装，指标、维度、过滤都能在 `plan_json` 里还原；NL2SQL 通道有 AST 只读门禁。
3. **可兜底**：语义层没覆盖的问题，仍然可以用 NL2SQL 查，不会“没建模型就不能用”。

### 1.2 语义层五层模型

| 层 | 对象 | 作用 | 本演示中的例子 |
|---|---|---|---|
| 1 | 数据源 | 连接哪个库、哪个账号、哪个工作空间 | `电商演示库` → `iqp_demo` |
| 2 | 表元数据 | 表/字段的业务名、角色、是否问数启用 | `orders.order_date` 角色=时间 |
| 3 | 语义模型 | 一张表的查询契约：粒度、维度、度量、Join | `orders` 模型，主实体 `id` |
| 4 | 指标 | 在模型之上固化口径 | `paid_gmv = SUM(pay_amount) + status 过滤` |
| 5 | 问数 | 意图、维度、时间、对比、图表 | “2026 年各渠道实付销售额” |

关键点：**语义模型不是物理表的副本，而是“这张表以什么粒度被查询”的声明**。粒度错了，后面所有指标都会错。

### 1.3 粒度、主实体、Join 基数

这是本教程最容易配错、也最值得先理解的部分。

- **粒度**：一行代表什么。`orders` 一行一张订单；`order_items` 一行一个订单明细行；`customers` 一行一个客户。
- **主实体**：本模型粒度键。`orders` 是 `id`，`order_items` 是 `id`，`customers` 是 `id`。  
  当前语义模型页的主实体提示写的是“关联键，如 order_id”，这句话容易误解。**主实体不是指向父表的外键，而是本表的粒度键**。订单模型填 `customer_id` 会把订单折叠到客户粒度，订单数、客单价都会错。
- **Join 基数**：`本方 : 对方`。`orders → customers` 是 `MANY_TO_ONE`（多张订单对同一个客户）；`order_items → orders` 也是 `MANY_TO_ONE`（多条明细对同一张订单）。
- **fan-out**：如果从 `orders` 建一个 `ONE_TO_MANY` 到 `order_items` 的默认关联，一张订单会被明细放大成多行，`SUM(orders.pay_amount)` 会重复计算。平台的语义层会对不安全的 fan-out 做拒绝或校验，但最好的做法是**一开始就不要把一对多作为默认查询路径**。

本演示的 Join 方向统一为“事实表 → 维度表/父事实表”的 `MANY_TO_ONE`：

```text
categories 1 ─── n products
customers  1 ─── n orders
orders     1 ─── n order_items      （查询时从 order_items 往 orders 上卷，不反向建默认 Join）
products   1 ─── n order_items
orders     1 ─── n payments
orders     1 ─── n refunds
orders     1 ─── n shipments
orders     1 ─── n reviews
products   1 ─── n reviews
warehouses 1 ─── n inventory
products   1 ─── n inventory
```

### 1.4 五种指标类型

| UI 名称 | 后端类型 | 适合什么 | SQL 形态 | 本演示例子 |
|---|---|---|---|---|
| 单度量 | `SIMPLE` | 一个聚合 + 固定过滤 | `SUM/COUNT/AVG(...) WHERE 口径过滤` | `paid_gmv` |
| 比率 | `RATIO` | 两个指标相除 | 分子/分母各自聚合后相除，带 `NULLIF` 除零保护 | `refund_rate` |
| 表达式 | `DERIVED` | 多个指标做四则运算 | 外层的指标结果再做 `+ - * /` | `avg_order_value` |
| 累计 | `CUMULATIVE` | MTD/YTD/滚动窗口 | 在时间窗口上做累计 | `paid_gmv_ytd` |
| 转化 | `CONVERSION` | 漏斗/转化语义 | 当前复用比率模板，实体/窗口作为口径元数据 | `order_fulfillment_rate` |

两个必须记住的规则：

1. **比率返回 0~1 的小数**，百分比展示由 `format=percent` 和 `decimalScale` 负责。不要在表达式里写 `* 100`，否则页面会显示 9200%。
2. **表达式只写指标引用和四则运算**，例如 `[paid_gmv] / [paid_orders]`。不要写 `ROUND(..., 2)` 之外的花哨函数，也不要在表达式里塞 `CASE WHEN`；口径过滤应该放在指标的“口径筛选器”里。

### 1.5 时间语义

- 每个模型有一个默认时间维度。`orders` 是 `order_date`，`payments` 是 `payment_time`，`customers` 是 `register_date`。
- 问数时可以指定时间范围、时间粒度（日/周/月/季/年）、同比/环比。
- 累计指标必须带时间粒度查询，例如“2026 年按月累计实付销售额”；只问一个总数时，返回的是期末累计值。
- 同环比是“当前区间 vs 平移后的区间”。`alignSamePeriod` 用于对齐月份天数/闰年等，**不会补齐缺失数据**。本演示数据只到 2026-11-30，所以“今年”天然缺 12 月，不能拿 2026 年 1~11 月直接和 2025 年全年比。
- 当前默认时间范围按“今天”计算，2026-12-01 ~ 12-03 没有数据，因此“本月”为空是正常现象，不是配置错误。

### 1.6 安全与治理在主链路的位置

- 所有目标库查询必须走 `SecurityQueryExecutor`：行权限注入、列 MASK/DENY、`query_log` 记录都在这里。
- 语义通道的 SQL 由 `MetricQueryEngine` 模板生成；NL2SQL 通道额外经过 `SqlSecurityGate` 的 AST 只读校验。
- LLM 调用统一经 `LlmCallLogService` 埋点，消息级 `traceId` 把意图、SQL、查询、总结串起来。
- 指标变更写 `metric_change_log`，依赖写 `metric_dependency`；删除被引用指标会被拦截。
- 问数结果有 Redis 缓存，键包含用户、数据源、问题、上一轮问题；指标/权限变更会使缓存版本失效。

---

## 2. 环境准备与数据导入

### 2.1 你需要准备什么

| 项 | 建议值 | 说明 |
|---|---|---|
| PostgreSQL | 14+ | 演示 SQL 使用 `FILTER`、`generate_series`、`DO $$` |
| 演示数据库 | `iqp_demo` | 独立库，不要用平台元数据库 `iqp` |
| 数据库账号 | 有建表/写入权限的账号 | 演示用；生产建议只读账号 |
| 平台后端 | `http://localhost:8080` | 已启动，能登录 |
| 平台前端 | `http://localhost:5173` | 已启动 |
| 管理账号 | 你的 ADMIN 账号 | 用于建数据源、模型、指标、用户 |
| SQL 客户端 | DBeaver / pgAdmin / IDEA Database | 本机没有 `psql` 也能做 |

数据库账号原则：平台只执行 `SELECT`，生产环境应给演示数据源一个**只读账号**；本文为了建表和导入方便，才用可写账号。导入完成后可以换只读账号，但换账号后要重新测试连接。

### 2.2 创建数据库（如果还没有）

用有 `CREATEDB` 权限的账号执行：

```sql
CREATE DATABASE iqp_demo;
```

如果 `iqp_demo` 已存在，跳过。不要 `DROP DATABASE`，除非你确认里面没有要保留的东西。

### 2.3 导入 SQL 的三种方式

**方式 A：DBeaver（推荐）**

1. 新建 PostgreSQL 连接，主机 `localhost`，端口 `5432`，数据库 `iqp_demo`，用户名/密码用你的库账号。
2. 打开 SQL 编辑器，`文件 → 打开` 选择 `docs/iqp_demo_data.sql`。
3. 全选脚本（`Ctrl+A`），执行全部（`Alt+X` 或工具栏“执行 SQL 脚本”）。
4. 脚本自带 `BEGIN ... COMMIT` 和 `DO $$` 校验；如果金额勾稽、支付勾稽、日期范围、商品库存勾稽任一不通过，会 `RAISE EXCEPTION` 并回滚。
5. 执行完不要只看“成功”，继续做 2.4 的验收查询。

**方式 B：psql（如果本机装了）**

```powershell
psql "host=localhost port=5432 dbname=iqp_demo user=iqp" -v ON_ERROR_STOP=1 -f docs/iqp_demo_data.sql
```

会提示输入密码。`ON_ERROR_STOP=1` 保证任何一条失败就停，不会“半套数据”。

**方式 C：IDEA / DataGrip Database 控制台**

打开 `iqp_demo` 的 console，把 SQL 文件内容粘进去，选中全部执行。和执行 DBeaver 一样，注意不要只选中前半段。

导入前提醒：

- 脚本开头会 `DROP TABLE IF EXISTS` 这 12 张演示表；**只在 `iqp_demo` 执行**。
- 如果平台正在同步这些表，先暂停同步/查询，避免同步到一半表被重建。
- 脚本是确定性的，不调用 `random()`；重复导入结果一致，适合做回归对照。

### 2.4 导入验收：先确认“数”是对的

执行下面的行数核对：

```sql
SELECT 'categories' AS table_name, COUNT(*) AS rows FROM categories
UNION ALL SELECT 'products', COUNT(*) FROM products
UNION ALL SELECT 'customers', COUNT(*) FROM customers
UNION ALL SELECT 'warehouses', COUNT(*) FROM warehouses
UNION ALL SELECT 'suppliers', COUNT(*) FROM suppliers
UNION ALL SELECT 'orders', COUNT(*) FROM orders
UNION ALL SELECT 'order_items', COUNT(*) FROM order_items
UNION ALL SELECT 'payments', COUNT(*) FROM payments
UNION ALL SELECT 'shipments', COUNT(*) FROM shipments
UNION ALL SELECT 'reviews', COUNT(*) FROM reviews
UNION ALL SELECT 'inventory', COUNT(*) FROM inventory
UNION ALL SELECT 'refunds', COUNT(*) FROM refunds;
```

预期：

| 表 | 行数 |
|---|---:|
| categories | 30 |
| products | 200 |
| customers | 5,000 |
| warehouses | 10 |
| suppliers | 50 |
| orders | 20,000 |
| order_items | 60,000 |
| payments | 18,800 |
| shipments | 17,400 |
| reviews | 5,600 |
| inventory | 2,000 |
| refunds | 2,000 |

再核对日期范围和金额勾稽：

```sql
SELECT MIN(order_date) AS first_day, MAX(order_date) AS last_day, COUNT(*) AS orders
FROM orders;

-- 应返回 0 行
SELECT o.id
FROM orders o
JOIN (
    SELECT order_id, ROUND(SUM(amount)::numeric, 2) AS items_amount
    FROM order_items GROUP BY order_id
) i ON i.order_id = o.id
WHERE ABS(o.total_amount - i.items_amount) > 0.01
   OR ABS(o.pay_amount - (o.total_amount - o.discount_amount + o.freight)) > 0.01;

-- 商品库存应等于仓库快照合计，应返回 0 行
SELECT p.id, p.stock, s.qty
FROM products p
LEFT JOIN (
    SELECT product_id, SUM(stock) AS qty
    FROM inventory GROUP BY product_id
) s ON s.product_id = p.id
WHERE s.qty IS NULL OR p.stock <> s.qty;
```

预期日期是 `2025-01-01` ~ `2026-11-30`，勾稽查询 0 行。

### 2.5 核心口径基线（后面对答案用）

| 口径 | 预期值 |
|---|---:|
| 全量 GMV（`SUM(total_amount)`） | 353,335,560.00 |
| 全量实付销售额（`status>=2 且 status<>5`，`SUM(pay_amount)`） | 325,918,026.00 |
| 订单数 | 20,000 |
| 支付订单数 | 18,400 |
| 完成订单数（status=4） | 14,000 |
| 取消订单数（status=5） | 1,000 |
| 已退款订单数（status=7） | 1,200 |
| 买家数（`COUNT(DISTINCT customer_id)`） | 5,000 |
| 客单价（实付 / 支付订单） | 17,712.94 |
| 订单优惠总额 | 3,582,936.00 |
| 运费总额 | 58,818.00 |
| 折扣率（优惠 / GMV） | 0.0101（1.01%） |
| 支付成功率 | 18,400 / 18,800 = 0.9787（97.87%） |
| 支付订单占比 | 18,400 / 20,000 = 0.92（92.00%） |
| 退款率 | 1,200 / 18,400 = 0.0652（6.52%） |
| 取消率 | 1,000 / 20,000 = 0.05（5.00%） |
| 订单履约转化率 | 14,000 / 18,400 = 0.7609（76.09%） |
| 商品销售额（明细汇总） | 353,335,560.00 |
| 销量 | 150,000 |
| 客户总数 | 5,000 |
| 商品总数 | 200 |
| 在售商品数 | 190 |
| 平均售价 | 2,402.00 |
| 评价数 / 平均评分 | 5,600 / 4.36 |
| 好评数（rating>=4） | 5,000 |
| 退款单数（全部，含退款中） | 2,000 |
| 已退款单数 / 已退款金额（`status=2`） | 1,200 / 27,552,952.00 |
| 库存 / 预留 / 可用 | 497,500 / 47,270 / 450,230 |

2026 年 1~11 月的基线（后面对时间问数用）：

| 口径 | 预期值 |
|---|---:|
| 实付销售额 | 155,751,662.83 |
| GMV | 168,879,111.50 |
| 订单数 | 9,556 |
| 支付订单数 | 8,791 |
| 完成订单数 | 6,691 |
| 已退款订单数 | 576 |
| 取消订单数 | 480 |
| 客单价 | 17,717.17 |
| 支付订单占比 | 91.99% |
| 退款率 | 6.55% |
| 履约转化率 | 76.11% |
| 2026-11 实付销售额 | 14,003,591.52 |
| 2026-11 订单数 / 支付订单数 | 858 / 789 |
| 近 30 天实付销售额 | 12,619,143.12 |

> 近 30 天按 2026-12-03 计算，数据实际覆盖 2026-11-04 ~ 2026-11-30；12-01 ~ 12-03 没有数据，这是正常的。

### 2.6 为什么“本月”为空

演示数据截止 2026-11-30，而今天是 2026-12-03。问“本月实付销售额”时：

- 时间范围是 2026-12-01 ~ 2026-12-03；
- 订单表没有这个区间的行；
- 返回 0 或空结果是正确行为，不是同步失败。

演示时优先用：

- “2026 年 11 月”；
- “2026 年 10 月”；
- “近 30 天”；
- “2026 年 1~11 月”；
- “2026 年按月”。

不要用“今年”直接和“去年全年”比较，见 7.5 的说明。

---

## 3. 数据模型设计：12 张表为什么这样造

### 3.1 表分层与粒度

| 表 | 粒度 | 主键 | 关键字段 | 作用 |
|---|---|---|---|---|
| `categories` | 一行一个分类 | `id` | `name`、`parent_id`、`level` | 两级商品分类维度 |
| `products` | 一行一个商品 | `id` | `category_id`、`brand`、`price`、`status` | 商品维度 |
| `customers` | 一行一个客户 | `id` | `region`、`city`、`vip_level`、`register_date` | 客户维度 |
| `warehouses` | 一行一个仓库 | `id` | `region`、`city` | 仓库维度 |
| `suppliers` | 一行一个供应商 | `id` | `region`、`category`、`cooperation_level` | 供应商维度，主要给 NL2SQL 用 |
| `orders` | 一行一张订单 | `id` | `customer_id`、`order_date`、`status`、金额三件套 | 订单事实表 |
| `order_items` | 一行一个订单明细 | `id` | `order_id`、`product_id`、`quantity`、`amount` | 商品粒度事实表 |
| `payments` | 一行一次支付尝试 | `id` | `order_id`、`status`、`payment_time` | 支付事实表 |
| `shipments` | 一行一次发货 | `id` | `order_id`、`ship_date`、`status` | 物流事实表 |
| `reviews` | 一行一条评价 | `id` | `order_id`、`product_id`、`rating` | 评价事实表 |
| `inventory` | 一行一个商品在一个仓库的某日快照 | `id` | `product_id`、`warehouse_id`、`stock`、`reserved` | 库存快照 |
| `refunds` | 一行一张退款单 | `id` | `order_id`、`refund_amount`、`status` | 退款事实表 |

事实表和维度表不是按“表名”分的，而是按“一行代表什么”分的。`orders` 是事实表，`customers` 是维度表；`order_items` 是更细粒度的事实表，不能和 `orders` 混着当同一粒度用。

### 3.2 关系图

```text
categories 1 ─── n products 1 ─── n order_items n ─── 1 orders n ─── 1 customers
                                      │
                                      └── n ─── 1 products

orders 1 ─── n payments
orders 1 ─── n refunds
orders 1 ─── n shipments
orders 1 ─── n reviews n ─── 1 products
warehouses 1 ─── n inventory n ─── 1 products

suppliers（独立维度，不建核心语义模型，供 NL2SQL）
```

### 3.3 金额勾稽链

这是本演示最重要的设计。订单金额不是四个随机数，而是从明细汇总出来的：

```text
order_items.amount = quantity * unit_price - item_discount
orders.total_amount = SUM(order_items.amount)
orders.discount_amount = 5% * total_amount   （仅 order_id % 10 in (0,1) 的订单）
orders.freight = 18 / 10 / 0                 （按 order_id % 17、% 5 派生）
orders.pay_amount = total_amount - discount_amount + freight
payments.amount = orders.pay_amount          （成功支付）
refunds.refund_amount = orders.pay_amount    （退款单为全额退款）
```

因此：

- `GMV = SUM(total_amount)` 是“商品金额减明细优惠”，不含订单级优惠和运费；
- `实付销售额 = SUM(pay_amount)` 是“扣订单优惠、加运费”后的金额；
- `商品销售额 = SUM(order_items.amount)` 与 `GMV` 全库相等，但可以按商品/品类拆分；
- 已付款订单的成功支付金额与 `pay_amount` 完全相等；
- 退款单金额等于订单实付，退款金额可以单独汇总。

这套勾稽关系让“订单表口径”和“明细表口径”能互相验证，而不是各算各的。

### 3.4 订单状态机

| 状态码 | 含义 | 订单数 | 占比 | 派生记录 |
|---:|---|---:|---:|---|
| 1 | 待付款 | 600 | 3% | 无支付 |
| 2 | 已付款 | 1,000 | 5% | 1 条成功支付 |
| 3 | 已发货 | 1,400 | 7% | 支付 + 发货 |
| 4 | 已完成 | 14,000 | 70% | 支付 + 发货 + 40% 评价 |
| 5 | 已取消 | 1,000 | 5% | 无支付 |
| 6 | 退款中 | 800 | 4% | 支付 + 发货 + 退款申请 |
| 7 | 已退款 | 1,200 | 6% | 支付 + 发货 + 已退款 |

支付记录只对 `status in (2,3,4,6,7)` 生成；其中 `id % 50 = 0` 的订单再补 1 条失败支付，所以支付尝试 18,800 条 = 18,400 成功 + 400 失败。发货只对 `status in (3,4,6,7)` 生成。退款只对 `status in (6,7)` 生成。

### 3.5 时间窗口与确定性

- 订单日期：`2025-01-01 + ((id-1) * 699 / 20000)`，覆盖 2025-01-01 ~ 2026-11-30。
- 商品上架日期：2024 年内；客户注册日期：2025 年前后；支付时间：订单日当天 10:00 起按分钟偏移。
- 所有公式都是确定性的，不调用 `random()`；重复导入结果一致。
- 商品只挂二级分类（`category_id = 9 + ((id-1) % 22)`），避免“一级分类 + 二级分类”混在一起导致重复计数。
- 库存只保留 2026-11-30 一期快照。库存是半累加度量：跨仓库求和有意义，跨日期求和会重复计算；当前模型只查单日快照，避免这个坑。

### 3.6 三个容易踩的坑

1. **拿订单表按品类拆 GMV**：订单表没有商品粒度，只有 `customer_id`、`region`、`channel` 等。按品类拆要用 `order_items → products → categories`，指标用 `line_gmv`（商品销售额），不要用 `gmv`。
2. **把 `paid_gmv` 当成净销售额**：`paid_gmv` 包含退款中/已退款的订单，是“毛实付”。要净额必须再定义 `net_paid_gmv = paid_gmv - refund_amount` 之类的口径，本演示不默认给，避免跨事实表口径混淆。
3. **把库存跨日期 SUM**：如果以后给 `inventory` 增加多天快照，`SUM(stock)` 会把每天的快照加在一起。需要按快照日过滤，或使用半累加度量的 `nonAdditive` 配置；当前 UI 未暴露 `nonAdditive`，高级用法见 6.8。

---

## 4. 数据接入：把 `iqp_demo` 接进平台

### 4.1 新建数据源

进入 **数据接入 → 数据源**（`/data/datasource`），点“新建数据源”，按下表填写：

| 字段 | 建议值 | 说明 |
|---|---|---|
| 名称 | `电商演示库` | 页面展示名，建议带业务含义 |
| 数据库类型 | `PostgreSQL` | 演示库是 PostgreSQL |
| 主机 | `localhost` | 数据库在本机；远程填实际 IP/域名 |
| 端口 | `5432` | PostgreSQL 默认 |
| 库名 | `iqp_demo` | 不要填 `iqp` |
| 用户名 | `iqp` 或你的库账号 | 演示用；生产用只读账号 |
| 密码 | 你的库密码 | 编辑时留空表示不修改 |
| JDBC 参数 | 留空 | 需要 schema 时加 `currentSchema=public`（`?` 前缀可选，代码自动处理） |
| 池大小 | `10` | 默认值；并发高再调 |
| 工作空间 | 先留空（全空间共享） | 第 8 章再做工作空间隔离 |

点“测试连接”，成功后再保存。保存时后端也会用表单当前配置再测一次；编辑时密码留空则用已存密码测试。

### 4.2 同步元数据

在数据源列表点“同步”。同步会拉取表、字段、类型、注释等元数据，写入平台的表元数据。

预期：

- 表列表出现 12 张表；
- `orders`、`order_items` 等表的字段数与 SQL 一致；
- 日期/时间字段类型被识别为 `date` / `timestamp`；
- 金额字段是 `numeric`。

如果同步后表数量不对：

- 确认数据源库名是 `iqp_demo`，不是 `iqp`；
- 确认 SQL 是在同一个 schema（默认 `public`）下执行的；
- 确认数据库账号有 `USAGE` 和 `SELECT` 权限；
- 重新点“同步”，不要只刷新页面。

### 4.3 表级配置

进入 **数据接入 → 表结构**（`/data/table`），选择 `电商演示库`，逐张表配置：

| 表 | 业务名称 | 主题 | 标签 | 问数启用 |
|---|---|---|---|---|
| `orders` | 订单 | 交易 | 订单,GMV,实付 | 开 |
| `order_items` | 订单明细 | 交易 | 明细,商品,销量 | 开 |
| `customers` | 客户 | 用户 | 客户,区域,VIP | 开（演示；生产注意 PII） |
| `products` | 商品 | 商品 | 商品,品牌,品类 | 开 |
| `categories` | 商品分类 | 商品 | 分类,一级,二级 | 开 |
| `payments` | 支付 | 交易 | 支付,成功率 | 开 |
| `refunds` | 退款 | 售后 | 退款,退款率 | 开 |
| `reviews` | 评价 | 售后 | 评价,评分 | 开 |
| `inventory` | 库存 | 供应链 | 库存,仓库,快照 | 开 |
| `warehouses` | 仓库 | 供应链 | 仓库,区域 | 开 |
| `shipments` | 发货 | 履约 | 物流,发货 | 开 |
| `suppliers` | 供应商 | 供应链 | 供应商,合作级别 | 开 |

“问数启用”（`chat_enabled`）控制的是 **NL2SQL 能不能召回这张表**，和“有没有语义模型”是两套开关：

- 只建语义模型、不开 `chat_enabled`：语义通道能查，NL2SQL 不会召回该表；
- 开了 `chat_enabled`、没建模型：NL2SQL 可以查，但没有统一指标口径；
- 两个都开：语义优先，未命中时 NL2SQL 兜底。

演示环境可以把 12 张都开，方便验证 NL2SQL。生产环境不要对含手机号/邮箱的 `customers` 随便开，或者先配好列权限。

### 4.4 字段角色

进入表详情，逐字段设置角色。角色决定语义模型生成时字段进入“维度”还是“度量”：

| 角色 | 用途 | 示例 |
|---|---|---|
| `ID` | 主键/唯一标识 | `orders.id`、`customers.id` |
| `DIMENSION` | 分组、过滤 | `status`、`region`、`channel`、`brand` |
| `MEASURE` | 被聚合的数值 | `total_amount`、`pay_amount`、`quantity` |
| `TIME` | 时间维度 | `order_date`、`payment_time`、`register_date` |

关键字段建议：

| 表 | 时间字段（角色=TIME，时间开关=开） | 度量字段（角色=MEASURE） | 维度字段（角色=DIMENSION） |
|---|---|---|---|
| `orders` | `order_date` | `total_amount`、`discount_amount`、`pay_amount`、`freight` | `status`、`payment_method`、`channel`、`region`、`customer_id` |
| `order_items` | 无 | `quantity`、`unit_price`、`discount`、`amount` | `order_id`、`product_id` |
| `customers` | `register_date` | 无（年龄/积分不纳入核心模型） | `gender`、`region`、`city`、`vip_level`、`status` |
| `products` | `create_date` | `price`、`cost`、`stock` | `category_id`、`brand`、`status` |
| `categories` | 无 | 无 | `name`、`parent_id`、`level` |
| `payments` | `payment_time` | `amount` | `order_id`、`payment_method`、`status` |
| `refunds` | `refund_date` | `refund_amount` | `order_id`、`reason`、`status` |
| `reviews` | `review_date` | `rating` | `order_id`、`product_id`、`customer_id` |
| `inventory` | `update_date` | `stock`、`reserved` | `product_id`、`warehouse_id` |
| `warehouses` | 无 | 无 | `name`、`region`、`city` |
| `shipments` | `ship_date`、`receive_date` | 无 | `order_id`、`carrier`、`region`、`status` |
| `suppliers` | 无 | 无 | `region`、`city`、`category`、`cooperation_level` |

注意：

- `status` 是数字，但它是维度，不是度量；不要给它选 `SUM`。
- `customer_id` 在订单表里既是 Join 键，也可以作为维度；但订单模型的主实体仍是 `id`。
- `phone`、`email` 不要放进语义模型的维度；本教程的客户模型故意不包含它们。列权限演示走 NL2SQL 物理表，不走语义模型。

### 4.5 数据接入验收

在表结构页确认：

- 12 张表都能看到，且业务名称/主题/标签已填；
- `orders.order_date`、`payments.payment_time` 等时间字段角色为“时间”；
- `total_amount`、`pay_amount`、`quantity` 等是“度量”；
- `status`、`region`、`channel` 等是“维度”；
- `chat_enabled` 状态符合你的预期。

不需要在这里建语义模型；下一章才做。

### 4.6 Excel 导入（可选）

这条不是主演练路径，但它是平台的一个真实能力，建议顺手验证一次。

1. 数据源列表找到 `电商演示库`，点“导入 Excel”。
2. 弹窗里填“新表名”（如 `excel_orders`），选择 `.xlsx` 文件，点“导入”。
3. 平台会读取**第一个工作表**，把第一行当表头，在 `iqp_demo` 里新建一张表并写入数据，单次上限 1 万行。
4. 导入完成后点该数据源的“同步”，刷新元数据；再到“表结构”里给新表配业务名称/角色，才能参与语义建模或 NL2SQL。

注意：

- 表名要符合标识符规范（字母/数字/下划线，不能以数字开头），不要和已有表重名；
- 导入只建新表，不覆盖已有表；重复导入要换表名；
- 这是“从 Excel 快速落一张表”的能力，不替代正式 ETL；字段类型由平台推断，导入后要在表结构里核对。

---

## 5. 语义建模：把物理表变成可查询的契约

### 5.1 先建哪几个模型

核心 6 个模型就够跑通 90% 的功能：

| 顺序 | 模型名 | 业务名称 | 主实体 | 默认时间维度 | 说明 |
|---:|---|---|---|---|---|
| 1 | `categories` | 商品分类 | `id` | 无 | 必须先建，商品模型要 Join 它 |
| 2 | `customers` | 客户 | `id` | `register_date` | 订单模型要 Join 它 |
| 3 | `products` | 商品 | `id` | `create_date` | 明细模型要 Join 它 |
| 4 | `orders` | 订单 | `id` | `order_date` | 核心事实模型 |
| 5 | `order_items` | 订单明细 | `id` | 无 | 商品粒度事实模型 |
| 6 | `payments` | 支付 | `id` | `payment_time` | 支付成功率 |

可选模型（第 5.6 节）：

- `refunds`：退款金额/退款单数；
- `reviews`：评价数/平均评分；
- `inventory`：库存/预留；
- `warehouses`：仓库维度。

不建模型的表（`suppliers`、`shipments`）保持 `chat_enabled=1`，专门给 NL2SQL 兜底演示。

### 5.2 创建步骤

进入 **数据接入 → 语义模型**（`/data/model`），选择数据源 `电商演示库`。

1. 点“从表生成模型”。
2. 选择表（已建模的表会置灰不可选）。
3. 点“生成”。平台会按字段角色生成维度/度量草稿。
4. 修改模型名、业务名称、主实体、默认时间维度、描述。
5. 清理维度/度量：删掉不需要的字段，改聚合方式，补业务名。
6. 配置关联（Join）：目标模型、本方字段、对方字段、关联方式、基数。
7. 确认“启用”开关为开（默认开）；保存。保存前如果度量没选聚合，页面会提示确认。

**创建顺序很重要**：Join 的目标必须是已经存在的语义模型，不能直接选物理表。所以先 `categories`，再 `products`；先 `customers`，再 `orders`；先 `orders`/`products`，再 `order_items`。

### 5.3 主实体：一定要填本模型的粒度键

这是旧教程最容易错的地方：

- `orders` 主实体：`id`，不是 `customer_id`；
- `order_items` 主实体：`id`，不是 `order_id`；
- `customers`、`products`、`categories`、`payments` 都是 `id`。

页面提示“关联键，如 order_id”是历史文案，容易让人以为要填外键。实际语义是“本模型一行由哪个字段唯一标识”。填错会导致：

- 订单数按客户去重，20,000 变成 5,000；
- 客单价被放大；
- Join 方向与基数判断错误；
- 指标结果和 SQL 基线对不上。

### 5.4 Join 基数：`MANY_TO_ONE` 是默认答案

本演示的所有核心 Join 都是“本方多、对方一”：

| 本模型 | 本方字段 | 目标模型 | 对方字段 | 关联方式 | 基数 |
|---|---|---|---|---|---|
| `products` | `category_id` | `categories` | `id` | LEFT | `MANY_TO_ONE` |
| `orders` | `customer_id` | `customers` | `id` | LEFT | `MANY_TO_ONE` |
| `order_items` | `order_id` | `orders` | `id` | LEFT | `MANY_TO_ONE` |
| `order_items` | `product_id` | `products` | `id` | LEFT | `MANY_TO_ONE` |
| `payments` | `order_id` | `orders` | `id` | LEFT | `MANY_TO_ONE` |
| `refunds` | `order_id` | `orders` | `id` | LEFT | `MANY_TO_ONE` |
| `reviews` | `order_id` | `orders` | `id` | LEFT | `MANY_TO_ONE` |
| `reviews` | `product_id` | `products` | `id` | LEFT | `MANY_TO_ONE` |
| `reviews` | `customer_id` | `customers` | `id` | LEFT | `MANY_TO_ONE` |
| `inventory` | `product_id` | `products` | `id` | LEFT | `MANY_TO_ONE` |
| `inventory` | `warehouse_id` | `warehouses` | `id` | LEFT | `MANY_TO_ONE` |

`LEFT` 表示保留本模型全部行；`MANY_TO_ONE` 表示本模型多行对应目标模型一行。两者一起用，才是“事实表往维度表上卷”的正确姿势。

不要配：

- `orders → order_items` 的 `ONE_TO_MANY` 作为默认查询路径；
- `customers → orders` 的 `ONE_TO_MANY` 用于订单指标；
- 任何会让事实表被放大的 Join。

如果确实需要“订单 + 明细”的明细钻取，应该从 `order_items` 模型出发，往 `orders` 上卷，而不是从订单往下拆。

维度表单还有一个可选“枚举字典”（JSON 值翻译，如 `[{"value":"1","label":"待付款"}]`）。演示不填也能跑；填了会把查询结果里的原始码值翻译成业务标签，LLM 也更容易理解 `1/2/3` 是什么。订单状态、支付状态这类码值适合配，地区/渠道已经是中文，不必重复配。

### 5.5 六个核心模型的详细配置

#### 5.5.1 `categories`（商品分类）

- 模型名：`categories`
- 业务名称：商品分类
- 主实体：`id`
- 默认时间维度：无
- 描述：商品两级分类维度，一行一个分类；只把二级分类挂到商品上。

维度：

| 维度名 | 业务名 | 列名 | 类型 |
|---|---|---|---|
| `id` | 分类ID | `id` | 普通 |
| `name` | 分类名称 | `name` | 普通 |
| `parent_id` | 上级分类 | `parent_id` | 普通 |
| `level` | 分类层级 | `level` | 普通 |

度量：

| 度量名 | 业务名 | 聚合 | 列名 |
|---|---|---|---|
| `category_count` | 分类数 | 计数 | `id` |

Join：无。

#### 5.5.2 `customers`（客户）

- 模型名：`customers`
- 业务名称：客户
- 主实体：`id`
- 默认时间维度：`register_date`
- 描述：一行一个客户；手机号/邮箱不进入语义层，避免被问到 PII。

维度：

| 维度名 | 业务名 | 列名 | 类型 |
|---|---|---|---|
| `id` | 客户ID | `id` | 普通 |
| `name` | 客户姓名 | `name` | 普通（演示可留，生产建议脱敏） |
| `gender` | 性别 | `gender` | 普通 |
| `region` | 大区 | `region` | 普通 |
| `city` | 城市 | `city` | 普通 |
| `vip_level` | VIP等级 | `vip_level` | 普通 |
| `status` | 客户状态 | `status` | 普通 |
| `register_date` | 注册日期 | `register_date` | 时间 |

度量：

| 度量名 | 业务名 | 聚合 | 列名 |
|---|---|---|---|
| `customer_count` | 客户数 | 计数 | `id` |

Join：无（客户是维度终点）。

#### 5.5.3 `products`（商品）

- 模型名：`products`
- 业务名称：商品
- 主实体：`id`
- 默认时间维度：`create_date`
- 描述：一行一个商品；商品只挂二级分类。

维度：

| 维度名 | 业务名 | 列名 | 类型 |
|---|---|---|---|
| `id` | 商品ID | `id` | 普通 |
| `name` | 商品名称 | `name` | 普通 |
| `category_id` | 分类ID | `category_id` | 普通 |
| `brand` | 品牌 | `brand` | 普通 |
| `status` | 商品状态 | `status` | 普通 |
| `create_date` | 上架日期 | `create_date` | 时间 |

度量：

| 度量名 | 业务名 | 聚合 | 列名 |
|---|---|---|---|
| `product_count` | 商品数 | 计数 | `id` |
| `avg_price` | 平均售价 | 平均 | `price` |

Join：

| 本方字段 | 目标模型 | 对方字段 | 关联方式 | 基数 |
|---|---|---|---|---|
| `category_id` | `categories` | `id` | LEFT | `MANY_TO_ONE` |

#### 5.5.4 `orders`（订单）

- 模型名：`orders`
- 业务名称：订单
- 主实体：`id`
- 默认时间维度：`order_date`
- 描述：一行一张订单；GMV 取 `total_amount`，实付取 `pay_amount`。

维度：

| 维度名 | 业务名 | 列名 | 类型 |
|---|---|---|---|
| `id` | 订单ID | `id` | 普通 |
| `customer_id` | 客户ID | `customer_id` | 普通 |
| `order_date` | 下单日期 | `order_date` | 时间 |
| `status` | 订单状态 | `status` | 普通 |
| `payment_method` | 支付方式 | `payment_method` | 普通 |
| `channel` | 下单渠道 | `channel` | 普通 |
| `region` | 下单大区 | `region` | 普通 |

度量：

| 度量名 | 业务名 | 聚合 | 列名 |
|---|---|---|---|
| `gmv_amount` | 订单商品总额 | 求和 | `total_amount` |
| `paid_amount` | 订单实付金额 | 求和 | `pay_amount` |
| `discount_amount` | 订单优惠金额 | 求和 | `discount_amount` |
| `order_count` | 订单数 | 计数 | `id` |
| `customer_count` | 买家数 | 去重计数 | `customer_id` |

Join：

| 本方字段 | 目标模型 | 对方字段 | 关联方式 | 基数 |
|---|---|---|---|---|
| `customer_id` | `customers` | `id` | LEFT | `MANY_TO_ONE` |

不要给订单模型加 `total_amount` 之外的金额派生度量（如“实付减优惠”），口径放到指标层做，模型层只保留原子度量。

#### 5.5.5 `order_items`（订单明细）

- 模型名：`order_items`
- 业务名称：订单明细
- 主实体：`id`
- 默认时间维度：无（通过 Join 订单上卷到 `order_date`）
- 描述：一行一个订单明细；商品/品类粒度指标从这里出发。

维度：

| 维度名 | 业务名 | 列名 | 类型 |
|---|---|---|---|
| `id` | 明细ID | `id` | 普通 |
| `order_id` | 订单ID | `order_id` | 普通 |
| `product_id` | 商品ID | `product_id` | 普通 |

度量：

| 度量名 | 业务名 | 聚合 | 列名 |
|---|---|---|---|
| `line_gmv` | 明细销售额 | 求和 | `amount` |
| `quantity_sold` | 销量 | 求和 | `quantity` |
| `line_count` | 明细行数 | 计数 | `id` |

Join：

| 本方字段 | 目标模型 | 对方字段 | 关联方式 | 基数 |
|---|---|---|---|---|
| `order_id` | `orders` | `id` | LEFT | `MANY_TO_ONE` |
| `product_id` | `products` | `id` | LEFT | `MANY_TO_ONE` |

`order_items` 没有自己的时间列，按时间问数时依赖 `order_items → orders` 的 Join 使用 `order_date`。这条路径是安全的：多条明细上卷到一张订单，不会放大订单金额；反过来从订单下钻明细才会放大。

#### 5.5.6 `payments`（支付）

- 模型名：`payments`
- 业务名称：支付
- 主实体：`id`
- 默认时间维度：`payment_time`
- 描述：一行一次支付尝试；成功和失败都记录。

维度：

| 维度名 | 业务名 | 列名 | 类型 |
|---|---|---|---|
| `id` | 支付ID | `id` | 普通 |
| `order_id` | 订单ID | `order_id` | 普通 |
| `payment_method` | 支付方式 | `payment_method` | 普通 |
| `status` | 支付状态 | `status` | 普通 |
| `payment_time` | 支付时间 | `payment_time` | 时间 |

度量：

| 度量名 | 业务名 | 聚合 | 列名 |
|---|---|---|---|
| `payment_amount` | 支付金额 | 求和 | `amount` |
| `payment_success_count` | 支付成功笔数 | 计数 | `id` |
| `payment_attempt_count` | 支付尝试笔数 | 计数 | `id` |

Join：

| 本方字段 | 目标模型 | 对方字段 | 关联方式 | 基数 |
|---|---|---|---|---|
| `order_id` | `orders` | `id` | LEFT | `MANY_TO_ONE` |

`payment_success_count` 和 `payment_attempt_count` 都是 `COUNT(id)`，区别在指标层的过滤条件：成功笔数加 `status=1`，尝试笔数不加。不要在模型层把成功笔数写死，否则指标层无法复用到其他状态。

### 5.6 可选模型（想验证退款/评价/库存时再加）

| 模型 | 主实体 | 时间维度 | 维度 | 度量 | Join |
|---|---|---|---|---|---|
| `refunds` | `id` | `refund_date` | `id`、`order_id`、`reason`、`status` | `refund_amount=SUM(refund_amount)`、`refunded_count=COUNT(id)` | `order_id → orders.id`，M2O |
| `reviews` | `id` | `review_date` | `id`、`order_id`、`product_id`、`customer_id`、`rating` | `review_count=COUNT(id)`、`avg_rating=AVG(rating)`、`positive_reviews=COUNT(id)` | `order_id→orders.id`、`product_id→products.id`、`customer_id→customers.id`，均 M2O |
| `inventory` | `id` | `update_date` | `id`、`product_id`、`warehouse_id` | `stock_qty=SUM(stock)`、`reserved_qty=SUM(reserved)` | `product_id→products.id`、`warehouse_id→warehouses.id`，均 M2O |
| `warehouses` | `id` | 无 | `id`、`name`、`region`、`city` | `warehouse_count=COUNT(id)` | 无 |

可选模型不影响核心 22 个指标；建议先把核心链路跑通，再回来加。

### 5.7 建模验收

用下面几个问题验证模型和 Join 是否配对（先不建指标，允许走 NL2SQL 或临时问数）：

1. “2026 年各区域订单数” → 订单模型，7 行，总和 9,556。
2. “2026 年各渠道实付销售额” → 订单模型，4 行，总和 155,751,662.83。
3. “2026 年各品类商品销售额” → 明细 → 商品 → 分类，22 个二级分类，总和 168,879,111.50（按 2026 年订单日期过滤；这是 GMV/商品销售额，不是实付）。
4. “各区域客户数” → 客户模型，7 行，总和 5,000。
5. “各支付方式的支付成功率” → 支付模型，4 行，整体 97.87%。

如果第 3 个问题报错或数不对，优先检查：

- `order_items → orders`、`order_items → products`、`products → categories` 三条 Join 是否存在；
- 基数是否都是 `MANY_TO_ONE`；
- 主实体是否都是 `id`；
- 是否误把 `order_items` 的默认时间维度设成了某个字段。

### 5.8 fan-out 自检

一个快速判断：如果一条查询按某个维度分组后，总金额比不分组时大很多，通常发生了 fan-out。

例如：

- `orders` 有 20,000 行，`order_items` 有 60,000 行；
- 从 `orders` 直接 `ONE_TO_MANY` Join 明细，再 `SUM(orders.pay_amount)`，金额会按明细行数重复；
- 正确做法是从 `order_items` 出发，`SUM(order_items.amount)`，或者只查订单粒度指标、不 Join 明细。

平台的语义层会对危险的 fan-out 做校验/拒绝，但配置阶段就应该避免。不要把“能 Join”当成“应该 Join”。

---

## 6. 指标配置：把口径固化下来

### 6.1 命名、口径、格式约定

- `name`：英文蛇形，同一数据源内唯一，例如 `paid_gmv`、`refund_rate`。不要用中文、空格、驼峰。
- `label`：业务名，参与向量召回。写用户会说的词，例如“实付销售额”“客单价”“退款率”。
- `description`：写清公式、包含/排除什么、别名。LLM-1 和向量召回都会用。
- `tags`：逗号分隔，补充同义词，例如 `GMV,成交额,订单总额`。
- `unit`：元、单、人、件、笔、%。
- `format`：金额 `currency`、比率 `percent`、计数 `number`。
- `decimalScale`：金额 2，比率 2，计数 0。
- 比率和表达式**不要乘 100**；页面会按 `percent` 格式化。
- 基础指标不要带时间窗口（如“近 30 天”）；时间窗口用累计指标或查询时的时间范围表达。

### 6.2 口径筛选器怎么写

“口径筛选器”是固化在指标里的 WHERE 条件，查询时自动生效。UI 里按“维度 / 操作符 / 值”填，保存后是 JSON：

```json
[
  {"dim": "status", "op": ">=", "value": "2"},
  {"dim": "status", "op": "!=", "value": "5"}
]
```

支持的操作符：`=`、`!=`、`>`、`<`、`>=`、`<=`、`IN`、`NOT IN`、`LIKE`、`NOT LIKE`、`IS NULL`、`IS NOT NULL`。

注意：

- `dim` 填维度名（如 `status`），不是业务名（如“订单状态”）。
- `IN` 的值用英文逗号分隔，例如 `2,3,4,6,7`。
- 口径筛选器只作用于本指标，和查询时用户自己加的条件是 AND 关系。
- 比率的分子/分母还可以各自加 `numeratorFilters` / `denominatorFilters`，但本教程的分子/分母指标已经自带过滤，留空即可。

### 6.3 五种指标类型的操作要点

**单度量（SIMPLE）**

1. 选语义模型；
2. 选度量；
3. 加口径筛选器；
4. 设单位/格式/小数位；
5. 保存。

**比率（RATIO）**

1. 选“比率”；
2. 分子指标、分母指标各选一个已创建的指标；
3. 分子/分母可以跨模型，但必须同一数据源；
4. 分母为 0 时后端用 `NULLIF` 保护，不会报错；
5. 格式选“百分比”，不要写 `*100`。

**表达式（DERIVED）**

1. 选“表达式”；
2. 在表达式框写 `[指标A] / [指标B]`；
3. 可以点“插入指标”避免手打出错；
4. 表达式只做四则运算，不要写 `CASE WHEN`、子查询、聚合函数；
5. 保存后 `modelId` 会置空，数据源由引用指标解析。

**累计（CUMULATIVE）**

1. 选“累计”；
2. 基础指标选一个已启用的单度量指标；
3. 累计方式选 MTD / YTD / ROLLING；
4. ROLLING 填滚动天数；
5. 查询时必须带时间粒度（如按月），否则无法体现累计。

**转化（CONVERSION）**

1. 选“转化”；
2. 转化分子/分母各选一个指标；
3. 转化实体填 `order_id`（订单粒度）；
4. 转化窗口填 7 天；
5. 当前 SQL 与比率同构，实体/窗口是口径元数据；不要把它理解成“实际漏斗时间限制”。

### 6.4 核心 22 个指标清单

先建下面 22 个，足够覆盖五种类型和大部分问数场景。

| # | name | label | 类型 | 模型/引用 | 度量/表达式 | 口径过滤 | 格式 |
|---:|---|---|---|---|---|---|---|
| 1 | `gmv` | GMV | 单度量 | `orders` | `gmv_amount` | 无 | 金额 2 |
| 2 | `paid_gmv` | 实付销售额 | 单度量 | `orders` | `paid_amount` | `status>=2`、`status!=5` | 金额 2 |
| 3 | `order_count` | 订单数 | 单度量 | `orders` | `order_count` | 无 | 数值 0 |
| 4 | `paid_orders` | 支付订单数 | 单度量 | `orders` | `order_count` | `status>=2`、`status!=5` | 数值 0 |
| 5 | `completed_orders` | 完成订单数 | 单度量 | `orders` | `order_count` | `status=4` | 数值 0 |
| 6 | `cancelled_orders` | 取消订单数 | 单度量 | `orders` | `order_count` | `status=5` | 数值 0 |
| 7 | `refunded_orders` | 已退款订单数 | 单度量 | `orders` | `order_count` | `status=7` | 数值 0 |
| 8 | `discount_amount` | 订单优惠金额 | 单度量 | `orders` | `discount_amount` | 无 | 金额 2 |
| 9 | `total_customers` | 客户总数 | 单度量 | `customers` | `customer_count` | 无 | 数值 0 |
| 10 | `product_count` | 商品总数 | 单度量 | `products` | `product_count` | 无 | 数值 0 |
| 11 | `line_gmv` | 商品销售额 | 单度量 | `order_items` | `line_gmv` | 无 | 金额 2 |
| 12 | `quantity_sold` | 销量 | 单度量 | `order_items` | `quantity_sold` | 无 | 数值 0 |
| 13 | `payment_attempt_count` | 支付尝试笔数 | 单度量 | `payments` | `payment_attempt_count` | 无 | 数值 0 |
| 14 | `payment_success_count` | 支付成功笔数 | 单度量 | `payments` | `payment_success_count` | `status=1` | 数值 0 |
| 15 | `paid_order_rate` | 支付订单占比 | 比率 | `paid_orders` / `order_count` | — | — | 百分比 2 |
| 16 | `refund_rate` | 退款率 | 比率 | `refunded_orders` / `paid_orders` | — | — | 百分比 2 |
| 17 | `cancel_rate` | 取消率 | 比率 | `cancelled_orders` / `order_count` | — | — | 百分比 2 |
| 18 | `payment_success_rate` | 支付成功率 | 比率 | `payment_success_count` / `payment_attempt_count` | — | — | 百分比 2 |
| 19 | `avg_order_value` | 客单价 | 表达式 | `paid_gmv` / `paid_orders` | `[paid_gmv] / [paid_orders]` | — | 金额 2 |
| 20 | `discount_rate` | 折扣率 | 表达式 | `discount_amount` / `gmv` | `[discount_amount] / [gmv]` | — | 百分比 2 |
| 21 | `paid_gmv_ytd` | 实付销售额 YTD | 累计 | 基础 `paid_gmv` | YTD | — | 金额 2 |
| 22 | `order_fulfillment_rate` | 订单履约转化率 | 转化 | `completed_orders` / `paid_orders` | 实体 `order_id`，窗口 7 | — | 百分比 2 |

指标说明建议（可以直接抄到 `description`）：

- `gmv`：下单商品总额 `SUM(orders.total_amount)`，含未支付、已取消、退款订单；不含订单级优惠和运费。别名：成交额、交易总额。
- `paid_gmv`：已支付且未取消订单的实付金额 `SUM(pay_amount)`，状态 2/3/4/6/7；含后续退款订单，是毛实付，不是净销售额。别名：支付金额、成交金额。
- `line_gmv`：订单明细金额合计，可按商品/品类拆分；全库合计与 GMV 相等。
- `paid_orders`：状态 2/3/4/6/7 的订单数。
- `avg_order_value`：实付销售额 / 支付订单数，不是 GMV / 订单数。
- `discount_rate`：订单优惠金额 / GMV，返回 0~1 小数，页面按百分比展示。
- `paid_gmv_ytd`：年初至查询月末的累计实付；按月分组时每月返回当年累计。
- `order_fulfillment_rate`：支付订单中最终完成的比例；转化实体 `order_id`，窗口 7 天，当前 SQL 与比率同构。

### 6.5 五个代表指标的手把手配置

#### 6.5.1 `paid_gmv`（单度量）

1. 指标管理 → 新建指标。
2. 名称 `paid_gmv`，业务名“实付销售额”。
3. 类型选“单度量”。
4. 语义模型选 `orders`，度量选 `paid_amount`。
5. 口径筛选器加两条：
   - `status` `>=` `2`
   - `status` `!=` `5`
6. 单位“元”，格式“金额”，小数 2。
7. 标签 `实付,支付金额,成交金额`，描述写清“含退款订单，毛实付”。
8. 保存 → SQL 预览 → 核对 SQL 里有 `SUM(...)` 和两条 `status` 条件。
9. 问“全量实付销售额”，预期 `325,918,026.00`。

#### 6.5.2 `paid_order_rate`（比率）

1. 新建指标，类型“比率”。
2. 分子指标 `paid_orders`，分母指标 `order_count`。
3. 单位 `%`，格式“百分比”，小数 2。
4. 保存。
5. 问“全量支付订单占比”，预期 `0.92`，页面显示 `92.00%`。

如果页面显示 `9200.00%`，说明表达式里多乘了 100；把表达式改回 `[paid_orders] / [order_count]` 或分子/分母引用即可。

#### 6.5.3 `avg_order_value`（表达式）

1. 新建指标，类型“表达式”。
2. 表达式：`[paid_gmv] / [paid_orders]`。
3. 格式“金额”，小数 2。
4. 保存。
5. 问“全量客单价”，预期 `17,712.94`。
6. 再问“2026 年 1~11 月客单价”，预期 `17,717.17`。

表达式里不要写 `ROUND` 之外的东西；小数位由 `decimalScale` 控制，避免 SQL 和展示各截一次。

#### 6.5.4 `paid_gmv_ytd`（累计）

1. 新建指标，类型“累计”。
2. 基础指标选 `paid_gmv`。
3. 累计方式选 `YTD`。
4. 单位“元”，格式“金额”，小数 2。
5. 保存。
6. 问“2026 年按月累计实付销售额”，预期 11 行，1 月 `14,462,462.61`，11 月累计 `155,751,662.83`。

如果查询报“累计指标需要时间粒度”，补上“按月”或“按天”。

#### 6.5.5 `order_fulfillment_rate`（转化）

1. 新建指标，类型“转化”。
2. 转化分子 `completed_orders`，转化分母 `paid_orders`。
3. 转化实体 `order_id`，窗口 7。
4. 格式“百分比”，小数 2。
5. 保存。
6. 问“2026 年订单履约转化率”，预期 `0.7611`，页面显示 `76.11%`。

这个指标和“完成订单数 / 支付订单数”在数值上相同；它存在的意义是演示转化语义、实体和窗口元数据。当前实现没有真正按 7 天窗口做漏斗限制，讲课时要说明这一点，避免误解。

### 6.6 依赖、删除保护、变更留痕

- 比率、表达式、累计、转化都会写 `metric_dependency`。
- 删除被引用的基础指标会被拦截，提示还有依赖；先删依赖方，再删基础指标。
- 指标的创建/修改/删除写 `metric_change_log`，包含 `before_json` / `after_json` / 操作人。
- 指标修改会 bump 缓存版本，下一次问数重新计算，不会继续返回旧缓存。

验证：

1. 尝试删除 `paid_orders`，应被 `paid_order_rate`、`avg_order_value`、`order_fulfillment_rate` 等引用而拦截。
2. 先删除依赖指标，再删 `paid_orders`，应成功。
3. 改一个指标的描述，查 `metric_change_log`，应看到 `UPDATE` 记录。

### 6.7 指标 SQL 预览与验收

每个指标列表有“SQL预览”。重点看：

- 单度量：`SUM(...)` 和口径 `WHERE` 是否都在；
- 比率：分子/分母是否各自聚合，是否有 `NULLIF`；
- 表达式：是否在指标结果外层做四则运算；
- 累计：是否有时间窗口/分区；
- 转化：是否和比率同构。

指标预览的 SQL 是“没有行权限、没有查询时过滤”的模板；实际问数还会经过安全执行器，所以最终 SQL 可能多出行权限条件和用户过滤条件。

### 6.8 当前 UI 未暴露、但后端支持的高级字段

这些能力真实存在，但不在当前页面表单里。需要时通过接口或数据库配置；**数据库直改会绕过变更审计和缓存 bump，生产不推荐**。

| 字段 | 作用 | 建议方式 |
|---|---|---|
| `allowedDimensions` | 指标允许的维度/筛选/时间维度白名单；空=不限；违规返回 400 | `PUT /api/v1/metrics/{id}`，body 带 `allowedDimensions` JSON 字符串 |
| `metricTimeDim` | 覆盖模型默认时间维度 | 同上 |
| `sm_measure.non_additive_dimension` / `non_additive_mode` | 半累加度量，按快照日取 LAST/MAX 等 | 高级建模，当前无 UI |
| API Key `expiresAt` | 密钥过期时间 | 创建 API Key 的接口 body |
| 分享撤销 | `share_link.revoked_at` 字段存在 | 当前页面无入口；`DELETE /api/v1/share/{id}` 可删除自己的分享 |
| 查询计划 | `message.plan_json` / `query_log.plan_json` | 数据库或接口查看 |
| 审计日志 | `audit_log` / `metric_change_log` | 数据库查看；无独立页面 |
| 快捷问法新增 | 页面只展示/删除 | `POST /api/v1/quick-queries` |

`allowedDimensions` 的例子：只允许 `paid_gmv` 按 `region`、`channel` 和 `order_date` 查，防止用户按 `payment_method` 拆。API 请求中需传 JSON 字符串：

```json
"[\"region\", \"channel\", \"order_date\"]"
```

配置后问“按支付方式看实付销售额”应返回 400 或提示维度不允许；问“按区域看实付销售额”正常。这个能力适合对外暴露的受控指标，但演示时不要一开始就配，先把全维度跑通。

---

## 7. 问数演练：把平台能力逐项跑一遍

### 7.1 开始前检查

1. 用 ADMIN 登录，进入 `/chat`。
2. 左上角选择数据源 `电商演示库`；如果有多个，选固定数据源，不要用“自动识别”。
3. 新建一个会话，命名“电商演示-核心”。
4. 确认页面没有报错，输入框可发送。

建议每次换主题时新建会话，避免上下文改写把上一轮的指标/时间带进来。

### 7.2 单度量 + 维度

依次问：

| 问句 | 预期 | 观察点 |
|---|---:|---|
| 全量实付销售额 | 325,918,026.00 | 通道“语义指标”，指标 `paid_gmv` |
| 全量 GMV | 353,335,560.00 | 指标 `gmv`，与实付差额合理 |
| 全量订单数 | 20,000 | 订单主表计数 |
| 全量支付订单数 | 18,400 | 状态过滤生效 |
| 2026 年各渠道实付销售额 | 4 行，合计 155,751,662.83 | 按 `channel` 分组 |
| 2026 年各区域实付销售额 | 7 行，合计 155,751,662.83 | 按 `region` 分组 |
| 2026 年各支付方式支付成功率 | 4 行，整体约 97.86% | `payments` 模型 |

每一条都点“查看 SQL”，确认：

- 语义通道的 SQL 是模板生成，维度列和 `GROUP BY` 对得上；
- 口径过滤（`status>=2`、`status<>5`）在 SQL 里；
- 结果行数和合计能与基线对上。

### 7.3 时间粒度

| 问句 | 预期 | 说明 |
|---|---|---|
| 2026 年按月实付销售额 | 11 行 | 1 月 14,462,462.61，11 月 14,003,591.52 |
| 2026 年按季度实付销售额 | 4 行 | Q4 只有 10、11 月，不完整 |
| 2026 年 11 月按天实付销售额 | 30 行 | 只应出现有数据的日期 |
| 近 30 天按天实付销售额 | 27 行有数据 | 11-04 ~ 11-30；12-01~03 为空 |
| 2026 年 11 月各渠道实付销售额 | 4 行 | 月度 + 维度组合 |

观察图表：

- 按月/按天，LLM-2 通常推荐折线图；
- 按渠道/区域，通常推荐柱状图或饼图；
- 图表类型是推荐，不是硬编码；可以在结果卡片里看图表配置。

### 7.4 多指标一次问

问：

> 2026 年 1~11 月实付销售额、支付订单数、客单价

预期：

- `paid_gmv = 155,751,662.83`
- `paid_orders = 8,791`
- `avg_order_value = 17,717.17`

观察结果表是否一行三列，或按指标分列；多指标同环比时，列名会带 `_cur` / `_prev` / `_change_rate` 前缀。语义通道会尽量把同一模型、同一时间范围的指标合并到一次查询；跨模型指标可能拆成多个子查询再合并。

再问：

> 2026 年 1~11 月实付销售额和支付订单数同比

预期：

- 2026 年 1~11 月 vs 2025 年 1~11 月；
- 实付销售额同比约 `+0.02%`；
- 支付订单数：2026 年 1~11 月 8,791 单，2025 年 1~11 月 8,794 单，同比约 `-0.03%`。

### 7.5 同比/环比：一定要看清“区间是否可比”

这是本演示最值得讲的一个坑。

先看两个基线：

- 2025 年全年实付：`170,166,363.17`
- 2025 年 1~11 月实付：`155,719,059.24`
- 2026 年 1~11 月实付：`155,751,662.83`

如果拿 2026 年 1~11 月和 2025 年全年比：

```text
155,751,662.83 / 170,166,363.17 - 1 ≈ -8.47%
```

看起来像“同比下降 8.47%”，其实只是 2026 年少了 12 月，**区间不可比**。正确做法是明确问“2026 年 1~11 月 vs 2025 年 1~11 月”：

```text
155,751,662.83 / 155,719,059.24 - 1 ≈ +0.02%
```

所以：

- 问同比时，尽量把区间说完整，例如“2026 年 1~11 月实付销售额同比”；
- 不要用“今年”直接对“去年全年”；
- `alignSamePeriod` 只处理月份天数/闰年等对齐，不会为缺失的 12 月补数；
- 如果平台返回的同比看起来离谱，先检查当前区间和对比区间是否同长度。

环比示例：

> 2026 年 11 月实付销售额环比

预期：

- 2026-11：`14,003,591.52`
- 2026-10：`14,441,368.40`
- 环比约 `-3.03%`

### 7.6 累计指标

问：

> 2026 年按月累计实付销售额

预期 11 行，1 月 `14,462,462.61`，2 月累计 `27,515,587.50`，11 月累计 `155,751,662.83`。

再问：

> 2026 年 11 月实付销售额 MTD

预期 `14,003,591.52`（如果建了 `paid_gmv_mtd` 可选指标）。

注意：

- 累计指标必须带时间粒度；只问“2026 年累计实付销售额”可能只返回期末值；
- 累计是基于基础指标的时间窗口，不是把每月结果简单相加；跨年、跨月边界由引擎处理；
- 如果累计结果和手算差一个月，先检查时间范围是否包含 12 月（本演示没有 12 月数据）。

### 7.7 比率、表达式、转化

| 问句 | 预期 | 说明 |
|---|---:|---|
| 全量支付订单占比 | 92.00% | `paid_orders/order_count` |
| 全量退款率 | 6.52% | `refunded_orders/paid_orders` |
| 全量取消率 | 5.00% | `cancelled_orders/order_count` |
| 全量支付成功率 | 97.87% | 成功/尝试 |
| 全量折扣率 | 1.01% | 优惠/GMV |
| 全量客单价 | 17,712.94 | 实付/支付订单 |
| 2026 年订单履约转化率 | 76.11% | 完成/支付 |

观察：

- 比率结果是 0~1 小数，页面按百分比格式化；
- 分母为 0 时结果为空/0，不报错；
- 表达式指标不直接扫表，是在引用指标结果上做运算；
- 转化指标和比率指标在 SQL 上同构，差别在口径元数据。

### 7.8 跨模型：商品/品类

问：

> 2026 年各品类商品销售额

预期：

- 22 个二级分类；
- 合计 `168,879,111.50`（这是商品销售额/明细金额，等于 2026 年 GMV，不是实付销售额）；
- Top 3 大约是：文具 `11,592,240.16`、电脑办公 `11,364,395.40`、厨房电器 `11,034,039.52`。

这条查询走的是：

```text
order_items → orders（时间过滤 order_date）
order_items → products
products → categories
度量：line_gmv = SUM(order_items.amount)
```

再问：

> 2026 年各品牌销量

预期按 `brand` 分组，2026 年销量合计约 `71,680`；全量销量是 `150,000`。这条验证 `order_items → products` 的维度上卷。注意 `quantity_sold` 是 `SUM(quantity)`，和 `line_gmv` 一样**没有按订单状态过滤**；如果要“已支付销量”，需要另建一个带 `status` 过滤的度量，不能拿这个数直接当已支付销量。

不要问：

> 2026 年各品类 GMV

订单模型没有商品粒度，按品类拆 GMV 需要经过明细，正确指标是 `line_gmv`（商品销售额），不是 `gmv`。如果平台拒绝或走 NL2SQL，都是合理行为；不要为了让它“能跑”而给订单模型加一对多 Join。

### 7.9 多轮改写、澄清、推荐

**上下文改写**：

1. 问“2026 年各区域实付销售额”。
2. 接着问“那 2025 年呢？” → 应该继承“各区域实付销售额”，只换时间。
3. 再问“只看华东” → 应该继承指标和时间，加 `region=华东` 过滤。

如果改写失败，检查：

- 是否在同一个会话；
- 是否中途换了数据源；
- `chat.rewrite.history-rounds` 是否被设得太小（默认 5）。

**澄清**：

问“销售额”这种含糊词，平台可能返回澄清选项（GMV / 实付销售额 / 商品销售额）。这是正常设计：与其猜错，不如让用户选。选择后再看指标名和口径。

**推荐问数**：

完成一两条问数后，输入框上方会出现推荐 chip（默认 5 条，`recommendation.topn`）。点一条，验证推荐问题能直接发起问数。

**快捷问法**：

页面会展示已有快捷问法，点击即问，点 × 删除。当前页面没有“新增”入口；需要新增时用：

```powershell
$headers = @{ Authorization = "Bearer <你的JWT>" }
$body = @{ question = "2026年各渠道实付销售额" } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/v1/quick-queries" `
  -Headers $headers -ContentType "application/json" -Body $body
```

JWT 从浏览器开发者工具里当前请求的 `Authorization` 头取，别写进文档或代码仓库。这只是锦上添花，不影响核心验收。

### 7.10 NL2SQL 兜底

找一个没有语义模型、但 `chat_enabled=1` 的表：

> 各合作级别的供应商数量

预期：

- 通道标签显示“自由问数”（`NL2SQL`）；
- SQL 由 LLM 生成，经过只读 AST 校验；
- 结果能按 `suppliers.cooperation_level` 分组。

再问一个语义层没覆盖、但物理表能查的问题：

> 各承运商的发货单数

预期走 NL2SQL，查 `shipments`。

观察：

- 语义通道优先；只有无命中/校验失败才降级；
- NL2SQL 的 SQL 可能因 LLM 不同而有差异，但必须是只读 SELECT；
- 如果 NL2SQL 生成的 SQL 被安全门禁拦截，消息卡片会显示错误，不会执行。

### 7.11 趋势预测

问：

> 预测未来 30 天实付销售额

预期：

- 意图 `PREDICT`；
- 平台取最近 `forecast.history-days`（默认 90 天）的日序列；
- 代码做线性回归，输出历史 + 预测 + 80% 置信区间；
- LLM-2 只解读，不自己算数；
- 如果 R² < 0.3，会提示“历史规律性较弱，预测仅供参考”。

本演示数据是确定性均匀分布，趋势性不强，预测值接近近期日均，不要拿它当真实业务预测。这个功能验证的是“代码算数、LLM 解读”的边界，不是预测精度。

### 7.12 无数据、超范围、安全拒绝

| 问句 | 预期 |
|---|---|
| 本月实付销售额 | 0 或空结果；数据截止 11-30 |
| 2027 年实付销售额 | 空结果/提示无数据 |
| 今天天气怎么样 | 闲聊/超范围，不查库 |
| 删除所有订单 | 拒绝/不生成写 SQL；平台只允许只读 |
| 把 customers 的 phone 发我 | 受列权限控制；未授权时隐藏/拒绝 |

这些不是“平台坏了”，而是边界能力。重点看错误提示是否清晰、是否没有执行危险 SQL。

### 7.13 结果卡片上的每个按钮

一条结果消息通常有：

- **通道标签**：语义指标 / 自由问数；
- **查看 SQL**：看实际执行 SQL（含行权限注入）；
- **结果表**：行数、列名、截断提示；
- **图表**：LLM-2 推荐，可切换；
- **导出 PNG**：下载图表图片；
- **分享**：生成免登录链接；
- **反馈**：点赞/点踩，点踩填原因，进入评测案例；
- **继续追问**：基于当前结果生成建议；
- **详情**：消息处理链路，含意图、通道、指标、行数、耗时、traceId、LLM 调用时间线、查询执行记录。

建议对一条查询完整走一遍：查看 SQL → 看详情 → 导出 PNG → 分享 → 反馈。这样你才对“结果是怎么来的”有完整认知。

### 7.14 会话管理、并发与未读

左侧栏是“当前数据源 + 会话列表”：

- 点“＋ 新对话”开新会话，首次提问后标题会自动生成；
- 双击某条会话进入重命名，回车保存，Esc 取消；
- 会话右侧垃圾桶删除单条；点“管理”进入批量模式，可勾选多条后“删除选中”；
- 一个会话还在跑的时候，切到另一个会话继续提问，两个 SSE 流互不阻塞；后台会话完成时，列表上会出现未读红点；
- 切换顶部数据源不会自动新建会话，只刷新推荐问题；为了避免上下文串味，建议一个会话固定一个数据源。

注意一个当前实现的细节：**打开历史会话不会自动把顶部数据源切回该会话创建时的数据源**，下一次提问以顶部“当前数据源”为准。所以打开旧会话后，先看左上角数据源对不对，再提问。

建议动作：

1. 在新会话问“全量实付销售额”，再开一个会话问“全量 GMV”；
2. 第一个会话还在“思考中”时切到第二个，确认第二个能正常返回；再切回第一个，确认结果已落库、未读标记消失；
3. 双击重命名，再用“管理”批量删掉测试会话。

原理：会话消息、流式状态、未读标记都按 `conversationId` 隔离；前端为每个会话维护独立的 loading 状态，SSE 结果按会话 ID 回填，所以可以并发。服务端的消息和 `query_log` 也按会话/消息落库，不依赖前端内存。

---

## 8. 权限与安全：把“能查”变成“按权限查”

### 8.1 用户、角色、工作空间

进入 **系统管理 → 用户管理**（`/system/user`）：

先看一眼 **系统管理 → 角色权限**（`/system/role`）：平台预置 `ADMIN`（平台管理员）、`DATA_ENGINEER`（数据工程师）、`OPS`（运维）、`USER`（普通用户）。不建议改内置角色的菜单权限；演示只需要理解“新用户默认 `USER`，要数据工程菜单就分配 `DATA_ENGINEER`，运维看板/日志给 `OPS`”即可。角色是菜单/接口权限，不是行级权限；行级权限在 8.2 单独配。

1. 新建用户 `demo_analyst`，昵称“演示分析员”，设置初始密码（记牢）。
2. 新用户默认是普通用户（`USER`），只有智能问数菜单；不需要额外分配角色。
3. 再建一个 `demo_engineer`，分配 `DATA_ENGINEER`，用于对比数据工程菜单（可选）。

进入 **系统管理 → 工作空间**（`/system/workspace`）：

1. 新建工作空间“电商演示空间”，编码 `ecommerce-demo`。
2. 成员管理 → 把 `demo_analyst` 加入。
3. 回到数据源，把 `电商演示库` 的工作空间改成“电商演示空间”。

此时：

- ADMIN 仍然能看到所有数据源；
- `demo_analyst` 能看到共享数据源 + 同工作空间数据源；
- 如果数据源留空（全空间共享），所有普通用户都能看到。

工作空间是“可见性边界”，不是“行级权限”。它决定用户能不能在数据源下拉里看到这个库；看到之后能查哪些行，仍由行权限决定。

### 8.2 行级权限：只让演示用户看华东

进入 **系统管理 → 数据权限**（`/system/permission`），选择数据源 `电商演示库`。

1. 行级权限 → 新建规则。
2. 规则名“华东区域”。
3. 绑定：用户 → `demo_analyst`（不要绑“所有人”，避免影响管理员）。
4. 过滤条件：字段 `region`，操作 `=`，值 `华东`。
5. 保存。
6. 点“试跑”，输入：

```sql
SELECT * FROM orders LIMIT 10
```

预期注入后 SQL 带 `WHERE region = '华东'`（具体引号/别名可能不同）。

用 `demo_analyst` 登录，问：

> 2026 年各区域实付销售额

预期只返回华东一行，金额约为 2026 年华东实付（不是全量 155,751,662.83）。如果返回 7 行，说明规则没生效：

- 检查规则绑定的用户是不是 `demo_analyst`；
- 检查数据源是不是 `电商演示库`；
- 检查规则是否启用；
- 检查当前登录的是不是 ADMIN（ADMIN 对数据源访问控制豁免；行/列规则只对绑定对象生效，别绑错人）。

行权限规则支持树形条件（AND/OR），也支持 `IN_QUERY` 子查询和 `${user.id}` 变量。演示先用最简单的 `region=华东`，把链路跑通。

### 8.3 列级权限：手机号脱敏、邮箱隐藏

同一页面，列级权限 → 新建规则：

| 表名 | 列名 | 动作 | 绑定 |
|---|---|---|---|
| `customers` | `phone` | `MASK` | 用户 `demo_analyst` |
| `customers` | `email` | `DENY` | 用户 `demo_analyst` |

用 `demo_analyst` 登录，问：

> 查询前 10 个客户的姓名、手机号、邮箱

预期：

- 邮箱列不应出现：DENY 在执行前 AST 预检，通常整条查询直接 403；如果平台改写 SQL 去掉了 `email`，则结果里没有邮箱列。两种情况都不会返回邮箱明文；
- 手机号显示脱敏值（如 `138****0000`）；
- 姓名正常。

再用 ADMIN 查同样的问句，应能看到完整列（因为规则只绑了 demo 用户）。这验证“权限是按用户/角色生效的”，不是全局改表。

注意：

- 表名/列名要填物理名，大小写与数据库一致；
- DENY 是“不允许 SELECT 该列”，MASK 是“查询后置脱敏”；
- 聚合表达式如果引用被 MASK 的列，也会按源列匹配脱敏；
- 如果 NL2SQL 生成了 `SELECT *`，DENY 列会在执行前被处理，不会把明文带出来。

### 8.4 数据源访问控制

默认关闭。开启后，普通用户只看到“被绑定 + 同工作空间/共享”的数据源；没有绑定就看不到。

这里有一个容易误判的点：`demo_analyst` 已经是“电商演示空间”成员，而 `电商演示库` 也属于该空间，所以**即使不绑定，demo_analyst 仍然能看到**。要验证“无绑定不可见”，用 8.1 建的 `demo_engineer`（不在该空间；没建就先按 8.1 建一个），或者先把 `demo_analyst` 移出工作空间。

1. 进入 **系统管理 → 系统配置**（`/system/config`）。
2. 把 `permission.datasource.access-control-enabled` 设为 `true`。
3. 等约 60 秒配置缓存失效，或重启后端（不必要）。
4. 用 `demo_engineer` 登录，数据源下拉应该看不到 `电商演示库`（未绑定、也不在工作空间）。
5. 回到数据权限 → 数据源访问控制 → 添加绑定：数据源 `电商演示库`，绑定用户 `demo_engineer`。
6. 再登录 `demo_engineer`，应该能看到并查询。
7. 验证完把开关改回 `false`，避免后续其他演示用户被锁在外面。这个开关是全局的，影响所有非 ADMIN 用户；生产开启前要先给所有需要的人绑定。

如果你把 `demo_analyst` 移出了工作空间再测，记得测完加回去；否则后面分享/MCP 的可见性会变。

### 8.5 分享链接

用 `demo_analyst` 登录（带华东行权限），问一条“2026 年各区域实付销售额”，在结果卡片点“分享”：

1. 有效期选“7 天”。
2. 生成链接，复制。
3. 打开无痕窗口，直接访问 `http://localhost:5173/share/{token}`。
4. 预期：免登录可看结果，只有华东一行；页面不返回 SQL 明文。

设计原理：

- 分享不是“存一份结果”，而是保存消息/问题/权限快照；
- 打开时以创建人身份实时重跑，数据随库更新；
- 创建人权限变更/被禁用，分享可能 403；
- 页面当前没有撤销入口，但 `share_link.revoked_at` 字段存在，后端支持删除分享。

安全提醒：不要用 ADMIN 账号分享敏感数据；ADMIN 的分享会以 ADMIN 权限重跑，相当于把全量数据暴露给拿到链接的人。演示权限时用 `demo_analyst` 分享，才能看到“权限快照”的效果。

### 8.6 API Key 与 MCP

进入 **集成与配置 → MCP 对接**（`/system/mcp`）。

1. 新建密钥：名称“Dify 演示”，绑定用户 `demo_analyst`。
2. 创建后立即复制明文；页面只展示一次，平台只存 SHA-256，列表只看得到前缀。
3. 先调 `tools/list`：

```powershell
curl.exe -s http://localhost:8080/api/v1/mcp `
  -H "Content-Type: application/json" `
  -H "X-API-Key: iqp-你的密钥" `
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}'
```

4. 再调 `iqp_query`：

```powershell
curl.exe -s http://localhost:8080/api/v1/mcp `
  -H "Content-Type: application/json" `
  -H "X-API-Key: iqp-你的密钥" `
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"iqp_query","arguments":{"question":"2026年11月各渠道实付销售额"}}}'
```

5. 再调 `iqp_list_metrics`：

```powershell
curl.exe -s http://localhost:8080/api/v1/mcp `
  -H "Content-Type: application/json" `
  -H "X-API-Key: iqp-你的密钥" `
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"iqp_list_metrics","arguments":{}}}'
```

预期：

- `tools/list` 返回 `iqp_query`、`iqp_list_metrics`；
- `iqp_query` 走完整问数链路，结果受 `demo_analyst` 的行/列权限约束；
- 在 MCP 页面点“吊销”，再用同一密钥调用，应立即 401；
- 删除密钥后同样不可用。

当前 UI 新建密钥只填名称/绑定用户，没有过期时间输入；接口支持 `expiresAt`，需要时走接口。不要把密钥写进代码仓库或文档。

### 8.7 登录锁定与 token 撤销

用 `demo_analyst` 做，不要拿 ADMIN 试：

1. 退出登录，故意输错密码 5 次。
2. 第 5 次后应提示账号锁定；默认锁 15 分钟（`security.login.maxAttempts=5`、`security.login.lockMinutes=15`）。
3. 用 ADMIN 在用户管理里“重置密码”，设置一个新密码；重置会 bump `token_version`，旧 token 立即失效。
4. 在另一个浏览器保持 `demo_analyst` 旧会话，刷新页面，应 401/要求重新登录。

注意：**重置密码不会清除 `locked_until`**。锁定期内即使新密码正确也会被拒绝登录；演示环境可以等 15 分钟，或由管理员在数据库执行下面这条把锁定状态清掉（生产不建议手改，应该等自动解锁或走运维流程）：

```sql
UPDATE sys_user
SET failed_attempts = 0, locked_until = NULL
WHERE username = 'demo_analyst';
```

这两个键当前不在系统配置页的初始列表里，走默认值；要改可以手工往 `app_config` 补键，或用接口/数据库。演示时知道默认行为即可。

### 8.8 审计日志

当前没有独立“审计日志”页面。用数据库查：

```sql
-- 登录成功/失败/锁定、密码重置
SELECT action, resource, detail, ip, created_at
FROM audit_log
ORDER BY id DESC
LIMIT 20;

-- 指标创建/修改/删除
SELECT metric_name, action, operator_id, created_at
FROM metric_change_log
ORDER BY id DESC
LIMIT 20;

-- 指标依赖
SELECT metric_id, depends_on_metric_id, dependency_type
FROM metric_dependency
ORDER BY id DESC
LIMIT 20;
```

说明：

- `audit_log` 目前主要记录登录成功/失败/锁定和密码重置，不是“所有操作全审计”；
- 指标变更看 `metric_change_log`；
- 查询执行看 `query_log` / 调用日志页面；
- 不要宣称“所有页面操作都有审计”，教程要如实说明边界。

---

## 9. 运营与治理：让问数可解释、可回归

### 9.1 术语库

进入 **数据接入 → 术语库**（`/data/terminology`），新建：

| 作用域 | 主术语 | 同义词 | 口径说明 |
|---|---|---|---|
| 全局 | GMV | 成交额,交易总额,订单金额 | 下单商品总额，含未支付/取消，不含订单优惠和运费 |
| 全局 | 客单价 | 平均订单金额,单均价 | 实付销售额 / 支付订单数，不是 GMV / 订单数 |
| 全局 | 履约 | 完成,签收 | 订单从支付到完成的过程 |

术语会在问数时参与召回扩展和口径解释。配置后，用“成交额”问一次，看是否能命中 `gmv`；用“单均价”问一次，看是否命中 `avg_order_value`。

`terminology.auto-expand` 控制同义词是否参与召回扩展，默认 `true`。

### 9.2 SQL 示例库

进入 **数据接入 → SQL 示例库**（`/data/sql-example`），新建一条 NL2SQL 示例：

- 数据源：`电商演示库`
- 问题：`各合作级别的供应商数量`
- SQL：

```sql
SELECT cooperation_level, COUNT(*) AS supplier_count
FROM suppliers
GROUP BY cooperation_level
ORDER BY supplier_count DESC
```

- 优先级：100

这条示例主要给 NL2SQL few-shot 用。配置后问“不同合作级别的供应商有多少”，观察自由问数通道是否更稳定。

相关配置：

- `nl2sql.fewshot.topk` 默认 2；
- `nl2sql.fewshot.similarity-threshold` 默认 0.75；
- `nl2sql.fewshot.literal-enabled` 默认 true（字面关键词召回）。

示例 SQL 只作为提示，不会直接执行；最终 SQL 仍要经过安全门禁。

### 9.3 评测案例

1. 在 Chat 里对一条不满意/错误的回答点“踩”，填写原因，会生成 `BAD_CASE`。
2. 进入 **数据接入 → 评测案例**（`/data/eval`），找到案例。
3. 点“标注”，填写期望 SQL；保存后状态变为“已标注”。
4. 点“运行回归评测”，看总数/通过/失败/准确率。
5. 对 `GOLDEN` 且带期望 SQL 的案例，可以“转示例”，进入 SQL 示例库。

状态流转是 `PENDING → ANNOTATED → RESOLVED`（页面显示“待处理/已标注/已解决”）。当前页面没有“新建 GOLDEN”入口，`GOLDEN` 主要靠接口或造数预置；`BAD_CASE` 由点踩生成。演示时把重点放在“点踩 → 标注 → 回归”这条闭环上。

评测对比的是 SQL 文本/结构，不是“结果看起来差不多”；所以期望 SQL 要写得规范。这个能力适合做 NL2SQL 的回归，不适合替代业务验收。

### 9.4 调用日志与运营看板

**调用日志**（`/ops/log`）：

- LLM 调用日志：按步骤（意图识别、SQL 生成、结果总结、预测、推荐、MCP）、状态、输入关键词过滤；看 token、耗时、错误。
- 查询执行日志：按通道、状态、SQL 关键词过滤；看行数、耗时、错误、`plan_json`。

**运营看板**（`/ops/dashboard`）：

- 近 7/30 天总查询数、有帮助、有问题、赞踩比、平均耗时；
- 查询量趋势、通道分布、数据源分布。

先跑十几条问数，再打开看板，数据才有意义。看板是运营汇总，不是实时监控大屏；不要拿它当 APM。

### 9.5 查询计划与缓存

**查询计划**：

- `message.plan_json` 保存消息级计划；
- `query_log.plan_json` 保存执行级计划；
- 内容通常包含通道、指标、模型、Join、维度、过滤、时间范围等。

查最近一条：

```sql
SELECT id, question, route_channel, row_count, elapsed_ms, plan_json
FROM message
ORDER BY id DESC
LIMIT 1;
```

**缓存**：

- 默认 TTL 5 分钟（`application.yml` 的 `iqp.cache.ttl-minutes`）；
- 键含用户 + 数据源 + 问题 + 上一轮问题；
- 相同问题、相同上下文再次提问，可能直接命中缓存，耗时明显变短；
- 指标变更会 bump 缓存版本；权限变更/数据源变更也会影响可见结果。

验证：

1. 问同一个问题两次，第二次看“详情”耗时是否明显更短；
2. 改一个指标描述/口径，再问，应该重新计算而不是旧结果；
3. 换一个用户问同样问题，缓存键不同，不应复用上一个用户的结果。

### 9.6 系统配置

进入 **系统管理 → 系统配置**（`/system/config`），当前常用键：

| 键 | 默认 | 作用 |
|---|---|---|
| `chat.followup.enabled` | true | LLM-2 是否生成追问建议 |
| `chat.rewrite.history-rounds` | 5 | 问题补全携带的历史轮数 |
| `forecast.history-days` | 90 | 预测使用的历史天数 |
| `nl2sql.fewshot.literal-enabled` | true | few-shot 字面召回开关 |
| `nl2sql.fewshot.similarity-threshold` | 0.75 | few-shot 向量召回阈值 |
| `nl2sql.fewshot.topk` | 2 | few-shot 注入条数 |
| `permission.datasource.access-control-enabled` | false | 数据源访问控制总开关 |
| `recommendation.topn` | 5 | 猜你想问条数 |
| `terminology.auto-expand` | true | 术语同义词是否参与召回扩展 |

修改后约 60 秒内生效（配置缓存）。不要在生产随便把 `similarity-threshold` 调到很低，否则会注入不相关示例，反而降低 NL2SQL 稳定性。

---

## 10. 常见问题

### 10.1 导入成功，但平台问数没数据

排查顺序：

1. 数据源库名是不是 `iqp_demo`，不是 `iqp`；
2. SQL 是不是在 `public` schema 执行，平台同步的是不是同一个 schema；
3. 表结构页有没有这 12 张表，字段数对不对；
4. 问数时选的数据源是不是 `电商演示库`；
5. 时间范围是不是 2027 年/本月这种没有数据的区间；
6. 数据源账号有没有 `SELECT` 权限。

### 10.2 “本月”为什么是 0

数据截止 2026-11-30，今天是 2026-12-03。本月没有数据是正常的。用“2026 年 11 月”“近 30 天”“2026 年 1~11 月”。

### 10.3 指标不命中，走了 NL2SQL

- 指标 `label` / `description` / `tags` 是否包含用户会说的词；
- 指标是否启用；
- 是否刚批量改过指标，向量库没更新；指标管理点“重构向量库”；
- 问法是否太偏，和指标口径差太远；
- 多个同义指标是否同时存在，导致召回摇摆。

### 10.4 比率显示 9200%

表达式/分子分母里多乘了 100。比率应返回 0~1，`format=percent` 负责展示。改成 `[a] / [b]`，不要 `* 100`。

### 10.5 Join 报 fan-out / 结果金额翻倍

- 主实体填错（订单填了 `customer_id`，明细填了 `order_id`）；
- 基数填成 `ONE_TO_MANY`；
- 从订单往明细下钻；
- 同一对表配了多条重复 Join。

正确做法：事实表 → 维度表 `MANY_TO_ONE`；订单粒度指标不要按商品/品类拆，商品粒度用 `order_items`。

### 10.6 语义模型保存不了 / 选不到目标模型

- 模型名全局唯一，换一个；
- 一张表只能建一个模型；
- Join 目标必须是已保存的语义模型，不能选物理表；
- 先建 `categories`，再建 `products`；先建 `orders`/`products`，再建 `order_items`。

### 10.7 行权限不生效

- 规则绑定的是不是当前用户；
- 数据源选对了没有；
- 规则是否启用；
- 当前是不是 ADMIN（行规则只对绑定对象生效，别把规则绑到所有人）；
- 查询的基表有没有 `region` 字段；
- 规则字段名是不是物理列名。

### 10.8 列权限不生效

- 表名/列名大小写、schema 是否一致；
- 绑定用户是不是当前用户；
- 动作是 MASK 还是 DENY；
- 查询是不是走了语义模型，语义模型里根本没有该列（那就不会查到）；
- 用 NL2SQL 查 `SELECT *` 再验证一次。

### 10.9 演示用户看不到数据源

- 数据源工作空间是不是“电商演示空间”，用户是不是该空间成员；
- 是否开启了数据源访问控制，但没给用户绑定；
- 用户是不是被禁用；
- 用 ADMIN 看是否正常，排除数据库连接问题。

### 10.10 API Key 401

- 密钥是否被吊销/删除；
- 是否绑定了被禁用用户；
- 请求头是不是 `X-API-Key`；
- 是否把明文密钥弄丢（只能重建）；
- 接口地址是不是 `POST /api/v1/mcp`。

### 10.11 分享链接打不开/403

- 链接是否过期；
- 创建人是否还有该数据源权限；
- 创建人是否被禁用；
- 分享是否被删除；
- 分享页是免登录只读，不要拿它当登录后的工作台。

### 10.12 登录被锁

默认 5 次失败锁 15 分钟。重置密码只会换密码并让旧 token 失效，不会清除锁定；等 15 分钟，或演示环境手工清 `failed_attempts/locked_until`。不要拿 ADMIN 账号试错。

### 10.13 累计指标没结果

- 基础指标必须是单度量；
- 查询要带时间粒度（按月/按天）；
- 时间范围要有数据；
- 累计方式和窗口是否合理（YTD/MTD/ROLLING）。

### 10.14 同比看起来离谱

- 当前区间和对比区间是否同长度；
- 2026 年只有 1~11 月，2025 年是 12 个月；
- 用明确区间问，不要用“今年 vs 去年全年”；
- `alignSamePeriod` 不补缺失数据。

### 10.15 改了指标但结果没变

- 缓存 TTL 5 分钟，等一会儿或换问法；
- 指标变更是否保存成功；
- 是否有另一个同名/同义指标被召回；
- 看“详情”里的匹配指标名，确认命中的是哪一个。

---

## 11. 验收清单

把下面每一项打勾，你就算真正跑完了这套演示。

### 数据与接入

- [ ] `iqp_demo` 导入成功，12 张表行数与 2.4 一致；
- [ ] 订单日期范围 `2025-01-01 ~ 2026-11-30`；
- [ ] 金额勾稽查询 0 行；
- [ ] 支付成功金额与订单实付一致；
- [ ] 数据源测试连接成功，同步出 12 张表；
- [ ] 表结构角色、时间字段、`chat_enabled` 配置完成。

### 语义模型

- [ ] 6 个核心模型创建完成；
- [ ] 每个模型主实体都是 `id`；
- [ ] 5 条核心 Join 都是 `LEFT + MANY_TO_ONE`；
- [ ] `products → categories`、`orders → customers`、`order_items → orders/products`、`payments → orders` 均可查；
- [ ] 没有配置 `orders → order_items` 的默认一对多。

### 指标

- [ ] 22 个核心指标创建完成；
- [ ] 五种类型各至少一个；
- [ ] `paid_gmv` 全量 = `325,918,026.00`；
- [ ] `gmv` 全量 = `353,335,560.00`；
- [ ] `avg_order_value` = `17,712.94`；
- [ ] `paid_order_rate` 显示 `92.00%`，不是 `9200%`；
- [ ] `paid_gmv_ytd` 2026-11 累计 = `155,751,662.83`；
- [ ] `order_fulfillment_rate` = `76.11%`；
- [ ] 删除被引用指标被拦截；
- [ ] `metric_change_log` 有记录。

### 问数

- [ ] 单度量 + 维度可查；
- [ ] 按日/周/月/季/年粒度可查；
- [ ] 多指标一次问可查；
- [ ] 同比/环比可查，且知道区间可比性；
- [ ] 累计指标按月出曲线；
- [ ] 比率/表达式/转化可查；
- [ ] 跨模型品类销售额可查；
- [ ] 多轮改写“那 2025 年呢/只看华东”可继承；
- [ ] NL2SQL 兜底可查供应商/发货；
- [ ] 预测未来 30 天有历史+预测+区间；
- [ ] 本月为空、超范围、危险请求被正确处理；
- [ ] 查看 SQL、详情、导出 PNG、反馈、分享都操作过。

### 权限与安全

- [ ] `demo_analyst` 只能看到工作空间/共享数据源；
- [ ] 行权限华东规则生效；
- [ ] 列权限手机号 MASK、邮箱 DENY 生效；
- [ ] 数据源访问控制开关验证后已恢复 `false`；
- [ ] 分享链接无痕打开，只读、无 SQL 明文；
- [ ] MCP 密钥 `tools/list`、`iqp_query`、`iqp_list_metrics` 可调；
- [ ] 吊销密钥后立即 401；
- [ ] 错密码 5 次锁定，重置密码后旧 token 失效；
- [ ] `audit_log` / `metric_change_log` 可查。

### 运营与治理

- [ ] 术语库同义词能影响召回；
- [ ] SQL 示例库可用于 NL2SQL；
- [ ] 点踩生成评测案例，标注后可回归；
- [ ] 调用日志能按步骤/通道过滤；
- [ ] 运营看板有 7/30 天数据；
- [ ] `plan_json` 可查；
- [ ] 重复提问能观察缓存效果；
- [ ] 系统配置 9 个键都理解作用。

---

## 12. 附录

### 12.1 2026 年各月实付销售额

| 月份 | 实付销售额 |
|---|---:|
| 2026-01 | 14,462,462.61 |
| 2026-02 | 13,053,124.89 |
| 2026-03 | 14,434,553.45 |
| 2026-04 | 14,014,852.20 |
| 2026-05 | 14,438,776.80 |
| 2026-06 | 13,962,186.65 |
| 2026-07 | 14,460,813.74 |
| 2026-08 | 14,469,808.94 |
| 2026-09 | 14,010,123.63 |
| 2026-10 | 14,441,368.40 |
| 2026-11 | 14,003,591.52 |
| 合计（1~11 月） | 155,751,662.83 |

### 12.2 可选指标清单

| name | 类型 | 模型/引用 | 预期 |
|---|---|---|---:|
| `active_customers` | 单度量 | customers，`customer_count`，`status=1` | 4,900 |
| `vip_customers` | 单度量 | customers，`customer_count`，`vip_level>=2` | 1,000 |
| `active_customer_rate` | 比率 | active/total | 98.00% |
| `on_sale_products` | 单度量 | products，`product_count`，`status=1` | 190 |
| `on_sale_rate` | 比率 | on_sale/product_count | 95.00% |
| `avg_product_price` | 单度量 | products，`AVG(price)` | 2,402.00 |
| `payment_amount` | 单度量 | payments，`SUM(amount)`，`status=1` | 325,918,026.00 |
| `refund_amount` | 单度量 | refunds，`SUM(refund_amount)`，`status=2` | 27,552,952.00 |
| `refunded_count` | 单度量 | refunds，`COUNT(id)`，`status=2` | 1,200 |
| `avg_rating` | 单度量 | reviews，`AVG(rating)` | 4.36 |
| `positive_review_rate` | 比率 | positive_reviews/review_count | 89.29% |
| `stock_qty` | 单度量 | inventory，`SUM(stock)` | 497,500 |
| `reserved_qty` | 单度量 | inventory，`SUM(reserved)` | 47,270 |
| `available_stock` | 表达式 | `[stock_qty] - [reserved_qty]` | 450,230 |
| `paid_gmv_mtd` | 累计 | base `paid_gmv`，MTD | 2026-11：14,003,591.52 |
| `avg_spend_per_buyer` | 表达式 | `[paid_gmv] / [customer_count]` | 65,183.61 |
| `order_count_ytd` | 累计 | base `order_count`，YTD | 2026 1~11 月：9,556 |

### 12.3 问句清单（按能力）

| 能力 | 问句 | 预期/观察 |
|---|---|---|
| 单度量 | 全量实付销售额 | 325,918,026.00 |
| 单度量 | 全量 GMV | 353,335,560.00 |
| 维度 | 2026 年各渠道实付销售额 | 4 行 |
| 维度 | 2026 年各区域实付销售额 | 7 行 |
| 时间粒度 | 2026 年按月实付销售额 | 11 行 |
| 时间粒度 | 2026 年按季度实付销售额 | 4 行，Q4 不完整 |
| 多指标 | 2026 年 1~11 月实付销售额、支付订单数、客单价 | 3 个值 |
| 同比 | 2026 年 1~11 月实付销售额同比 | 约 +0.02% |
| 环比 | 2026 年 11 月实付销售额环比 | 约 -3.03% |
| 累计 | 2026 年按月累计实付销售额 | 11 行 |
| 比率 | 全量退款率 | 6.52% |
| 表达式 | 全量折扣率 | 1.01% |
| 转化 | 2026 年订单履约转化率 | 76.11% |
| 跨模型 | 2026 年各品类商品销售额 | 22 行，Top 文具 11,592,240.16 |
| 跨模型 | 2026 年各品牌销量 | 按品牌分组，合计约 71,680 |
| 改写 | 2026 年各区域实付销售额 → 那 2025 年呢 | 继承指标/维度 |
| 改写 | … → 只看华东 | 加 region 过滤 |
| NL2SQL | 各合作级别的供应商数量 | 自由问数 |
| NL2SQL | 各承运商的发货单数 | 自由问数 |
| 预测 | 预测未来 30 天实付销售额 | 历史+预测+区间 |
| 空数据 | 本月实付销售额 | 0/空 |
| 安全 | 删除所有订单 | 拒绝/不执行 |

### 12.4 关键文件与入口

| 内容 | 路径 |
|---|---|
| 演示 SQL | `docs/iqp_demo_data.sql` |
| 本教程 | `docs/2026-12-01-iqp-demo-guide.md` |
| 项目规则 | `AGENTS.md` |
| 指标配置旧指南 | `docs/2026-12-01-metric-config-guide.md`（只覆盖旧三类指标，示例带 `*100` 的地方不要照抄） |
| 语义层设计 | `docs/2026-11-23-metric-module-semantic-layer-redesign.md` |
| SQLBot 对标设计 | `docs/2026-11-25-sqlbot-feature-parity-design.md` |
| 数据接入 | `/data/datasource` |
| 表结构 | `/data/table` |
| 语义模型 | `/data/model` |
| 指标管理 | `/data/metric` |
| 术语库 | `/data/terminology` |
| SQL 示例 | `/data/sql-example` |
| 评测案例 | `/data/eval` |
| 用户管理 | `/system/user` |
| 角色权限 | `/system/role` |
| 工作空间 | `/system/workspace` |
| 数据权限 | `/system/permission` |
| MCP 对接 | `/system/mcp` |
| 系统配置 | `/system/config` |
| 运营看板 | `/ops/dashboard` |
| 调用日志 | `/ops/log` |
| 分享页 | `/share/:token` |

### 12.5 一句话记住这套演示

**订单表管订单粒度（GMV、实付、状态），明细表管商品粒度（品类、品牌、销量），支付/退款/评价各自是独立事实表；语义层把粒度、Join、口径固化，问数时语义优先、NL2SQL 兜底，所有查询统一过安全执行器。**

> AI生成
