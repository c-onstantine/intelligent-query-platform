# 智能问数平台整改计划（2026-12-02）

> 范围：指标语义层 + 后端全模块 + 前端全页面。
> 依据：当前代码快照（`iqp-backend` / `iqp-frontend`），行号为当前版本，改动后会漂移，以方法名为准。
> 验收口径：遵循项目约定，后端 `mvn compile`、前端 `npm run build` 通过即视为完成；SQL 生成类改动额外做 SQL 快照人工核对，不启动服务、不连库。

## 一、结论

问题共 **42 项**：P0 12 项、P1 16 项、P2 14 项。

最需要正视的不是"指标分三类对不对"，而是三类问题：

1. **会静默算错数**：多表 fan-out、整数除法、半累加指标，三者都不会报错，只会给出看起来正常的错数。
2. **会拖垮服务**：问数主链路把 LLM 调用包在数据库事务里，20 个并发就能占满连接池；SSE 实际是同步执行。
3. **有真实越权口**：试算接口不校验数据源可见性，分享接口不校验消息归属，SQL 网关对表函数放行。

建议按 P0 → P1 → P2 三个迭代推进，P0 阶段不做新功能。

## 二、严重度定义

| 级别 | 定义 | 处理要求 |
|---|---|---|
| P0 | 产出错误数据、可越权、可导致服务不可用 | 立即修，合并前必须有针对性验证 |
| P1 | 高频功能缺失、安全加固、明显体验缺陷 | 本季度内完成 |
| P2 | 性能、可维护性、治理与体验优化 | 排入后续迭代 |

---

## 三、P0：正确性与越权（12 项）

### P0-1 join 方向反转生成错 SQL

- **证据**：`MetricQueryEngine#buildJoinPlan`（约 748–758 行）。BFS 走到边的右端时，`other` 取左端模型、别名挂在左端，但 `FROM` 追加的仍是 `tableRef(rightModel)`。
- **影响**：边声明为 `orders → customers`、查询从 `customers` 起算时，SQL 里 `customers` 表挂了 `orders` 的别名，ON 引用的别名不存在，直接报错；同一份 join 配置只有从固定根表查才正常。
- **修复**：追加改为 `tableRef(otherModel)`；ON 两侧统一从 `aliases` 取；`buildJoinPlan` 增加"边方向与遍历方向无关"的断言。
- **验收**：同一条 join，分别以左右两端模型为根生成 SQL，两段 SQL 均可解析、表别名与实际表名一致。

### P0-2 多表 join 无基数，金额被放大（fan-out / 笛卡尔积）

- **证据**：`SmJoinEntity` 只有 `joinType`，无 1:1 / 1:N / N:1；`buildJoinPlan` 把所有模型平铺进一个 `FROM` 后直接 `SUM`；`semantic_model.primary_entity` 字段存在但引擎未使用。
- **影响**：订单 1:N 订单明细时，`SUM(orders.amount)` 按明细行数重复累加；GMV 与退款额两个事实表按日期同查时交叉相乘，两个数一起虚高。这是最危险的一类问题——不报错。
- **修复**：
  1. `sm_join` 增加 `relationship`（MANY_TO_ONE / ONE_TO_MANY / ONE_TO_ONE），保存时由用户声明并做一致性校验；
  2. 查询计划改为两阶段：每个指标先在自己事实表 grain 上聚合成子查询/CTE，维度侧先去重，再按维度 join；
  3. 过渡期兜底：检测到指标位于 `ONE_TO_MANY` 的错误侧时 **直接拒绝查询并提示**，宁可失败不可错数。
- **验收**：订单/明细、订单/退款两组用例，聚合值与单表手算一致；错误侧查询返回明确业务异常。
- **工作量**：3–5 人日（两阶段计划是大改，建议单独分支）。

### P0-3 PostgreSQL 系下比率与变化率恒为 0 或 1

- **证据**：`RATIO` 生成 `COUNT(...) / NULLIF(COUNT(...),0)`（约 504、512 行）；变化率 `(cur - prev) / prev`（233–235 行）。PG / GaussDB / Kingbase 中 `bigint / bigint` 是整数除法。
- **影响**："活跃用户占比"稳定返回 0 或 1；"订单数同比"小幅度变化返回 0。MySQL 数据源上完全看不出来，属于典型的跨库隐性错误。
- **修复**：抽 `DialectHints.divide(numerator, denominator)`，统一 `CAST(... AS NUMERIC)` 或乘 `1.0`；RATIO、变化率、DERIVED 的 `/` 全部走该方法。
- **验收**：`COUNT/COUNT` 生成含 `CAST` 的 SQL；`3/8` 返回 0.375。

### P0-4 RATIO 互引栈溢出 + 侧筛选校验口径不一致

- **证据**：`resolveRatio` 每侧 `new LinkedHashSet<>()`（约 490–516 行），环检测只覆盖 DERIVED；`MetricController#validateSideFilters`（约 336 行）用 `refMetric.getModelId()`，引用 RATIO/DERIVED 时为 null，报"模型不存在"；引擎 `withFilters` 报"不是单度量指标"。
- **影响**：A↔B 互引在查询时 StackOverflow（HTTP 500）；同一份配置在保存期与查询期给出两种不同的错误信息。
- **修复**：环检测集合贯穿分子/分母递归；保存期统一走同一个 `MetricValidator`（类型、引用、环、侧筛选、数据源一致性），错误信息只保留一套；侧筛选明确限定 SIMPLE，UI 同步限制可选项。
- **验收**：互引在保存时被拒；引用非 SIMPLE 加侧筛选返回同一条可读错误。

### P0-5 问数主链路长事务，连接池易耗尽

- **证据**：`ChatService#askCore` 标注 `@Transactional`（120–121 行），事务内包含 1 次 embedding、LLM-1、目标库查询、LLM-2，单次可达 60–180 秒；平台库 Hikari `maximum-pool-size: 20`。
- **影响**：20 个并发问数即占满平台库连接，管理页、登录、埋点写入全部排队；LLM 抖动时连接被长时间占用。另外 `askStream` 直接调用 `askCore`（同类自调用），事务实际不生效，两条链路行为不一致。
- **修复**：移除 `askCore` 上的事务，把"写用户消息""写助手消息""更新会话标题"拆成独立 `@Transactional(REQUIRES_NEW)` 的小方法；LLM 与目标库查询一律在事务外。
- **验收**：并发 20 次问数期间，`/api/v1/users` 等管理接口 P95 不受影响；事务只覆盖单条 insert。

### P0-6 SSE 实际同步执行 + 前端超时重发导致重复执行

- **证据**：`ChatController#askStream`（93–101 行）在请求线程里直接调用 `chatService.askStream`，无异步执行器；`Chat.vue`（455–466、495–540 行）120 秒 abort 后自动回退同步接口重发。
- **影响**：progress 事件实际在全部完成后才一起到达，失去流式意义，且长时间占用 Tomcat 线程；超时回退会再跑一遍完整链路，产生两条用户消息、两条助手消息、双倍 token 成本。
- **修复**：
  1. 后端用有界线程池执行，显式传递 `SecurityContext` 与 `TraceContext`，`SseEmitter` 超时与 LLM 超时对齐；
  2. 前端 abort 后不再自动重发，改为提示"可重试"，或带 `requestId` 由后端做幂等（同一 requestId 直接返回已有结果）。
- **验收**：progress 首个事件在 1 秒内到达；120 秒中断后不产生重复消息。

### P0-7 缓存命中会串会话、丢消息

- **证据**：`CacheService` 缓存了 `conversationId / userMessageId / assistantMessageId`（60–63 行）；`ChatService` 命中后直接 `return cached`（129–134 行），跳过了用户消息落库；缓存 key 用 `question.hashCode()`（92–95 行）。
- **影响**：同一问题第二次提问时，前端拿到的 `conversationId` 是旧会话，界面直接跳回历史会话；本轮问答不落库，刷新后消失；两个不同问题 hashCode 碰撞会返回别人的答案；命中缓存不写 `query_log`，审计缺失。
- **修复**：缓存只存可复用结果（sql/params/columns/rows/summary/chart），不存会话与消息 id；命中后照常落库并生成新 traceId；key 改为 `SHA-256(userId|dsId|question)`；指标、权限、行规则变更时 bump 缓存版本。
- **验收**：同一问题在两个会话各问一次，两个会话都有完整两轮；`query_log` 有两条记录。

### P0-8 并发信号量会过释放

- **证据**：`ConcurrencyLimiter#acquire` 在超限时抛异常（28–30 行），`ChatService` 的 `finally` 无条件 `release`（250 行）。
- **影响**：每触发一次限流，许可就多加一个，限流阈值逐次失效，最终等于没有限流。
- **修复**：`acquire` 返回 lease 或布尔值，`finally` 只在成功获取时释放；`userPermits` 增加空闲用户清理。
- **验收**：连续触发限流 10 次后，第 11 次仍被正确拒绝。

### P0-9 试算接口可越权访问数据源

- **证据**：`QueryController#query`（46–58 行）只校验数据源存在，未校验 `visibleDatasourceIds`。
- **影响**：任何拥有 `data:metric` 权限的用户，传入未授权数据源 id 即可执行该库指标查询；行权限仍生效，但没有行规则的库等于全量可见。
- **修复**：抽出 `DatasourceAccessGuard.requireVisible(userId, dsId)`，问数、试算、分享、MCP、推荐统一调用。
- **验收**：无权限数据源试算返回 403。

### P0-10 分享创建与图片导出存在 IDOR

- **证据**：`ShareController#create`（75–97 行）只校验 message 存在，不校验归属；`exportImage`（207–240 行）同样不校验；`viewCount` 读改写（143–144 行）。
- **影响**：A 可以把 B 的消息 id 生成分享链接，读取 B 的问题、结论、图表配置；任意登录用户可向任意消息挂图片；并发访问丢计数。
- **修复**：创建/导出前校验 `message.conversationId` 属于当前用户；`viewCount` 改原子 `UPDATE ... SET view_count = view_count + 1`；导出增加大小上限与 PNG 魔数校验（现在只看 MIME 前缀）。
- **验收**：跨用户创建分享、导出图片均返回 403。

### P0-11 SQL 安全网关可被表函数绕过

- **证据**：`SqlSecurityGate#validateFrom`（139–152 行）只处理 Table / 子查询 / VALUES，其他类型静默返回；`validateSelect` 对未知 `Select` 子类（94–99 行）直接 return，不校验查询体；函数黑名单（199–208 行）缺 `pg_ls_dir`、`pg_stat_file`、`pg_terminate_backend`、`set_config`、`lo_create` 等。
- **影响**：`SELECT * FROM pg_ls_dir('/')`、`FROM generate_series(...)`、以及未知 Select 子结构可以绕过表白名单与只读校验，取决于目标库权限，存在读文件、探测系统表的可能。
- **修复**：`validateFrom` 与 `validateSelect` 改为**默认拒绝**（未识别类型直接抛异常）；FROM 只允许 Table 与 SELECT 子查询；函数改为白名单（聚合/字符串/日期/数学），或至少补齐 PG 危险函数族并禁止 `pg_catalog.` 前缀调用。
- **验收**：上述四类 SQL 全部被拒；正常业务 SQL 不受影响。

### P0-12 NL2SQL 无行数上限，全量结果入内存

- **证据**：`Nl2SqlService#generate` 生成后未追加 LIMIT；`TargetQueryExecutor#execute` 用 `queryForList` 全量拉取，仅靠 `setMaxRows(100000)` 截断；`countExceeds` 方法无人调用。
- **影响**：LLM 生成无 LIMIT 的大表查询时，数据库先算全量、驱动再拉 10 万行到 JVM，容易 OOM 或拖慢目标库；`max-rows` 配成 10 万本身也偏大。
- **修复**：不是无差别加 LIMIT，按查询形态分治（见下表）；超限在结果里返回 `truncated=true`，LLM-2 与前端据此措辞，不能把截断后的行数说成"共 N 行"；`countExceeds` 只在用户显式要总数时基于**未截断**的原始 SQL 执行。
- **验收**：纯聚合 SQL 不被加 LIMIT；明细 SQL 自动补 `LIMIT n+1` 并正确标记截断；需要总数时返回的是真实总数。

| 查询形态 | 是否加 LIMIT | 说明 |
|---|---|---|
| 纯聚合（`SELECT COUNT(*)/SUM(...)`，无 GROUP BY） | 不加（或 `LIMIT 1` 兜底） | 结果天然一行，加与不加数值不变 |
| 分组聚合（`GROUP BY` 维度） | 可选高上限（如 5000） | 行数取决于维度基数；截断必须提示 |
| TopN（已有 `ORDER BY ... LIMIT k`） | 保留原值，取 `min(k, 上限)` | 不能覆盖业务语义 |
| 明细（无聚合） | 加 `LIMIT n+1` | 多取 1 行判断"是否还有更多" |
| 明细 + 需要总数 | `COUNT(*) OVER()` 或二次 count | 默认关闭，按需触发，带独立超时 |

---

## 四、P1：能力补齐与安全加固（16 项）

### 语义层能力

| 编号 | 问题 | 证据 | 修复要点 |
|---|---|---|---|
| P1-1 | 无时间粒度，问不了"按月/按周" | `QueryRequest` 只有 `timeDim`；`ChatService` 从未设置 `timeDim`；全仓库无 `DATE_TRUNC` | 增加 `metric_time` 虚拟维度 + `granularity`（day/week/month/quarter/year），按方言编译；LLM-1 输出粒度并透传 |
| P1-2 | 缺累计、转化、占比三类高频指标 | 仅 SIMPLE/RATIO/DERIVED | 增加 CUMULATIVE（MTD/YTD/滚动窗口）与 CONVERSION（实体 + 时间窗）；占比用 `grain keep_only` 或 RATIO 模板 |
| P1-3 | 半累加指标会算错，单位不展示 | `sm_measure.non_additive`、`unit` 已落库但引擎未读取 | 引擎按 `non_additive_dimension` 取期末值/首值；输出带 `unit`、精度、百分比格式给 LLM-2 与前端 |
| P1-4 | DERIVED 表达力不足，文档与实现不一致 | 仅 `+ - * /` 与数字；`docs/2026-12-01-metric-config-guide.md` 4.3 示例 6 写"展开为子查询"，实际内联 | 支持 `ROUND/ABS/GREATEST/LEAST`、常量、除法保护；修正文档 |
| P1-5 | 指标没有可用维度范围 | 引擎接受 involved 模型任意维度 | 指标增加 `allowed_dimensions`（空=全部），超范围直接拒绝，避免无意义组合 |
| P1-6 | 保存期不试编译 | `MetricController` 保存只做字段校验 | 保存时执行一次 `build(limit=0)` 静态校验，把错误前移到配置期 |
| P1-7 | 同环比只支持单指标、无同期对齐 | `MetricQueryEngine` 131–133 行限制单指标；月份整体平移 | 支持多指标同环比；增加"同期对齐"（本月 1–12 号对比上月 1–12 号）选项；`2/29` 做边界处理 |

### 安全与权限

| 编号 | 问题 | 证据 | 修复要点 |
|---|---|---|---|
| P1-8 | 列 DENY 只能后置删除，可用 WHERE 侧信道推断 | `SecurityQueryExecutor` 78–108 行执行后才脱敏 | 生成/校验阶段识别被 DENY 列，出现即拒绝；MASK 保留原类型（数值不转字符串） |
| P1-9 | 行权限注入用裸列名，别名场景失效 | `RowFilterInjector#injectPlain` 直接 AND 条件 | 按主表别名重写条件列（`t0.department`）；无法定位别名时 fail-closed 并给出可读错误 |
| P1-10 | 登录无频率限制，JWT 无法撤销 | `AuthController#login` 44–59 行；`JwtService` 无黑名单/版本号 | 增加失败计数与锁定（`sys_user.failed_attempts/locked_until`）；JWT 加 `token_version`，改密/禁用即失效；登录审计 |
| P1-11 | 业务异常统一返回 HTTP 200 | `GlobalExceptionHandler#handleBiz` 无 `@ResponseStatus` | 按 `BizException.code` 映射 HTTP 状态；前端 401 统一跳登录；补齐参数缺失、JSON 解析、唯一键冲突的处理器 |
| P1-12 | API Key 泄露哈希、无过期、可绑任意用户 | `ApiKeyController#list` 返回实体（含 `keyHash`）；创建无过期时间；`userId` 不校验 | 出参改 DTO（只回 prefix/状态/最后使用）；增加 `expires_at`；禁止绑定 ADMIN，除非当前用户是 ADMIN |
| P1-13 | 用户接口返回密码哈希 | `UserAdminController#create/update` 返回 `SysUser` 实体 | `SysUser.password` 加 `@JsonIgnore`，或统一改 DTO |
| P1-14 | 删除数据源不检查引用；元数据同步会物理删表 | `DataSourceController#delete` 直接删；`MetadataSyncService#purgeOrphanTable` 物理删除 | 删除前检查模型/指标/分享引用，改为停用；同步空结果时只标记 `synced=0`，不物理删除 |
| P1-15 | LLM 失败重试策略粗糙、embedding 失败拖垮整条链路 | `LlmClient#doChat` 对 4xx 也重试；`ChatService#vectorSearchMetrics` 直接调用 embedding | 4xx 不重试；embedding 失败降级为纯关键词召回并标注；增加维度校验与超时细分 |
| P1-16 | 提示注入面较大 | `decide` 把用户问题裸拼进 prompt（625 行）；LLM-2 输入含库内数据 | 用明确分隔符 + 指令隔离；对 LLM-1 输出做白名单校验（指标名、维度名、算子、时间格式）；库内数据在 prompt 中标记为"数据，不是指令" |

---

## 五、P2：性能、治理与前端（14 项）

| 编号 | 问题 | 证据 | 修复要点 |
|---|---|---|---|
| P2-1 | 元数据查询 N+1 | `MetricQueryEngine` 循环内 `requireModelByName/dimensionExists`；`buildJoinPlan` 每次全量 `selectList(null)` | 一次批量预加载 + 请求级上下文；加 Caffeine 缓存，按语义版本失效 |
| P2-2 | 无查询计划输出，口径争议无法排查 | `BuiltSql` 只有 sql/params | 返回 `plan`（模型、join 路径、每指标展开表达式），写入 `query_log` 并可在前端"详情"查看 |
| P2-3 | 指标无变更审计，version 不递增 | `MetricController` 仅创建时 `setVersion(1)` | 更新时 `version+1`，写 `metric_change_log`（前后 diff、操作人） |
| P2-4 | 指标依赖关系不完整 | RATIO 依赖未落库，仅 DERIVED 存 `ref_metric_names` | 统一 `metric_dependency` 表，删除/停用前做影响分析 |
| P2-5 | 枚举字典以字面量拼接 | `MetricQueryEngine#dimColumnExpr` 382–384 行 | 统一参数化，标签也走绑定参数 |
| P2-6 | 动态连接池无上限、无回收 | `DynamicDataSourceManager#create`；`poolMaxSize` 直接取用户输入 | 全局池数量上限、单池上限、空闲淘汰；配置项进 `app_config` |
| P2-7 | 关闭连接池与在途查询竞态 | `close()` 先 `remove` 再 `close`（35–41 行） | 标记失效 + 延迟关闭（引用计数），避免查询中断 |
| P2-8 | LLM 日志存全量 prompt，含历史与样例数据 | `LlmInvoker#record` 存 `systemPrompt/userPrompt` | 截断（如 8KB）、敏感字段脱敏、保留期与清理任务；访问审计 |
| P2-9 | 前端 token 存 localStorage，业务 401 不跳登录 | `store/user.js` 5–8 行；`api/http.js` 33–43 行只看 HTTP 401 | 改 httpOnly Cookie 或短期 token + 刷新；响应体 `code=401` 同样清理并跳转 |
| P2-10 | 图表配置缺守卫，易白屏 | `chartOption.js` 直接 `rows.map`；`chart.type` 未白名单 | 校验 columns/rows/type，非法时降级为表格；`ChartView` 增加 `ResizeObserver` |
| P2-11 | 登录页预填 admin，表单无校验 | `Login.vue` 36 行；`MetricTab` 无前端校验 | 去掉默认账号；指标名/表达式/引用关系做前端校验，减少无效请求 |
| P2-12 | 文档与代码漂移 | `AGENTS.md` 写"Flyway 当前已到 V4"，实际 V13 | 更新 `AGENTS.md` 与指标配置指南；把迁移清单纳入文档 |
| P2-13 | 删除会话不级联，分享链接仍可访问 | `ChatController#delete` 只删会话 | 逻辑删除消息、失效关联分享；提供保留期策略 |
| P2-14 | 推荐接口可探测未授权数据源指标 | `RecommendationController#recommend` 无可见性过滤 | 加 `visibleDatasourceIds` 过滤；自动模式只返回可见源 |

---

## 六、排期建议

### 迭代 1：止血（P0，约 8–10 人日）

| 顺序 | 内容 | 人日 |
|---|---|---|
| 1 | P0-1 join 方向、P0-3 整数除法、P0-4 环引用 | 1.5 |
| 2 | P0-5 长事务拆分、P0-7 缓存重构、P0-8 信号量 | 2 |
| 3 | P0-9/P0-10 越权修复、P0-11 网关默认拒绝、P0-12 LIMIT | 2 |
| 4 | P0-6 SSE 异步 + 前端去掉自动重发 | 1.5 |
| 5 | P0-2 基数声明 + fail-fast（两阶段计划另立分支） | 2 |

P0-2 的两阶段查询计划工作量最大，建议先落"声明 + fail-fast"，把错数变成明确的拒绝，再排两阶段重构。

### 迭代 2：能力（P1，约 10–12 人日）

时间粒度（P1-1）→ 保存期编译校验（P1-6）→ 累计/占比（P1-2）→ 安全项（P1-8 至 P1-16）。时间粒度与 dry-run 投入小、收益最直接，优先做。

### 迭代 3：治理（P2，约 8 人日）

N+1 与缓存（P2-1）、查询计划（P2-2）、审计（P2-3/P2-8）、前端体验（P2-9 至 P2-11）、文档（P2-12）。

## 七、数据库迁移清单

按"只增不改"原则新增，不修改 V1–V13。

**V14__metric_semantic_hardening.sql**

- `sm_join` 增加 `relationship varchar(16) not null default 'MANY_TO_ONE'`
- `metric` 增加 `unit`、`format`、`decimal_scale`、`metric_time_dim`
- `metric` 增加 `allowed_dimensions text`（JSON 数组，空=不限）
- `metric.version` 默认 1，更新时由服务端递增
- 新建 `metric_dependency(source_metric_id, target_metric_id, dep_type)`
- 新建 `metric_change_log(metric_id, version, diff_json, operator_id, created_at)`

**V15__platform_security_hardening.sql**

- `api_key` 增加 `expires_at`
- `sys_user` 增加 `last_login_at`、`failed_attempts`、`locked_until`、`token_version`
- `message` 增加 `request_id`（幂等）与索引
- 新建 `audit_log(actor_id, action, object_type, object_id, detail, ip, created_at)`
- `share_link` 增加 `revoked_at`

## 八、验收清单

**每次合并**

- 后端 `mvn compile` 通过（JDK 17，按 `AGENTS.md` 命令）。
- 前端 `npm run build` 通过。

**P0 专项（人工核对，不连库）**

1. 同一 join 从两端起查，SQL 别名与表名一一对应。
2. 订单/明细、订单/退款用例的聚合值与手算一致。
3. `COUNT/COUNT` 比率 SQL 含 `CAST AS NUMERIC`。
4. 互引 RATIO 保存被拒，错误信息唯一。
5. 并发 20 问数时管理接口可用，连接池未打满。
6. 同一问题在两个会话各问一次，两边都有完整问答。
7. 连续触发限流 10 次后仍能限流。
8. 未授权数据源试算、跨用户分享、跨用户导出均 403。
9. `pg_ls_dir`、`generate_series`、未知 Select 结构全部被拒。
10. 明细查询自动补 LIMIT 并标记截断；聚合查询不加 LIMIT；"一共多少"返回真实总数。

## 九、暂不做（避免过度设计）

- 完整指标存储与预聚合物化：当前数据量下收益低于维护成本，等 P0/P1 稳定后再评估。
- 多租户隔离：当前是单工作空间模型，改造面大，先不引入。
- 自研 SQL 执行引擎/向量库替换：现有 pgvector + JSQLParser 组合够用，优先修正确性。

---

> 说明：本计划只描述改法与顺序，不含代码改动。P0-2 涉及查询计划重构，建议单开设计文档后再动手。

## 十、P0 实施记录（2026-12-02）

后端 `mvn compile`、前端 `npm run build` 均通过（本机 JDK 17 位于 `F:\Java\jdk-17.0.20.1`，与 `AGENTS.md` 里的 E 盘路径不同）。

| 项 | 状态 | 落地要点 |
|----|------|----------|
| P0-1 | 完成 | `buildJoinPlan` 以“当前遍历节点”挂表与别名，ON 两侧从 aliases 取；左右两端为根均生成正确 SQL |
| P0-2 | 完成（P0 兜底口径） | `sm_join.relationship`（V14，默认 MANY_TO_ONE）+ 保存校验 + 查询期 `assertNoFanOut` fail-fast；语义模型页新增“基数”列。按计划“宁可失败不可错数”，一对多路径直接拒绝；两阶段预聚合查询计划留到 P1 单独立项 |
| P0-3 | 完成 | 所有 `/` 统一 `CAST(... AS DECIMAL(38,10)) / NULLIF(...,0)`，含 RATIO、DERIVED、同环比变化率 |
| P0-4 | 完成 | RATIO 分子/分母共用同一环检测路径；保存期 `validateResolvable` 与查询期同一套解析；侧筛选仅允许 SIMPLE |
| P0-5 | 完成 | 移除 `ask/askCore` 事务，LLM 与目标库查询全部在事务外；消息写入独立执行 |
| P0-6 | 完成 | SSE 改为 `chatStreamExecutor` 异步执行并传递 SecurityContext/CurrentUser；前端删除失败后自动同步重发，超时只提示并重载会话 |
| P0-7 | 完成 | 缓存 key 改为版本号 + userId + 数据源 + 上一轮问题盐 + SHA-256(问题)，不再存会话/消息 ID；命中后回填当前 ID 并落库；缓存补齐 `sqlParams`，分享重跑不丢参数；指标增删改 bump 版本。权限变更仍依赖 5 分钟 TTL |
| P0-8 | 完成 | `tryAcquire` 返回布尔，只有拿到许可才在 finally 释放；空闲信号量移除 |
| P0-9 | 完成 | 试算接口校验数据源可见性，未授权返回 403 |
| P0-10 | 完成 | 创建分享/导出图片校验消息归属；view_count 原子自增；图片 8MB + PNG 魔数校验；移除匿名响应中的内部 userId |
| P0-11 | 完成 | 危险函数扩充（含 `generate_series`、`generate_subscripts`）；未知 Select/FromItem 默认拒绝；补 `INTO TEMP`、`FOR UPDATE`、LIMIT/OFFSET、函数参数内子查询、EXISTS 子查询校验；支持 WITH 的 CTE 别名作用域；函数名去引号后匹配，堵 `"pg_sleep"` 变体 |
| P0-12 | 完成（按查询形态分治） | 明细 SQL 追加 `LIMIT n+1` 并返回 `truncated`，聚合/COUNT/GROUP BY 不加；UNION 在结果级加 LIMIT；前端显示“仅展示前 N 行”。需要总数时走 LLM 生成的 COUNT 查询（聚合 SQL 不被改写）；`COUNT(*) OVER()` 自动总数不做默认开启，截断时 LLM-2 明确禁止表述为总计 |

**遗留风险**

- P0-2 的两阶段预聚合查询计划（每个指标先按自身 grain 聚合成 CTE 再 join）按原计划留到 P1；当前一对多路径会明确拒绝，不会自动纠正。
- 存量 join 迁移后统一为 `MANY_TO_ONE`。若历史配置是“维度模型 → 事实模型”方向，会被判为一对多而拒绝查询，需要人工在语义模型页核对基数。
- 缓存未纳入行/列权限变更，权限收回后最长 5 分钟内仍可能命中旧结果。
- P0-12 只解决“不返回无限行”和“不谎报总数”，没有默认提供“截断后的真实总数”；需要总数时应让 LLM 生成 COUNT 查询（该 SQL 是聚合形态，不会被加 LIMIT）。
- `COUNT(*) OVER()` 自动总数需要额外查询与 `totalCount` 字段，按计划作为 P1 的按需能力，不默认开启，避免每次明细查询多付一次全表 count。

## 十一、P1/P2 实施记录（2026-12-02）

P1 16 项、P2 14 项全部落地，Flyway 迁移至 V15。后端 `mvn clean compile`、前端 `npm run build` 通过，并完成真实库 + 浏览器的端到端验证。

| 范围 | 状态 | 落地要点 |
|------|------|----------|
| P1 语义层 | 完成 | 时间粒度（day/week/month/quarter/year）、累计指标（MTD/YTD/ROLLING）、比率/派生、多指标同环比、维度白名单、试编译；维度支持中文标签与“月份/日期”等时间别名；指标中文名确定性兜底，避免 LLM 选到宽泛指标或误路由 NL2SQL |
| P1 安全 | 完成 | 行权限注入、列 MASK/DENY、JWT `token_version` 撤销、登录失败锁定、API Key 过期/撤销、LLM 与 Embedding 故障降级、提示注入防护、审计日志 |
| P2 后端 | 完成 | 查询缓存版本化、查询计划落库、指标依赖图与变更审计、动态连接池治理、慢查询日志、分享/导出级联清理 |
| P2 前端 | 完成 | 401 统一登出、图表空态与容器 ResizeObserver、指标累计/转化表单与保存校验、分享页、推荐可见性、会话批量删除 |
| 浏览器验收 | 通过 | 语义问数（区域/订单）、月度时间粒度、YTD 累计 7 行（212 万 → 1331 万）、图表渲染、SQL 预览、分享链接免登录重跑、API Key 调用 MCP、过期/撤销拒绝、旧令牌失效、连续失败锁定、推荐按权限过滤 |

**验证中发现并修复**

- SSE 异步 dispatch 被 Security 拒绝：放行 `DispatcherType.ASYNC/ERROR`，并改为发送 `error` 事件后 `complete()`，避免二次异常分发。
- 同一问题多指标同环比别名冲突：改用指标名生成 `<metric>_cur/_prev/_change_rate`。
- 时间粒度与显式时间维度重复：按 `模型+维度` 去重，GROUP BY 只保留 trunc 表达式。
- 累计窗口 `PARTITION BY DATE_TRUNC(...)` 不在 GROUP BY：改为先按粒度截断再取年/月。
- 列 MASK 对 `SUM(col)` 无效：用 `ExpressionVisitorAdapter` 收集 SELECT 内源列，并按 SELECT 顺序兜底。
- 分享重跑丢参数类型：JSON 中的 ISO 日期还原为 `java.sql.Date/Timestamp`，修复 `date >= varchar`。
- 中文关键词召回为 0：改为 2/3 元词切分；Embedding 失败时 NL2SQL 纯关键词降级。
- 演示库中比率/派生/累计指标 `model_id` 为空导致无法命中：补绑模型。
