package com.iqp.semantic.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iqp.common.exception.BizException;
import com.iqp.common.sql.SqlLiterals;
import com.iqp.datasource.entity.DataSourceEntity;
import com.iqp.datasource.mapper.DataSourceMapper;
import com.iqp.semantic.mapper.MetricMapper;
import com.iqp.semantic.mapper.SemanticModelMapper;
import com.iqp.semantic.mapper.SmDimensionMapper;
import com.iqp.semantic.mapper.SmJoinMapper;
import com.iqp.semantic.mapper.SmMeasureMapper;
import com.iqp.semantic.mapper.TableMetaMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import com.iqp.common.db.DialectHints;
import com.iqp.semantic.support.AggFunction;
import com.iqp.semantic.support.DimType;
import com.iqp.semantic.entity.MetricEntity;
import com.iqp.semantic.entity.SemanticModelEntity;
import com.iqp.semantic.entity.SmDimensionEntity;
import com.iqp.semantic.entity.SmJoinEntity;
import com.iqp.semantic.entity.SmMeasureEntity;
import com.iqp.semantic.entity.TableMetaEntity;
/**
 * 语义层统一查询引擎（dbt MetricFlow 风格）。
 * 时间/过滤/分组/同环比全部为查询时参数；多模型自动 BFS join；
 * DERIVED 指标表达式递归下降解析 + 内联展开（含环检测）。
 */
@Service
@RequiredArgsConstructor
public class MetricQueryEngine {

    private static final Set<String> ALLOWED_OPS = Set.of("=", "!=", "<>", ">=", "<=", ">", "<", "LIKE", "IN");
    private static final int DEFAULT_LIMIT = 100;
    private static final int MAX_LIMIT = 1000;

    private final MetricMapper metricMapper;
    private final SemanticModelMapper modelMapper;
    private final SmDimensionMapper dimensionMapper;
    private final SmMeasureMapper measureMapper;
    private final SmJoinMapper joinMapper;
    private final TableMetaMapper tableMetaMapper;
    private final DataSourceMapper dataSourceMapper;
    private final ObjectMapper objectMapper;

    // ==================== 对外结构 ====================

    @Data
    public static class QueryRequest {
        private List<String> metrics;
        private List<String> dimensions;
        private String timeDim;
        private TimeRange timeRange;
        private List<Filter> filters;
        private String comparison;
        private Integer limit;
    }

    @Data
    public static class TimeRange {
        private String period;
        private LocalDate start;
        private LocalDate end;
    }

    @Data
    public static class Filter {
        private String dim;
        private String op;
        private String value;
    }

    public record BuiltSql(String sql, List<Object> params, List<String> outputColumns) {
    }

    /** inner SQL + 与 SELECT 顺序一致的展示别名列表（业务名优先，回退英文标识符） */
    private record InnerSql(String sql, List<String> aliases) {
    }

    // ==================== 表达式树 ====================

    sealed interface Expr permits Expr.Measure, Expr.Binary, Expr.Num, Expr.Call {
        /** 度量引用：模型名 + 聚合定义 + 指标级筛选（条件聚合 CASE WHEN） */
        record Measure(String modelKey, String agg, String column, List<Filter> filters) implements Expr {
        }

        record Binary(String op, Expr left, Expr right) implements Expr {
        }

        record Num(String literal) implements Expr {
        }

        /** 函数包装（RATIO 分母除零保护：NULLIF(x, 0)） */
        record Call(String fn, Expr inner, String literalArg) implements Expr {
        }
    }

    private record ResolvedMetric(String name, String label, String mainModel, Set<String> models, Expr expr) {
    }

    private record DimRef(String model, String dim) {
    }

    // ==================== 主入口 ====================

    public BuiltSql build(Long datasourceId, QueryRequest req) {
        if (req == null || req.getMetrics() == null || req.getMetrics().isEmpty()) {
            throw new BizException("至少指定一个指标");
        }
        List<String> metricNames = dedup(req.getMetrics());
        String comparison = normalizeComparison(req.getComparison());
        if (comparison != null && metricNames.size() > 1) {
            throw new BizException("同环比一次只支持一个指标");
        }

        // 1. 解析指标（递归 + 环检测）
        List<ResolvedMetric> resolved = new ArrayList<>();
        for (String name : metricNames) {
            resolved.add(resolveMetric(name, new LinkedHashSet<>()));
        }

        // 2. 数据源一致性：一次查询只能在一个数据源内 join
        String qc = quoteCharFor(datasourceId);
        for (ResolvedMetric m : resolved) {
            for (String modelKey : m.models()) {
                SemanticModelEntity model = requireModelByName(modelKey);
                if (!datasourceId.equals(model.getDatasourceId())) {
                    throw new BizException("模型 " + modelKey + " 属于其它数据源，无法与当前查询混合执行");
                }
            }
        }

        // 3. involved 模型集合
        Set<String> involved = new LinkedHashSet<>();
        for (ResolvedMetric m : resolved) {
            involved.addAll(m.models());
        }

        // 3. 解析维度 / 时间维度 / 过滤维度（裸名需在 involved 内唯一；显式 model.dim 可扩充 involved）
        LinkedHashMap<String, DimRef> dimRefs = new LinkedHashMap<>();
        for (String ref : dedup(orEmpty(req.getDimensions()))) {
            DimRef dr = resolveDimRef(ref, involved);
            dimRefs.put(ref, dr);
        }
        // 维度业务名（输出列用中文标签展示，无标签回退维度名）
        Map<String, String> dimLabels = new HashMap<>();
        for (DimRef dr : dimRefs.values()) {
            SmDimensionEntity dim = dimensionMapper.selectOne(new LambdaQueryWrapper<SmDimensionEntity>()
                    .eq(SmDimensionEntity::getModelId, requireModelByName(dr.model()).getId())
                    .eq(SmDimensionEntity::getName, dr.dim()).last("LIMIT 1"));
            if (dim != null && dim.getLabel() != null && !dim.getLabel().isBlank()) {
                dimLabels.put(dr.model() + "." + dr.dim(), dim.getLabel().trim());
            }
        }
        DimRef timeRef = null;
        if (req.getTimeDim() != null && !req.getTimeDim().isBlank()) {
            timeRef = resolveDimRef(req.getTimeDim().trim(), involved);
        } else {
            String rootModel = resolved.get(0).mainModel();
            SemanticModelEntity root = requireModelByName(rootModel);
            if (root.getDefaultTimeDim() != null && !root.getDefaultTimeDim().isBlank()) {
                requireDimension(root, root.getDefaultTimeDim());
                timeRef = new DimRef(rootModel, root.getDefaultTimeDim());
            }
        }
        LinkedHashMap<String, DimRef> filterRefs = new LinkedHashMap<>();
        if (req.getFilters() != null) {
            for (Filter f : req.getFilters()) {
                if (f == null || f.getDim() == null || f.getDim().isBlank()) {
                    continue;
                }
                filterRefs.put(f.getDim().trim(), resolveDimRef(f.getDim().trim(), involved));
            }
        }

        // 4. 时间区间
        LocalDate start = null;
        LocalDate end = null;
        if (req.getTimeRange() != null) {
            LocalDate[] se = resolveTimeRange(req.getTimeRange());
            start = se[0];
            end = se[1];
        }

        // 5. join 树（BFS 生成树 + alias 分配）+ 一对多放大校验
        String rootModelKey = resolved.get(0).mainModel();
        JoinGraph graph = loadGraph(datasourceId);
        JoinPlan plan = buildJoinPlan(rootModelKey, involved, qc, graph);
        for (String modelKey : plan.aliases().keySet()) {
            SemanticModelEntity joined = graph.byName().get(modelKey);
            if (joined == null || !datasourceId.equals(joined.getDatasourceId())) {
                throw new BizException("关联路径经过其它数据源的模型: " + modelKey);
            }
        }
        Set<String> dimensionModels = new LinkedHashSet<>();
        dimRefs.values().forEach(d -> dimensionModels.add(d.model()));
        filterRefs.values().forEach(d -> dimensionModels.add(d.model()));
        if (timeRef != null) {
            dimensionModels.add(timeRef.model());
        }
        assertNoFanOut(plan, graph, resolved, dimensionModels);

        // 6. 生成 SQL
        List<Object> params = new ArrayList<>();
        int limit = limitOf(req);
        if (comparison != null) {
            if (start == null || end == null) {
                throw new BizException("同环比查询必须指定时间范围");
            }
            List<Object> curParams = new ArrayList<>();
            InnerSql curInner = buildInnerSql(qc, resolved, dimRefs, dimLabels, plan, timeRef, start, end,
                    req.getFilters(), filterRefs, curParams, limit, false);
            LocalDate[] prev = shift(start, end, comparison);
            List<Object> prevParams = new ArrayList<>();
            InnerSql prevInner = buildInnerSql(qc, resolved, dimRefs, dimLabels, plan, timeRef, prev[0], prev[1],
                    req.getFilters(), filterRefs, prevParams, limit, false);
            params.addAll(curParams);
            params.addAll(prevParams);

            List<String> dimAliases = curInner.aliases();
            // 同环比一次只支持一个指标（build 入口已校验），其展示别名即 aliases 末位
            String metricAlias = dimAliases.get(dimAliases.size() - 1);
            StringBuilder sql = new StringBuilder("SELECT ");
            List<String> dimAliasesOut = dimAliases.subList(0, dimAliases.size() - 1);
            List<String> cols = new ArrayList<>();
            for (String d : dimAliasesOut) {
                cols.add("cur." + quoteDisplay(d, qc) + " AS " + quoteDisplay(d, qc));
            }
            cols.add("cur." + quoteDisplay(metricAlias, qc) + " AS cur_value");
            cols.add("prev." + quoteDisplay(metricAlias, qc) + " AS prev_value");
            cols.add("(cur." + quoteDisplay(metricAlias, qc) + " - prev." + quoteDisplay(metricAlias, qc) + ") AS change_value");
            cols.add("(CAST((" + "cur." + quoteDisplay(metricAlias, qc) + " - prev."
                    + quoteDisplay(metricAlias, qc) + ") AS DECIMAL(38,10)) / NULLIF(prev."
                    + quoteDisplay(metricAlias, qc) + ", 0)) AS change_rate");
            sql.append(String.join(", ", cols));
            sql.append(" FROM (").append(curInner.sql()).append(") cur LEFT JOIN (").append(prevInner.sql()).append(") prev ON ");
            List<String> on = new ArrayList<>();
            for (String d : dimAliases.subList(0, dimAliases.size() - 1)) {
                on.add("cur." + quoteDisplay(d, qc) + " = prev." + quoteDisplay(d, qc));
            }
            sql.append(on.isEmpty() ? "1=1" : String.join(" AND ", on));
            sql.append(" LIMIT ").append(limit);
            List<String> output = new ArrayList<>(dimAliases.subList(0, dimAliases.size() - 1));
            output.addAll(List.of("cur_value", "prev_value", "change_value", "change_rate"));
            return new BuiltSql(sql.toString(), params, output);
        }

        InnerSql inner = buildInnerSql(qc, resolved, dimRefs, dimLabels, plan, timeRef, start, end,
                req.getFilters(), filterRefs, params, limit, true);
        return new BuiltSql(inner.sql(), params, inner.aliases());
    }

    // ==================== inner SQL ====================

    private InnerSql buildInnerSql(String qc, List<ResolvedMetric> resolved, Map<String, DimRef> dimRefs,
                                  Map<String, String> dimLabels, JoinPlan plan, DimRef timeRef,
                                  LocalDate start, LocalDate end, List<Filter> filters,
                                  Map<String, DimRef> filterRefs, List<Object> params,
                                  int limit, boolean withLimit) {
        List<String> selects = new ArrayList<>();
        List<String> groups = new ArrayList<>();
        List<String> aliases = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Map.Entry<String, DimRef> e : dimRefs.entrySet()) {
            DimRef dr = e.getValue();
            // 输出列用维度业务名（中文），重名/非法回退维度名
            String alias = displayAlias(dimLabels.get(dr.model() + "." + dr.dim()), dimAlias(e.getKey()), used);
            String col = dimColumnExpr(dr, plan, qc);
            selects.add(col + " AS " + quoteDisplay(alias, qc));
            aliases.add(alias);
            groups.add(col);
        }
        for (ResolvedMetric m : resolved) {
            // 输出列用指标业务名（中文），重名/非法回退指标名
            String alias = displayAlias(m.label(), m.name(), used);
            selects.add(emit(m.expr(), plan, qc, params) + " AS " + quoteDisplay(alias, qc));
            aliases.add(alias);
        }
        StringBuilder sql = new StringBuilder("SELECT ").append(String.join(", ", selects));
        sql.append(" FROM ").append(plan.fromClause());

        StringBuilder where = new StringBuilder();
        if (timeRef != null && start != null && end != null) {
            String t = plan.aliasOf(timeRef.model()) + "." + q(timeRef.dim(), qc);
            where.append(t).append(" >= ? AND ").append(t).append(" < ?");
            params.add(java.sql.Date.valueOf(start));
            params.add(java.sql.Date.valueOf(end.plusDays(1)));
        } else {
            where.append("1=1");
        }
        if (filters != null) {
            for (Filter f : filters) {
                if (f == null || f.getDim() == null || f.getOp() == null) {
                    continue;
                }
                String op = f.getOp().toUpperCase().trim();
                if (!ALLOWED_OPS.contains(op)) {
                    throw new BizException("不支持的过滤操作符: " + op);
                }
                DimRef dr = filterRefs.get(f.getDim().trim());
                String col = dimColumnExpr(dr, plan, qc);
                if ("IN".equals(op)) {
                    String[] values = f.getValue() == null ? new String[0] : f.getValue().split(",");
                    if (values.length == 0) {
                        throw new BizException("IN 过滤需要至少一个值");
                    }
                    List<String> marks = new ArrayList<>();
                    for (String v : values) {
                        marks.add("?");
                        params.add(v.trim());
                    }
                    where.append(" AND ").append(col).append(" IN (").append(String.join(", ", marks)).append(")");
                } else {
                    where.append(" AND ").append(col).append(" ").append(op).append(" ?");
                    params.add(f.getValue());
                }
            }
        }
        sql.append(" WHERE ").append(where);
        if (!groups.isEmpty()) {
            sql.append(" GROUP BY ").append(String.join(", ", groups));
            // 时间序列场景按时间维度升序，其余按指标值降序（TopN）
            String orderDim = null;
            int idx = 0;
            for (DimRef dr : dimRefs.values()) {
                if (timeRef != null && timeRef.model().equals(dr.model()) && timeRef.dim().equals(dr.dim())
                        || isTimeDimension(dr)) {
                    orderDim = aliases.get(idx);
                    break;
                }
                idx++;
            }
            if (orderDim != null) {
                sql.append(" ORDER BY ").append(quoteDisplay(orderDim, qc)).append(" ASC");
            } else {
                sql.append(" ORDER BY ").append(quoteDisplay(aliases.get(dimRefs.size()), qc)).append(" DESC");
            }
        }
        if (withLimit && limit > 0) {
            sql.append(" LIMIT ").append(limit);
        }
        return new InnerSql(sql.toString(), aliases);
    }

    private boolean isTimeDimension(DimRef dr) {
        SemanticModelEntity model = requireModelByName(dr.model());
        SmDimensionEntity dim = dimensionMapper.selectOne(new LambdaQueryWrapper<SmDimensionEntity>()
                .eq(SmDimensionEntity::getModelId, model.getId())
                .eq(SmDimensionEntity::getName, dr.dim())
                .last("LIMIT 1"));
        return dim != null && DimType.TIME.name().equalsIgnoreCase(dim.getDimType());
    }

    /** 维度列表达式：enumDict 存在时编译为 CASE WHEN 值翻译（分组键 = 翻译后标签） */
    private String dimColumnExpr(DimRef dr, JoinPlan plan, String qc) {
        String col = plan.aliasOf(dr.model()) + "." + q(dr.dim(), qc);
        SemanticModelEntity model = requireModelByName(dr.model());
        SmDimensionEntity dim = dimensionMapper.selectOne(new LambdaQueryWrapper<SmDimensionEntity>()
                .eq(SmDimensionEntity::getModelId, model.getId())
                .eq(SmDimensionEntity::getName, dr.dim())
                .last("LIMIT 1"));
        if (dim == null || dim.getEnumDict() == null || dim.getEnumDict().isBlank()) {
            return col;
        }
        try {
            JsonNode dict = objectMapper.readTree(dim.getEnumDict());
            if (!dict.isArray() || dict.isEmpty()) {
                return col;
            }
            StringBuilder sb = new StringBuilder("CASE ").append(col);
            for (JsonNode n : dict) {
                String value = n.path("value").asText(null);
                String label = n.path("label").asText(null);
                if (value == null || value.isBlank() || label == null) {
                    continue;
                }
                sb.append(" WHEN '").append(SqlLiterals.escape(value)).append("' THEN '")
                        .append(SqlLiterals.escape(label)).append("'");
            }
            sb.append(" ELSE ").append(col).append(" END");
            return sb.toString();
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            return col;
        }
    }

    /** 表达式树 → SQL 片段（指标级筛选编译为条件聚合 CASE WHEN，参数化取值） */
    private String emit(Expr expr, JoinPlan plan, String qc, List<Object> params) {
        if (expr instanceof Expr.Num n) {
            return n.literal();
        }
        if (expr instanceof Expr.Measure m) {
            String col = plan.aliasOf(m.modelKey()) + "." + q(m.column(), qc);
            List<Filter> mf = m.filters() == null ? List.of() : m.filters();
            AggFunction agg = AggFunction.parse(m.agg());
            if (agg == null) {
                throw new BizException("聚合函数非法: " + m.agg());
            }
            if (!mf.isEmpty() && agg == AggFunction.NONE) {
                throw new BizException("不聚合度量不支持指标级筛选: " + m.modelKey() + "." + m.column());
            }
            String inner = switch (agg) {
                case NONE -> col;
                case COUNT -> "COUNT(" + col + ")";
                case COUNT_DISTINCT -> "COUNT(DISTINCT " + col + ")";
                default -> agg.name() + "(" + col + ")";
            };
            if (mf.isEmpty()) {
                return inner;
            }
            StringBuilder cond = new StringBuilder();
            for (Filter f : mf) {
                if (cond.length() > 0) {
                    cond.append(" AND ");
                }
                String op = f.getOp() == null ? "" : f.getOp().toUpperCase().trim();
                if (!ALLOWED_OPS.contains(op)) {
                    throw new BizException("不支持的筛选操作符: " + op);
                }
                String fcol = plan.aliasOf(m.modelKey()) + "." + q(f.getDim(), qc);
                if ("IN".equals(op)) {
                    String[] values = f.getValue() == null ? new String[0] : f.getValue().split(",");
                    if (values.length == 0) {
                        throw new BizException("IN 筛选需要至少一个值");
                    }
                    List<String> marks = new ArrayList<>();
                    for (String v : values) {
                        marks.add("?");
                        params.add(v.trim());
                    }
                    cond.append(fcol).append(" IN (").append(String.join(", ", marks)).append(")");
                } else {
                    cond.append(fcol).append(" ").append(op).append(" ?");
                    params.add(f.getValue());
                }
            }
            String aggOpen = agg == AggFunction.COUNT_DISTINCT ? "COUNT(DISTINCT CASE" : agg.name() + "(CASE";
            return aggOpen + " WHEN " + cond + " THEN " + col + " END)";
        }
        if (expr instanceof Expr.Binary b) {
            if ("/".equals(b.op())) {
                return "(CAST(" + emit(b.left(), plan, qc, params) + " AS DECIMAL(38,10)) / NULLIF("
                        + emit(b.right(), plan, qc, params) + ", 0))";
            }
            return "(" + emit(b.left(), plan, qc, params) + " " + b.op() + " " + emit(b.right(), plan, qc, params) + ")";
        }
        if (expr instanceof Expr.Call c) {
            return c.fn() + "(" + emit(c.inner(), plan, qc, params) + ", " + c.literalArg() + ")";
        }
        throw new BizException("表达式生成失败");
    }

    // ==================== 指标解析 ====================

    /** 保存期静态校验：按查询时同一套解析逻辑检查类型、引用、度量与循环引用 */
    public void validateResolvable(String metricName) {
        resolveMetric(metricName, new LinkedHashSet<>());
    }

    private ResolvedMetric resolveMetric(String name, Set<String> path) {
        if (!path.add(name)) {
            throw new BizException("指标循环引用: " + String.join(" -> ", path) + " -> " + name);
        }
        try {
            MetricEntity metric = metricMapper.selectOne(new LambdaQueryWrapper<MetricEntity>()
                    .eq(MetricEntity::getName, name).last("LIMIT 1"));
            if (metric == null) {
                throw new BizException(404, "指标不存在: " + name);
            }
            if (metric.getEnabled() == null || metric.getEnabled() != 1) {
                throw new BizException("指标 " + name + " 已停用");
            }
            return switch (metric.getMetricType()) {
                case "SIMPLE" -> resolveSimple(metric);
                case "RATIO" -> resolveRatio(metric, path);
                case "DERIVED" -> resolveDerived(metric, path);
                default -> throw new BizException("非法指标类型: " + metric.getMetricType());
            };
        } finally {
            path.remove(name);
        }
    }

    private ResolvedMetric resolveSimple(MetricEntity metric) {
        String modelKey = requireModel(metric.getModelId()).getName();
        SmMeasureEntity measure = requireMeasure(modelKey, metric.getMeasureName());
        List<Filter> filters = parseMetricFilters(metric, modelKey);
        Expr expr = measureExpr(modelKey, measure, filters);
        return new ResolvedMetric(metric.getName(), metric.getLabel(), modelKey, Set.of(modelKey), expr);
    }

    private ResolvedMetric resolveRatio(MetricEntity metric, Set<String> path) {
        MetricEntity numRef = findMetricByName(metric.getNumeratorMeasure());
        MetricEntity denRef = findMetricByName(metric.getDenominatorMeasure());
        if (numRef != null && denRef != null) {
            // 新语义：分子分母引用指标（dbt ratio 风格），各自可带口径筛选
            ResolvedMetric num = resolveMetric(numRef.getName(), path);
            ResolvedMetric den = resolveMetric(denRef.getName(), path);
            Expr numExpr = withFilters(num.expr(), numRef.getName(),
                    parseSideFilters(metric.getNumeratorFilters(), numRef));
            Expr denExpr = withFilters(den.expr(), denRef.getName(),
                    parseSideFilters(metric.getDenominatorFilters(), denRef));
            Set<String> models = new LinkedHashSet<>(num.models());
            models.addAll(den.models());
            return new ResolvedMetric(metric.getName(), metric.getLabel(), num.mainModel(), models,
                    new Expr.Binary("/", numExpr, denExpr));
        }
        // 旧语义（存量兼容）：模型内度量 + 共享口径筛选
        String modelKey = requireModel(metric.getModelId()).getName();
        SmMeasureEntity num = requireMeasure(modelKey, metric.getNumeratorMeasure());
        SmMeasureEntity den = requireMeasure(modelKey, metric.getDenominatorMeasure());
        List<Filter> filters = parseMetricFilters(metric, modelKey);
        Expr expr = new Expr.Binary("/",
                measureExpr(modelKey, num, filters),
                measureExpr(modelKey, den, filters));
        return new ResolvedMetric(metric.getName(), metric.getLabel(), modelKey, Set.of(modelKey), expr);
    }

    private MetricEntity findMetricByName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        return metricMapper.selectOne(new LambdaQueryWrapper<MetricEntity>()
                .eq(MetricEntity::getName, name.trim()).last("LIMIT 1"));
    }

    /** 口径筛选叠加到被引用指标的表达式：仅单度量指标（Expr.Measure）支持，合并为 AND 条件 */
    private Expr withFilters(Expr expr, String metricName, List<Filter> extra) {
        if (extra == null || extra.isEmpty()) {
            return expr;
        }
        if (expr instanceof Expr.Measure m) {
            List<Filter> merged = new ArrayList<>();
            if (m.filters() != null) {
                merged.addAll(m.filters());
            }
            merged.addAll(extra);
            return new Expr.Measure(m.modelKey(), m.agg(), m.column(), merged);
        }
        throw new BizException("被引用指标 " + metricName + " 不是单度量指标，无法附加口径筛选，请改用 DERIVED 组合");
    }

    /** RATIO 侧口径筛选解析 + 校验（dim 必须为被引用指标模型的维度） */
    private List<Filter> parseSideFilters(String json, MetricEntity refMetric) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        if (!"SIMPLE".equals(refMetric.getMetricType())) {
            throw new BizException("被引用指标 " + refMetric.getName() + " 不是 SIMPLE 指标，不能附加口径筛选，请改用 DERIVED 组合");
        }
        if (refMetric.getModelId() == null) {
            throw new BizException("被引用指标 " + refMetric.getName() + " 未绑定模型，无法附加口径筛选");
        }
        List<Filter> filters = parseFilterJson(json, "RATIO 口径筛选");
        SemanticModelEntity model = requireModel(refMetric.getModelId());
        for (Filter f : filters) {
            requireDimension(model, f.getDim());
        }
        return filters;
    }

    private ResolvedMetric resolveDerived(MetricEntity metric, Set<String> path) {
        String expression = metric.getExpression();
        if (expression == null || expression.isBlank()) {
            throw new BizException("DERIVED 指标 " + metric.getName() + " 缺少表达式");
        }
        Function<String, Expr> refResolver = refName -> resolveMetric(refName, path).expr();
        ExprParser parser = new ExprParser(tokenize(expression), refResolver);
        Expr expr = parser.parse();
        Set<String> models = collectModels(expr);
        if (models.isEmpty()) {
            throw new BizException("DERIVED 指标 " + metric.getName() + " 未引用任何指标");
        }
        return new ResolvedMetric(metric.getName(), metric.getLabel(), models.iterator().next(), models, expr);
    }

    private Set<String> collectModels(Expr expr) {
        Set<String> out = new LinkedHashSet<>();
        collectInto(expr, out);
        return out;
    }

    private void collectInto(Expr expr, Set<String> out) {
        if (expr instanceof Expr.Measure m) {
            out.add(m.modelKey());
        } else if (expr instanceof Expr.Binary b) {
            collectInto(b.left(), out);
            collectInto(b.right(), out);
        } else if (expr instanceof Expr.Call c) {
            collectInto(c.inner(), out);
        }
    }

    private Expr measureExpr(String modelKey, SmMeasureEntity measure, List<Filter> filters) {
        String agg = measure.getAgg();
        AggFunction aggFn = AggFunction.parse(agg);
        if (aggFn == null) {
            throw new BizException("度量 " + measure.getName() + " 聚合函数非法: " + agg);
        }
        if (aggFn != AggFunction.NONE && (measure.getColumnName() == null || measure.getColumnName().isBlank())) {
            throw new BizException("度量 " + measure.getName() + " 未配置统计字段");
        }
        if (aggFn == AggFunction.NONE && filters != null && !filters.isEmpty()) {
            throw new BizException("不聚合度量 " + measure.getName() + " 不支持指标级筛选");
        }
        return new Expr.Measure(modelKey, aggFn.name(), measure.getColumnName(), filters);
    }

    /** 指标级筛选 JSON 解析（dim 必须为模型维度、op 白名单、value 必填） */
    private List<Filter> parseMetricFilters(MetricEntity metric, String modelKey) {
        if (metric.getMetricFilters() == null || metric.getMetricFilters().isBlank()) {
            return List.of();
        }
        List<Filter> filters = parseFilterJson(metric.getMetricFilters(), "指标 " + metric.getName() + " 筛选");
        SemanticModelEntity model = requireModelByName(modelKey);
        for (Filter f : filters) {
            requireDimension(model, f.getDim());
        }
        return filters;
    }

    private List<Filter> parseFilterJson(String json, String ctx) {
        JsonNode arr;
        try {
            arr = objectMapper.readTree(json);
        } catch (Exception e) {
            throw new BizException(ctx + "配置非法（需 JSON 数组）");
        }
        if (!arr.isArray()) {
            throw new BizException(ctx + "配置必须是 JSON 数组");
        }
        List<Filter> out = new ArrayList<>();
        for (JsonNode n : arr) {
            Filter f = new Filter();
            f.setDim(n.path("dim").asText(null));
            String op = n.path("op").asText(null);
            f.setOp(op == null ? null : op.toUpperCase().trim());
            f.setValue(n.path("value").asText(null));
            if (f.getDim() == null || f.getDim().isBlank()) {
                throw new BizException(ctx + "缺少 dim");
            }
            if (f.getOp() == null || !ALLOWED_OPS.contains(f.getOp())) {
                throw new BizException(ctx + "操作符非法: " + f.getOp());
            }
            if (f.getValue() == null || f.getValue().isBlank()) {
                throw new BizException(ctx + "缺少 value");
            }
            out.add(f);
        }
        return out;
    }

    // ==================== 维度解析 ====================

    private DimRef resolveDimRef(String ref, Set<String> involved) {
        if (ref.contains(".")) {
            String modelKey = ref.substring(0, ref.indexOf('.'));
            String dim = ref.substring(ref.indexOf('.') + 1);
            SemanticModelEntity model = requireModelByName(modelKey);
            requireDimension(model, dim);
            involved.add(modelKey);
            return new DimRef(modelKey, dim);
        }
        List<String> hits = new ArrayList<>();
        for (String modelKey : involved) {
            SemanticModelEntity model = requireModelByName(modelKey);
            if (dimensionExists(model, ref)) {
                hits.add(modelKey);
            }
        }
        if (hits.size() == 1) {
            return new DimRef(hits.get(0), ref);
        }
        if (hits.isEmpty()) {
            throw new BizException(404, "维度不存在: " + ref + "（若属于其它模型请用 模型名.维度名 引用）");
        }
        throw new BizException("维度 " + ref + " 存在于多个模型（" + String.join("、", hits) + "），请用 模型名.维度名 指定");
    }

    private String dimAlias(String ref) {
        return ref.contains(".") ? ref.substring(ref.indexOf('.') + 1) : ref;
    }

    private boolean dimensionExists(SemanticModelEntity model, String dim) {
        return dimensionMapper.selectCount(new LambdaQueryWrapper<SmDimensionEntity>()
                .eq(SmDimensionEntity::getModelId, model.getId())
                .eq(SmDimensionEntity::getName, dim)) > 0;
    }

    private void requireDimension(SemanticModelEntity model, String dim) {
        if (!dimensionExists(model, dim)) {
            throw new BizException(404, "维度不存在: " + model.getName() + "." + dim);
        }
    }

    // ==================== join 树（BFS 生成树） ====================

    private record JoinGraph(Map<Long, SemanticModelEntity> byId, Map<String, SemanticModelEntity> byName,
                             Map<Long, List<SmJoinEntity>> adjacency) {
    }

    private record JoinPlan(Map<String, String> aliases, String fromClause, List<SmJoinEntity> edges) {
        String aliasOf(String modelKey) {
            String alias = aliases.get(modelKey);
            if (alias == null) {
                throw new BizException("模型 " + modelKey + " 未加入查询计划");
            }
            return alias;
        }
    }

    private JoinGraph loadGraph(Long datasourceId) {
        Map<Long, SemanticModelEntity> byId = new HashMap<>();
        Map<String, SemanticModelEntity> byName = new HashMap<>();
        modelMapper.selectList(new LambdaQueryWrapper<SemanticModelEntity>()
                .eq(SemanticModelEntity::getDatasourceId, datasourceId)).forEach(m -> {
            byId.put(m.getId(), m);
            byName.put(m.getName(), m);
        });
        Map<Long, List<SmJoinEntity>> adjacency = new HashMap<>();
        joinMapper.selectList(null).forEach(j -> {
            if (!byId.containsKey(j.getLeftModelId()) || !byId.containsKey(j.getRightModelId())) {
                return;
            }
            adjacency.computeIfAbsent(j.getLeftModelId(), k -> new ArrayList<>()).add(j);
            adjacency.computeIfAbsent(j.getRightModelId(), k -> new ArrayList<>()).add(j);
        });
        return new JoinGraph(byId, byName, adjacency);
    }

    private JoinPlan buildJoinPlan(String rootModelKey, Set<String> involved, String qc, JoinGraph graph) {
        SemanticModelEntity root = graph.byName().get(rootModelKey);
        if (root == null) {
            throw new BizException(404, "模型不存在: " + rootModelKey);
        }
        Set<Long> required = new LinkedHashSet<>();
        for (String key : involved) {
            SemanticModelEntity m = graph.byName().get(key);
            if (m == null) {
                throw new BizException(404, "模型不存在: " + key);
            }
            required.add(m.getId());
        }
        required.add(root.getId());

        Map<Long, SmJoinEntity> parentEdge = new HashMap<>();
        Map<Long, Long> parentNode = new HashMap<>();
        Set<Long> visited = new HashSet<>();
        List<Long> order = new ArrayList<>();
        Deque<Long> queue = new ArrayDeque<>();
        visited.add(root.getId());
        order.add(root.getId());
        queue.add(root.getId());
        while (!queue.isEmpty()) {
            Long cur = queue.poll();
            for (SmJoinEntity edge : graph.adjacency().getOrDefault(cur, List.of())) {
                Long other = edge.getLeftModelId().equals(cur) ? edge.getRightModelId() : edge.getLeftModelId();
                if (!visited.add(other)) {
                    continue;
                }
                parentEdge.put(other, edge);
                parentNode.put(other, cur);
                order.add(other);
                queue.add(other);
            }
        }
        List<String> missing = new ArrayList<>();
        for (Long id : required) {
            if (!visited.contains(id)) {
                SemanticModelEntity m = graph.byId().get(id);
                missing.add(m == null ? String.valueOf(id) : m.getName());
            }
        }
        if (!missing.isEmpty()) {
            throw new BizException("模型 " + String.join("、", missing) + " 与 " + root.getName()
                    + " 之间未定义关联（请在语义模型中配置 join）");
        }

        Set<Long> needed = new LinkedHashSet<>();
        needed.add(root.getId());
        for (Long id : required) {
            Long cur = id;
            while (cur != null && needed.add(cur)) {
                cur = parentNode.get(cur);
            }
        }

        Map<String, String> aliases = new LinkedHashMap<>();
        StringBuilder from = new StringBuilder(tableRef(root, qc) + " t0");
        aliases.put(root.getName(), "t0");
        List<SmJoinEntity> usedEdges = new ArrayList<>();
        int seq = 0;
        for (Long id : order) {
            if (id.equals(root.getId()) || !needed.contains(id)) {
                continue;
            }
            SmJoinEntity edge = parentEdge.get(id);
            Long parentId = parentNode.get(id);
            SemanticModelEntity model = graph.byId().get(id);
            SemanticModelEntity parent = graph.byId().get(parentId);
            if (edge == null || model == null || parent == null) {
                throw new BizException("关联关系不完整，无法构建查询计划");
            }
            String alias = "t" + (++seq);
            aliases.put(model.getName(), alias);
            String type = "INNER".equalsIgnoreCase(edge.getJoinType()) ? "INNER JOIN" : "LEFT JOIN";
            String parentAlias = aliases.get(parent.getName());
            String leftAlias = edge.getLeftModelId().equals(parentId) ? parentAlias : alias;
            String rightAlias = edge.getLeftModelId().equals(parentId) ? alias : parentAlias;
            from.append(" ").append(type).append(" ").append(tableRef(model, qc)).append(" ").append(alias)
                    .append(" ON ").append(leftAlias).append(".").append(q(edge.getLeftColumn(), qc))
                    .append(" = ").append(rightAlias).append(".").append(q(edge.getRightColumn(), qc));
            usedEdges.add(edge);
        }
        return new JoinPlan(aliases, from.toString(), usedEdges);
    }

    /** 聚合前校验：指标模型到维度/其它指标模型的路径不能经过「一对多」方向，否则 SUM/COUNT 会被重复累加 */
    private void assertNoFanOut(JoinPlan plan, JoinGraph graph, List<ResolvedMetric> metrics,
                                Set<String> dimensionModels) {
        Set<String> measureModels = new LinkedHashSet<>();
        for (ResolvedMetric m : metrics) {
            measureModels.addAll(m.models());
        }
        List<String> targets = new ArrayList<>(dimensionModels);
        targets.addAll(measureModels);
        for (String from : measureModels) {
            for (String to : targets) {
                if (from.equals(to)) {
                    continue;
                }
                SmJoinEntity edge = toManyEdge(plan, graph, from, to);
                if (edge != null) {
                    throw new BizException("指标模型 " + from + " 到 " + to
                            + " 的关联路径方向为一对多，直接聚合会重复计数；请检查语义模型中的关联基数（relationship），"
                            + "或在多端模型上定义度量");
                }
            }
        }
    }

    private SmJoinEntity toManyEdge(JoinPlan plan, JoinGraph graph, String from, String to) {
        SemanticModelEntity start = graph.byName().get(from);
        SemanticModelEntity end = graph.byName().get(to);
        if (start == null || end == null) {
            return null;
        }
        Map<Long, List<SmJoinEntity>> tree = new HashMap<>();
        for (SmJoinEntity e : plan.edges()) {
            tree.computeIfAbsent(e.getLeftModelId(), k -> new ArrayList<>()).add(e);
            tree.computeIfAbsent(e.getRightModelId(), k -> new ArrayList<>()).add(e);
        }
        Map<Long, Long> parent = new HashMap<>();
        Map<Long, SmJoinEntity> edgeOf = new HashMap<>();
        Set<Long> seen = new HashSet<>();
        Deque<Long> queue = new ArrayDeque<>();
        seen.add(start.getId());
        queue.add(start.getId());
        while (!queue.isEmpty() && !seen.contains(end.getId())) {
            Long cur = queue.poll();
            for (SmJoinEntity e : tree.getOrDefault(cur, List.of())) {
                Long other = e.getLeftModelId().equals(cur) ? e.getRightModelId() : e.getLeftModelId();
                if (!seen.add(other)) {
                    continue;
                }
                parent.put(other, cur);
                edgeOf.put(other, e);
                queue.add(other);
            }
        }
        if (!seen.contains(end.getId())) {
            return null;
        }
        SmJoinEntity hit = null;
        Long cur = end.getId();
        while (!cur.equals(start.getId())) {
            SmJoinEntity e = edgeOf.get(cur);
            Long p = parent.get(cur);
            if (e == null || p == null) {
                return null;
            }
            if (isToMany(e, p)) {
                hit = e;
            }
            cur = p;
        }
        return hit;
    }

    private boolean isToMany(SmJoinEntity edge, Long fromId) {
        String rel = edge.getRelationship() == null ? "MANY_TO_ONE" : edge.getRelationship().toUpperCase();
        if (edge.getLeftModelId().equals(fromId)) {
            return "ONE_TO_MANY".equals(rel);
        }
        return "MANY_TO_ONE".equals(rel);
    }

    /** 模型 → "schema"."table"（标识符过白名单校验，引号字符由调用方传入） */
    private String tableRef(SemanticModelEntity model, String qc) {
        TableMetaEntity meta = tableMetaMapper.selectById(model.getTableMetaId());
        if (meta == null) {
            throw new BizException(404, "模型 " + model.getName() + " 关联的表不存在");
        }
        return q(meta.getSchemaName(), qc) + "." + q(meta.getTableName(), qc);
    }

    // ==================== 时间 ====================

    private LocalDate[] resolveTimeRange(TimeRange range) {
        if (range.getPeriod() != null && !range.getPeriod().isBlank()) {
            LocalDate[] se = resolvePeriod(range.getPeriod().trim());
            if (se == null) {
                throw new BizException("无法识别的时间周期: " + range.getPeriod());
            }
            return se;
        }
        if (range.getStart() != null && range.getEnd() != null) {
            return new LocalDate[]{range.getStart(), range.getEnd()};
        }
        if (range.getStart() != null) {
            return new LocalDate[]{range.getStart(), LocalDate.now()};
        }
        if (range.getEnd() != null) {
            return new LocalDate[]{LocalDate.of(1970, 1, 1), range.getEnd()};
        }
        throw new BizException("时间范围缺失（period 或 start/end 至少一项）");
    }

    /** 相对时间：枚举（snake）与中文词法兼容 */
    private LocalDate[] resolvePeriod(String period) {
        LocalDate today = LocalDate.now();
        return switch (period) {
            case "last_7d", "近7天", "最近7天" -> new LocalDate[]{today.minusDays(7), today};
            case "last_30d", "近30天", "最近30天" -> new LocalDate[]{today.minusDays(30), today};
            case "last_90d", "近90天", "最近90天" -> new LocalDate[]{today.minusDays(90), today};
            case "today", "今天" -> new LocalDate[]{today, today};
            case "yesterday", "昨天" -> new LocalDate[]{today.minusDays(1), today.minusDays(1)};
            case "this_week", "本周" -> new LocalDate[]{today.minusDays(today.getDayOfWeek().getValue() - 1), today};
            case "this_month", "本月" -> new LocalDate[]{today.withDayOfMonth(1), today};
            case "last_month", "上月" -> {
                YearMonth last = YearMonth.from(today).minusMonths(1);
                yield new LocalDate[]{last.atDay(1), last.atEndOfMonth()};
            }
            case "this_year", "今年" -> new LocalDate[]{today.withDayOfYear(1), today};
            case "last_year", "去年" -> {
                int y = today.getYear() - 1;
                yield new LocalDate[]{LocalDate.of(y, 1, 1), LocalDate.of(y, 12, 31)};
            }
            default -> null;
        };
    }

    private LocalDate[] shift(LocalDate start, LocalDate end, String comparison) {
        return switch (comparison) {
            case "YOY" -> new LocalDate[]{start.minusYears(1), end.minusYears(1)};
            case "MOM" -> new LocalDate[]{start.minusMonths(1), end.minusMonths(1)};
            default -> new LocalDate[]{start.minusDays(1), end.minusDays(1)};
        };
    }

    private String normalizeComparison(String comparison) {
        if (comparison == null || comparison.isBlank()) {
            return null;
        }
        String c = comparison.toUpperCase().trim();
        if (!c.matches("YOY|MOM|DOD")) {
            throw new BizException("comparison 仅支持 YOY/MOM/DOD");
        }
        return c;
    }

    private int limitOf(QueryRequest req) {
        return req.getLimit() == null ? DEFAULT_LIMIT : Math.min(req.getLimit(), MAX_LIMIT);
    }

    // ==================== 依赖查询 ====================

    private SemanticModelEntity requireModel(Long id) {
        SemanticModelEntity model = modelMapper.selectById(id);
        if (model == null) {
            throw new BizException(404, "模型不存在: id=" + id);
        }
        return model;
    }

    private SemanticModelEntity requireModelByName(String name) {
        SemanticModelEntity model = modelMapper.selectOne(new LambdaQueryWrapper<SemanticModelEntity>()
                .eq(SemanticModelEntity::getName, name).last("LIMIT 1"));
        if (model == null) {
            throw new BizException(404, "模型不存在: " + name);
        }
        return model;
    }

    private SmMeasureEntity requireMeasure(String modelKey, String measureName) {
        if (measureName == null || measureName.isBlank()) {
            throw new BizException("度量名不能为空");
        }
        SemanticModelEntity model = requireModelByName(modelKey);
        SmMeasureEntity measure = measureMapper.selectOne(new LambdaQueryWrapper<SmMeasureEntity>()
                .eq(SmMeasureEntity::getModelId, model.getId())
                .eq(SmMeasureEntity::getName, measureName).last("LIMIT 1"));
        if (measure == null) {
            throw new BizException(404, "度量不存在: " + modelKey + "." + measureName);
        }
        return measure;
    }

    private String quoteCharFor(Long datasourceId) {
        DataSourceEntity ds = dataSourceMapper.selectById(datasourceId);
        return ds != null && com.iqp.common.db.DialectHints.useBackquote(ds.getDbType()) ? "`" : "\"";
    }

    /** 标识符校验 + 引号包裹（防注入：仅字母数字下划线） */
    /**
     * 展示别名（业务名）：输出列用中文业务名而非英文技术名。
     * 安全校验：禁引号/反斜杠/分号/控制字符（引号包裹后不会逃逸），重名回退英文标识符。
     */
    private String displayAlias(String preferred, String fallback, Set<String> used) {
        String raw = preferred == null ? "" : preferred.trim();
        boolean safe = !raw.isEmpty()
                && raw.indexOf('\\') < 0 && raw.indexOf(';') < 0
                && raw.indexOf('"') < 0 && raw.indexOf('`') < 0
                && raw.chars().noneMatch(c -> c < 0x20 || c == 0x7f);
        if (safe && used.add(raw)) {
            return raw;
        }
        return fallback;
    }

    /** 展示别名引号包裹（displayAlias 已做安全校验，允许中文业务名） */
    private String quoteDisplay(String raw, String qc) {
        return qc + raw + qc;
    }

    static String q(String identifier, String quoteChar) {
        if (!SqlLiterals.isIdentifier(identifier)) {
            throw new BizException("非法标识符: " + identifier);
        }
        return quoteChar + identifier + quoteChar;
    }

    private static <T> List<T> dedup(List<T> list) {
        return new ArrayList<>(new LinkedHashSet<>(list));
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }

    // ==================== 表达式词法/递归下降解析 ====================

    private record Token(String type, String value) {
    }

    private static List<Token> tokenize(String expression) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < expression.length()) {
            char c = expression.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (Character.isDigit(c)) {
                int j = i;
                while (j < expression.length() && (Character.isDigit(expression.charAt(j)) || expression.charAt(j) == '.')) {
                    j++;
                }
                tokens.add(new Token("NUM", expression.substring(i, j)));
                i = j;
            } else if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (j < expression.length() && (Character.isLetterOrDigit(expression.charAt(j)) || expression.charAt(j) == '_')) {
                    j++;
                }
                tokens.add(new Token("IDENT", expression.substring(i, j)));
                i = j;
            } else if ("+-*/()".indexOf(c) >= 0) {
                tokens.add(new Token("OP", String.valueOf(c)));
                i++;
            } else {
                throw new BizException("表达式含非法字符: " + c);
            }
        }
        return tokens;
    }

    /** expr → term → factor */
    private static final class ExprParser {
        private final List<Token> tokens;
        private final Function<String, Expr> refResolver;
        private int pos;

        ExprParser(List<Token> tokens, Function<String, Expr> refResolver) {
            this.tokens = tokens;
            this.refResolver = refResolver;
        }

        Expr parse() {
            Expr e = expr();
            if (pos < tokens.size()) {
                throw new BizException("表达式解析失败，多余内容: " + tokens.get(pos).value());
            }
            return e;
        }

        private Expr expr() {
            Expr left = term();
            while (pos < tokens.size() && ("+".equals(tokens.get(pos).value()) || "-".equals(tokens.get(pos).value()))) {
                String op = tokens.get(pos).value();
                pos++;
                left = new Expr.Binary(op, left, term());
            }
            return left;
        }

        private Expr term() {
            Expr left = factor();
            while (pos < tokens.size() && ("*".equals(tokens.get(pos).value()) || "/".equals(tokens.get(pos).value()))) {
                String op = tokens.get(pos).value();
                pos++;
                left = new Expr.Binary(op, left, factor());
            }
            return left;
        }

        private Expr factor() {
            if (pos >= tokens.size()) {
                throw new BizException("表达式不完整");
            }
            Token t = tokens.get(pos++);
            if ("NUM".equals(t.type())) {
                return new Expr.Num(t.value());
            }
            if ("IDENT".equals(t.type())) {
                return refResolver.apply(t.value());
            }
            if ("(".equals(t.value())) {
                Expr inner = expr();
                expect(")");
                return inner;
            }
            throw new BizException("表达式解析失败: " + t.value());
        }

        private void expect(String value) {
            if (pos >= tokens.size() || !value.equals(tokens.get(pos).value())) {
                throw new BizException("表达式缺少 " + value);
            }
            pos++;
        }
    }
}
