# 指标波动归因分析设计（V2-Attribution）

> 设计时间：2026-12-11
> 定位：V1 之后的第一项 V2 能力——从「能查数」到「能解释数」
> 依赖：语义层 `MetricQueryEngine` + 统一出口 `SecurityQueryExecutor`（不新增取数通道、不新增表）

## 1. 目标与非目标

**目标**：给定「指标 + 时间区间 + 对比周期」，自动拆解总变化量到维度成员，输出贡献度排序、瀑布图数据和一句话结论。

**非目标**（留给后续迭代）：

- 不引入预聚合物化，不做自动异常检测与推送
- 不做多层下钻（先单层，第二层通过前端再点一次维度实现）
- 不让 LLM 参与任何数值计算

## 2. 为什么能复用现有能力

| 能力 | 现有实现 | 归因如何复用 |
|---|---|---|
| 同环比取数 | `MetricQueryEngine` 比较模式下按维度 `cur LEFT JOIN prev`，输出 `cur_value/prev_value/change_value/change_rate` | 直接构造 `QueryRequest` 调用 `build()`，不写 SQL |
| 口径一致性 | 指标递归解析、指标级筛选、`NULLIF` 除零保护 | 归因只接受指标名，口径与问数完全一致 |
| 维度白名单 | `validateAllowedDimensions` 约束维度/筛选/时间维度 | 候选维度只从 `metric.allowedDimensions` 取，越权直接 400 |
| 权限与留痕 | `SecurityQueryExecutor` 注入行权限、列 MASK/DENY、写 `query_log` | 归因查询走同一出口，权限防线不因新功能放宽 |

## 3. 接口

`POST /api/v1/insights/attribute`

```json
{
  "datasourceId": 2,
  "metric": "paid_gmv",
  "timeRange": { "start": "2026-11-01", "end": "2026-11-30" },
  "comparison": "MOM",
  "dimension": "category",
  "topN": 5
}
```

- `dimension` 可空：为空时只算总量并返回 `candidateDimensions`，由前端选维度后再请求
- `comparison`：`MOM` / `YOY` / `DOD`，默认 `MOM`
- `topN`：默认 5，上限 10

响应（节选）：

```json
{
  "metric": "paid_gmv", "label": "支付GMV", "comparison": "MOM",
  "period": { "start": "2026-11-01", "end": "2026-11-30",
              "prevStart": "2026-10-01", "prevEnd": "2026-10-30" },
  "total": { "cur": 4210.5, "prev": 3800.2, "change": 410.3, "changeRate": 0.108 },
  "mode": "DECOMPOSE",
  "dimension": "category", "dimensionLabel": "品类",
  "candidateDimensions": [{ "name": "category", "label": "品类" }],
  "items": [
    { "member": "女装", "cur": 1800.0, "prev": 1200.0, "change": 600.0,
      "changeRate": 0.5, "contribution": 1.46, "newMember": false }
  ],
  "top": { "member": "女装", "change": 600.0, "contribution": 1.46, "isNew": false },
  "others": { "cur": 0, "prev": 0, "change": -189.7, "contribution": -0.46 },
  "summary": "总变化 +410.3（+10.8%），主要来自女装（+600.0，贡献 146%）……",
  "summarySource": "LLM",
  "elapsedMs": 260
}
```

## 4. 算法口径（纯代码）

1. **总量**：`metrics=[metric] + comparison`，无维度 → 单行 `cur/prev/change`。
2. **成员**：`metrics=[metric] + dimensions=[dim] + comparison`，`limit=1000`（引擎上限）。
3. **贡献度**：`contribution = member.change / total.change`，保留 4 位小数。
   - `total.change == 0` → `mode=FLAT`，贡献度置空，按 `|change|` 排序，结论文案说明「总量基本持平」
   - `prev` 为 null 的成员标记 `newMember=true`，贡献度照常计算（分母是总量变化）
   - **仅对可加指标计算**：`metricType=SIMPLE` 且底层度量 `agg ∈ {SUM, COUNT}`、`nonAdditive≠1`；否则 `mode=NON_ADDITIVE`，贡献度与 `others` 全部置空（见 4.1）
4. **其他**：`others.change = total.change - Σ(成员 change)`，吸收 topN 之外成员、以及只在上一期存在（`cur LEFT JOIN prev` 会丢弃）的成员。不可加指标不产生 `others`。
5. **排序**：按 `|change|` 降序取 topN，其余并入 `others`。
6. **结论**：先把数字整理成结构化文本，再交给 LLM 改写；LLM 失败/超时/未开启（`insight.attribution.llm-enabled=false`）时返回确定性模板，`summarySource=RULE`。

### 4.1 可加性：为什么比率指标不能直接拆贡献度

贡献度拆分成立的前提是「各成员变化之和 = 总量变化」，这只对可加指标成立：

- `销售额`（`SIMPLE` + `SUM`）：Σ区域变化 = 总量变化，残差恒为 0，贡献度可解释
- `客单价`（`RATIO`，`sales_amount / order_count`）：总量是全局比值，不是各区域客单价之和；成员求和后与总量相差数千，残差 `others` 会变成 -1636 这类负数，贡献度出现 465% 的假信号

处理方式：`AttributionService.isAdditive()` 判定可加性，不可加指标返回 `mode=NON_ADDITIVE`，接口只输出「各成员当期/上期/变化/变化率」，前端隐藏贡献度列并给出说明，同时跳过 LLM 改写（避免模型把错误数字讲得更像真的）。比率类指标的正确拆解需要分子/分母两因子分解，作为后续迭代项。

## 5. 边界与降级

| 场景 | 处理 |
|---|---|
| 数据源不可见 | 403（`PermissionService.visibleDatasourceIds`） |
| 指标不存在/停用 | 400，提示指标名 |
| 维度不在白名单 | 400（引擎 `assertAllowed` 同口径） |
| 一对多 join 触发放大 | 引擎 `assertNoFanOut` 拒绝 → 400，不自动纠正 |
| 上一期无数据 | `total.prev` 为空 → `mode=NO_BASE`，只回当前值并提示「无可对比区间」 |
| 不可加指标（RATIO / DERIVED / CUMULATIVE / CONVERSION，或度量 agg 为 AVG/MAX/MIN） | `mode=NON_ADDITIVE`，不输出贡献度与 `others`，只做成员自身对比 |
| 成员数超过 1000 | 引擎 `LIMIT` 截断，残差自动进 `others`，结论标注「其余 N 项」 |
| LLM 限流/超时 | 降级为模板文案，接口仍 200 |

## 6. 前端

- **指标管理**：每行新增「归因」，抽屉内打开归因面板（不依赖 LLM，可离线校验）
- **智能问数**：语义层命中且带时区间的消息，反馈栏出现「为什么变化」，复用同一面板；上下文来自消息 `plan_json.attribution`
- **面板**：总量卡片（当前/上期/变化/变化率）+ 维度切换 chips + 贡献度瀑布图 + 成员明细表 + 结论；`NON_ADDITIVE` 时自动隐藏贡献度列与「其他」行，并显示不可加提示条

## 7. 文件清单

| 层 | 文件 |
|---|---|
| 后端 | `com/iqp/insight/controller/AttributionController.java` |
| 后端 | `com/iqp/insight/service/AttributionService.java` |
| 后端 | `MetricQueryEngine` 增加 `resolveRange/shiftRange` 公开方法 |
| 后端 | `ChatService` 在语义层命中时把归因上下文写入 `plan.attribution` |
| 后端 | `db/migration/V17__attribution_config.sql`（`insight.attribution.llm-enabled` / `llm-timeout-ms` / `llm-cooldown-ms`） |
| 前端 | `src/components/business/AttributionPanel.vue` |
| 前端 | `src/views/data/MetricTab.vue` 增加「归因」入口 |
| 前端 | `src/views/chat/Chat.vue` 增加「为什么变化」入口 |
| 前端 | `src/api/index.js` 增加 `attributeMetric` |

## 8. 验收

1. `mvn compile`、`npm run build` 通过
2. 接口直连：`paid_gmv` 2026-11-01~11-30 MOM、`region` 维度 → 成员变化合计与总量变化对齐，`others` 残差为 0；`query_log` 出现 `ATTRIBUTION` 通道记录
3. 维度越权返回 400（`指标 paid_gmv 不允许按维度 not_exist_dim 归因`）；指标不存在返回 400
4. 浏览器（指标管理 → 归因）：`销售额` 区域维度显示 6 列（含贡献度），华东 -36,705.57 / 73.1%、华南 -33,745.49 / 67.2%，切换到渠道后线下 -50,059.47 / 99.8%
5. 浏览器（客单价）：命中 `NON_ADDITIVE`，无贡献度列、无「其他」行，提示条说明不可加原因
6. 问数结果「为什么变化」依赖 LLM 意图识别，LLM 端点不可达时无法端到端验证，仅代码路径核对