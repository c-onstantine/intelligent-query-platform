package com.iqp.semantic.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iqp.common.exception.BizException;
import com.iqp.common.sql.SqlLiterals;
import com.iqp.datasource.entity.DataSourceEntity;
import com.iqp.datasource.mapper.DataSourceMapper;
import com.iqp.semantic.mapper.ColumnMetaMapper;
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
import java.time.temporal.ChronoUnit;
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
import com.iqp.semantic.entity.ColumnMetaEntity;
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
    private final ColumnMetaMapper columnMetaMapper;
    private final DataSourceMapper dataSourceMapper;
    private final ObjectMapper objectMapper;

    /** 请求级元数据上下文：一次 build 只加载一次模型/维度/度量/join，消除循环内 N+1。 */
    private final ThreadLocal<BuildContext> buildContext = new ThreadLocal<>();

    private static final class BuildContext {
        Long datasourceId;
        Map<Long, SemanticModelEntity> modelById = new HashMap<>();
        Map<String, SemanticModelEntity> modelByName = new HashMap<>();
        Map<Long, List<SmDimensionEntity>> dimensionsByModel = new HashMap<>();
        Map<Long, List<SmMeasureEntity>> measuresByModel = new HashMap<>();
        List<SmJoinEntity> joins = new ArrayList<>();
        /** "tableMetaId|column" -> column_meta.dataType，筛选参数按列类型绑定 */
        Map<String, String> columnTypes = new HashMap<>();
        DimRef timeRef;
        String granularity;
        String dbType;
    }

    // ==================== 对外结构 ====================

    @Data
    public static class QueryRequest {
        private List<String> metrics;
        private List<String> dimensions;
        private String timeDim;
        private TimeRange timeRange;
        private List<Filter> filters;
        private String comparison;
        /** 同期对齐：本月 1-12 号对比上月 1-12 号（仅 MOM/YOY 有效） */
        private Boolean alignSamePeriod;
        /** day/week/month/quarter/year；为空则不按时间粒度聚合 */
        private String granularity;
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

    public record BuiltSql(String sql, List<Object> params, List<String> outputColumns,
                           Map<String, Object> plan, Map<String, Object> metadata) {
    }

    /** inner SQL + 与 SELECT 顺序一致的展示别名列表（业务名优先，回退英文标识符） */
    private record InnerSql(String sql, List<String> aliases) {
    }

    // ==================== 表达式树 ====================

    sealed interface Expr permits Expr.Measure, Expr.Binary, Expr.Num, Expr.Call, Expr.Func {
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

        /** 通用函数：ROUND / ABS / GREATEST / LEAST / COALESCE */
        record Func(String name, List<Expr> args) implements Expr {
        }
    }

    private static class ResolvedMetric {
        final String name;
        final String label;
        final String mainModel;
        final Set<String> models;
        final Expr expr;
        String metricType = "SIMPLE";
        String unit;
        String format;
        Integer decimalScale;
        Set<String> allowedDimensions = Set.of();
        String metricTimeDim;
        String cumulativeType;
        Integer cumulativeWindow;

        ResolvedMetric(String name, String label, String mainModel, Set<String> models, Expr expr) {
            this.name = name;
            this.label = label;
            this.mainModel = mainModel;
            this.models = models;
            this.expr = expr;
        }

        String name() {
            return name;
        }

        String label() {
            return label;
        }

        String mainModel() {
            return mainModel;
        }

        Set<String> models() {
            return models;
        }

        Expr expr() {
            return expr;
        }
    }

    private record DimRef(String model, String dim) {
    }

    // ==================== 主入口 ====================

    public BuiltSql build(Long datasourceId, QueryRequest req) {
        beginContext(datasourceId);
        try {
            return buildInternal(datasourceId, req);
        } finally {
            buildContext.remove();
        }
    }

    private BuiltSql buildInternal(Long datasourceId, QueryRequest req) {
        if (req == null || req.getMetrics() == null || req.getMetrics().isEmpty()) {
            throw new BizException("至少指定一个指标");
        }
        List<String> metricNames = dedup(req.getMetrics());
        String comparison = normalizeComparison(req.getComparison());
        String granularity = normalizeGranularity(req.getGranularity());

        // 1. 解析指标（递归 + 环检测）
        List<ResolvedMetric> resolved = new ArrayList<>();
        for (String name : metricNames) {
            resolved.add(resolveMetric(datasourceId, name, new LinkedHashSet<>()));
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
            SmDimensionEntity dim = findDimension(requireModelByName(dr.model()), dr.dim());
            if (dim != null && dim.getLabel() != null && !dim.getLabel().isBlank()) {
                dimLabels.put(dr.model() + "." + dr.dim(), dim.getLabel().trim());
            }
        }
        DimRef timeRef = null;
        if (req.getTimeDim() != null && !req.getTimeDim().isBlank()) {
            try {
                timeRef = resolveDimRef(req.getTimeDim().trim(), involved);
            } catch (BizException e) {
                // 跨模型场景：时间维度可能只在 Join 目标模型中（如 order_items 查询时 order_date 在 orders 模型）
                timeRef = resolveDimRefInDatasource(req.getTimeDim().trim(), datasourceId);
            }
        } else {
            String rootModel = resolved.get(0).mainModel();
            SemanticModelEntity root = requireModelByName(rootModel);
            String preferred = resolved.get(0).metricTimeDim;
            String timeDim = preferred != null && !preferred.isBlank()
                    ? preferred : root.getDefaultTimeDim();
            if (timeDim != null && !timeDim.isBlank()) {
                requireDimension(root, timeDim);
                timeRef = new DimRef(rootModel, timeDim);
            }
        }
        if (granularity != null) {
            if (timeRef == null) {
                throw new BizException(400, "时间粒度查询需要时间维度，请为指标配置 metricTimeDim 或模型默认时间维度");
            }
            boolean present = false;
            for (DimRef d : dimRefs.values()) {
                if (d.model().equals(timeRef.model()) && d.dim().equals(timeRef.dim())) {
                    present = true;
                    break;
                }
            }
            if (!present) {
                dimRefs.put(timeRef.model() + "." + timeRef.dim(), timeRef);
            }
        }
        BuildContext held = ctx();
        if (held != null) {
            held.timeRef = timeRef;
            held.granularity = granularity;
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
        validateAllowedDimensions(resolved, dimRefs, filterRefs, timeRef);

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
        if (timeRef != null) {
            involved.add(timeRef.model());
        }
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
            LocalDate[] prev = shift(start, end, comparison, Boolean.TRUE.equals(req.getAlignSamePeriod()));
            List<Object> prevParams = new ArrayList<>();
            InnerSql prevInner = buildInnerSql(qc, resolved, dimRefs, dimLabels, plan, timeRef, prev[0], prev[1],
                    req.getFilters(), filterRefs, prevParams, limit, false);
            params.addAll(curParams);
            params.addAll(prevParams);

            List<String> dimAliases = curInner.aliases();
            int dimCount = dimRefs.size();
            List<String> metricAliases = dimAliases.subList(dimCount, dimAliases.size());
            StringBuilder sql = new StringBuilder("SELECT ");
            List<String> cols = new ArrayList<>();
            for (String d : dimAliases.subList(0, dimCount)) {
                cols.add("cur." + quoteDisplay(d, qc) + " AS " + quoteDisplay(d, qc));
            }
            List<String> output = new ArrayList<>(dimAliases.subList(0, dimCount));
            for (int i = 0; i < metricAliases.size(); i++) {
                String metricAlias = metricAliases.get(i);
                if (metricAliases.size() == 1) {
                    cols.add("cur." + quoteDisplay(metricAlias, qc) + " AS cur_value");
                    cols.add("prev." + quoteDisplay(metricAlias, qc) + " AS prev_value");
                    cols.add("(cur." + quoteDisplay(metricAlias, qc) + " - prev."
                            + quoteDisplay(metricAlias, qc) + ") AS change_value");
                    cols.add("(CAST((cur." + quoteDisplay(metricAlias, qc) + " - prev."
                            + quoteDisplay(metricAlias, qc) + ") AS DECIMAL(38,10)) / NULLIF(prev."
                            + quoteDisplay(metricAlias, qc) + ", 0)) AS change_rate");
                    output.addAll(List.of("cur_value", "prev_value", "change_value", "change_rate"));
                } else {
                    String base = resolved.get(i).name;
                    cols.add("cur." + quoteDisplay(metricAlias, qc) + " AS " + qc + base + "_cur" + qc);
                    cols.add("prev." + quoteDisplay(metricAlias, qc) + " AS " + qc + base + "_prev" + qc);
                    cols.add("(CAST((cur." + quoteDisplay(metricAlias, qc) + " - prev."
                            + quoteDisplay(metricAlias, qc) + ") AS DECIMAL(38,10)) / NULLIF(prev."
                            + quoteDisplay(metricAlias, qc) + ", 0)) AS " + qc + base + "_change_rate" + qc);
                    output.addAll(List.of(base + "_cur", base + "_prev", base + "_change_rate"));
                }
            }
            sql.append(String.join(", ", cols));
            sql.append(" FROM (").append(curInner.sql()).append(") cur LEFT JOIN (").append(prevInner.sql()).append(") prev ON ");
            List<String> on = new ArrayList<>();
            for (String d : dimAliases.subList(0, dimCount)) {
                on.add("cur." + quoteDisplay(d, qc) + " = prev." + quoteDisplay(d, qc));
            }
            sql.append(on.isEmpty() ? "1=1" : String.join(" AND ", on));
            if (dimCount > 0) {
                // 有分组才需要截断行数：单行对比结果加 LIMIT 没有意义，LIMIT 0 还会把预览查成空结果
                sql.append(" ORDER BY cur.").append(quoteDisplay(metricAliases.get(0), qc)).append(" DESC");
                if (limit > 0) {
                    sql.append(" LIMIT ").append(limit);
                }
            }
            return new BuiltSql(sql.toString(), params, output, buildPlanView(resolved, plan, dimRefs, timeRef, granularity),
                    buildMetadata(resolved, granularity));
        }

        InnerSql inner = buildInnerSql(qc, resolved, dimRefs, dimLabels, plan, timeRef, start, end,
                req.getFilters(), filterRefs, params, limit, true);
        return new BuiltSql(inner.sql(), params, inner.aliases(),
                buildPlanView(resolved, plan, dimRefs, timeRef, granularity), buildMetadata(resolved, granularity));
    }

    // ==================== inner SQL ====================

    private String emitMetric(ResolvedMetric metric, JoinPlan plan, String qc, List<Object> params,
                              DimRef timeRef, Map<String, DimRef> dimRefs) {
        String base = emit(metric.expr(), plan, qc, params);
        if (metric.cumulativeType == null || metric.cumulativeType.isBlank()) {
            return base;
        }
        if (timeRef == null) {
            throw new BizException("累计指标 " + metric.name + " 必须指定时间维度");
        }
        String timeCol = plan.aliasOf(timeRef.model()) + "." + q(timeRef.dim(), qc);
        BuildContext held = ctx();
        String groupedTime = held != null && held.granularity != null
                ? dateTrunc(held.granularity, timeCol) : timeCol;
        String partition;
        switch (metric.cumulativeType.toUpperCase()) {
            case "MTD" -> partition = dateTrunc("month", groupedTime);
            case "YTD" -> partition = dateTrunc("year", groupedTime);
            case "ROLLING" -> partition = "1";
            default -> throw new BizException("累计方式仅支持 MTD/YTD/ROLLING");
        }
        int window = metric.cumulativeWindow == null ? 30 : Math.max(1, metric.cumulativeWindow);
        String frame = "ROLLING".equalsIgnoreCase(metric.cumulativeType)
                ? window + " PRECEDING" : "UNBOUNDED PRECEDING";
        return "SUM(" + base + ") OVER (PARTITION BY " + partition + " ORDER BY " + groupedTime
                + " ROWS BETWEEN " + frame + " AND CURRENT ROW)";
    }

    private String dateTrunc(String granularity, String expression) {
        BuildContext held = ctx();
        return DialectHints.dateTrunc(held == null ? null : held.dbType, granularity, expression);
    }

    private String normalizeGranularity(String granularity) {
        if (granularity == null || granularity.isBlank()) {
            return null;
        }
        String value = granularity.trim().toLowerCase();
        if (!Set.of("day", "week", "month", "quarter", "year").contains(value)) {
            throw new BizException(400, "时间粒度仅支持 day/week/month/quarter/year");
        }
        return value;
    }

    private void validateAllowedDimensions(List<ResolvedMetric> metrics, Map<String, DimRef> dims,
                                           Map<String, DimRef> filters, DimRef timeRef) {
        for (ResolvedMetric metric : metrics) {
            if (metric.allowedDimensions == null || metric.allowedDimensions.isEmpty()) {
                continue;
            }
            for (DimRef ref : dims.values()) {
                assertAllowed(metric, ref, "维度");
            }
            for (DimRef ref : filters.values()) {
                assertAllowed(metric, ref, "筛选维度");
            }
            if (timeRef != null) {
                assertAllowed(metric, timeRef, "时间维度");
            }
        }
    }

    private void assertAllowed(ResolvedMetric metric, DimRef ref, String kind) {
        if (metric.allowedDimensions.contains(ref.dim())
                || metric.allowedDimensions.contains(ref.model() + "." + ref.dim())
                || metric.allowedDimensions.contains("metric_time")) {
            return;
        }
        throw new BizException(400, "指标 " + metric.name + " 不允许按" + kind + " " + ref.dim() + " 查询");
    }

    private Map<String, Object> buildPlanView(List<ResolvedMetric> metrics, JoinPlan plan,
                                               Map<String, DimRef> dims, DimRef timeRef, String granularity) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("models", new ArrayList<>(plan.aliases().keySet()));
        view.put("aliases", plan.aliases());
        List<Map<String, Object>> edges = new ArrayList<>();
        for (SmJoinEntity e : plan.edges()) {
            Map<String, Object> edge = new LinkedHashMap<>();
            edge.put("leftModelId", e.getLeftModelId());
            edge.put("rightModelId", e.getRightModelId());
            edge.put("leftColumn", e.getLeftColumn());
            edge.put("rightColumn", e.getRightColumn());
            edge.put("joinType", e.getJoinType());
            edge.put("relationship", e.getRelationship() == null ? "MANY_TO_ONE" : e.getRelationship());
            edges.add(edge);
        }
        view.put("joinEdges", edges);
        view.put("dimensions", dims.keySet());
        view.put("timeDim", timeRef == null ? null : timeRef.model() + "." + timeRef.dim());
        view.put("granularity", granularity);
        List<Map<String, Object>> metricViews = new ArrayList<>();
        for (ResolvedMetric metric : metrics) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", metric.name);
            item.put("type", metric.metricType);
            item.put("mainModel", metric.mainModel);
            item.put("expression", metric.expr.toString());
            metricViews.add(item);
        }
        view.put("metrics", metricViews);
        return view;
    }

    private Map<String, Object> buildMetadata(List<ResolvedMetric> metrics, String granularity) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (ResolvedMetric metric : metrics) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", metric.name);
            item.put("unit", metric.unit);
            item.put("format", metric.format);
            item.put("decimalScale", metric.decimalScale);
            items.add(item);
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("metrics", items);
        meta.put("granularity", granularity);
        return meta;
    }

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
            String col = dimColumnExpr(dr, plan, qc, params);
            selects.add(col + " AS " + quoteDisplay(alias, qc));
            aliases.add(alias);
            groups.add(String.valueOf(selects.size()));
        }
        for (ResolvedMetric m : resolved) {
            // 输出列用指标业务名（中文），重名/非法回退指标名
            String alias = displayAlias(m.label(), m.name(), used);
            selects.add(emitMetric(m, plan, qc, params, timeRef, dimRefs) + " AS " + quoteDisplay(alias, qc));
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
                String col = plan.aliasOf(dr.model()) + "." + q(dr.dim(), qc);
                if ("IN".equals(op)) {
                    String[] values = f.getValue() == null ? new String[0] : f.getValue().split(",");
                    if (values.length == 0) {
                        throw new BizException("IN 过滤需要至少一个值");
                    }
                    List<String> marks = new ArrayList<>();
                    for (String v : values) {
                        marks.add("?");
                        params.add(filterValue(dr.model(), dr.dim(), v.trim()));
                    }
                    where.append(" AND ").append(col).append(" IN (").append(String.join(", ", marks)).append(")");
                } else {
                    where.append(" AND ").append(col).append(" ").append(op).append(" ?");
                    params.add(filterValue(dr.model(), f.getDim(), f.getValue()));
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
        if (withLimit && limit > 0 && !dimRefs.isEmpty()) {
            // 无分组的聚合结果是单行，LIMIT 既不改变结果也不该出现在 SQL 里，避免被误认为截断明细
            sql.append(" LIMIT ").append(limit);
        }
        return new InnerSql(sql.toString(), aliases);
    }

    private boolean isTimeDimension(DimRef dr) {
        SemanticModelEntity model = requireModelByName(dr.model());
        SmDimensionEntity dim = findDimension(model, dr.dim());
        return dim != null && DimType.TIME.name().equalsIgnoreCase(dim.getDimType());
    }

    /** 维度列表达式：enumDict 存在时编译为 CASE WHEN 值翻译（分组键 = 翻译后标签） */
    private String dimColumnExpr(DimRef dr, JoinPlan plan, String qc, List<Object> params) {
        String col = plan.aliasOf(dr.model()) + "." + q(dr.dim(), qc);
        SemanticModelEntity model = requireModelByName(dr.model());
        SmDimensionEntity dim = findDimension(model, dr.dim());
        BuildContext held = ctx();
        if (held != null && held.granularity != null && held.timeRef != null
                && held.timeRef.model().equals(dr.model()) && held.timeRef.dim().equals(dr.dim())) {
            return dateTrunc(held.granularity, col);
        }
        if (dim == null || dim.getEnumDict() == null || dim.getEnumDict().isBlank()) {
            return col;
        }
        try {
            JsonNode dict = objectMapper.readTree(dim.getEnumDict());
            if (!dict.isArray() || dict.isEmpty()) {
                return col;
            }
            // 数值列与文本标签在 CASE 里不能直接统一类型，比较主体与 ELSE 分支统一转文本
            String subject = isTextDataType(dimensionDataType(dr.model(), dr.dim())) ? col : asText(col);
            StringBuilder sb = new StringBuilder("CASE ").append(subject);
            for (JsonNode n : dict) {
                String value = n.path("value").asText(null);
                String label = n.path("label").asText(null);
                if (value == null || value.isBlank() || label == null) {
                    continue;
                }
                sb.append(" WHEN ? THEN ?");
                params.add(value.trim());
                params.add(label);
            }
            sb.append(" ELSE ").append(subject).append(" END");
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
                        params.add(filterValue(m.modelKey(), f.getDim(), v.trim()));
                    }
                    cond.append(fcol).append(" IN (").append(String.join(", ", marks)).append(")");
                } else {
                    cond.append(fcol).append(" ").append(op).append(" ?");
                    params.add(filterValue(m.modelKey(), f.getDim(), f.getValue()));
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
        if (expr instanceof Expr.Func f) {
            List<String> args = f.args().stream().map(a -> emit(a, plan, qc, params)).toList();
            return f.name() + "(" + String.join(", ", args) + ")";
        }
        throw new BizException("表达式生成失败");
    }

    // ==================== 指标解析 ====================

    /** 保存期全链路试编译：解析 + join + SQL 生成一次完成，把错误前移到配置期。 */
    public void validateCompiled(String metricName, Long datasourceId) {
        if (datasourceId == null) {
            throw new BizException("无法确定指标所属数据源");
        }
        QueryRequest request = new QueryRequest();
        request.setMetrics(List.of(metricName));
        request.setLimit(0);
        beginContext(datasourceId);
        try {
            buildInternal(datasourceId, request);
        } finally {
            buildContext.remove();
        }
    }

    private ResolvedMetric resolveMetric(Long datasourceId, String name, Set<String> path) {
        if (!path.add(name)) {
            throw new BizException("指标循环引用: " + String.join(" -> ", path) + " -> " + name);
        }
        try {
            MetricEntity metric = findMetricByName(datasourceId, name);
            if (metric == null) {
                throw new BizException(404, "指标不存在: " + name);
            }
            if (metric.getEnabled() == null || metric.getEnabled() != 1) {
                throw new BizException("指标 " + name + " 已停用");
            }
            ResolvedMetric resolved = switch (metric.getMetricType()) {
                case "SIMPLE" -> resolveSimple(metric);
                case "RATIO" -> resolveRatio(datasourceId, metric, path);
                case "DERIVED" -> resolveDerived(datasourceId, metric, path);
                case "CUMULATIVE" -> resolveCumulative(datasourceId, metric, path);
                case "CONVERSION" -> resolveConversion(datasourceId, metric, path);
                default -> throw new BizException("非法指标类型: " + metric.getMetricType());
            };
            resolved.metricType = metric.getMetricType();
            resolved.unit = metric.getUnit();
            resolved.format = metric.getFormat();
            resolved.decimalScale = metric.getDecimalScale();
            resolved.allowedDimensions = parseAllowedDimensions(metric.getAllowedDimensions());
            resolved.metricTimeDim = metric.getMetricTimeDim();
            return resolved;
        } finally {
            path.remove(name);
        }
    }

    private ResolvedMetric resolveCumulative(Long datasourceId, MetricEntity metric, Set<String> path) {
        String baseName = metric.getMeasureName();
        if (baseName == null || baseName.isBlank()) {
            throw new BizException("累计指标必须配置 base metric（measureName 字段）");
        }
        ResolvedMetric base = resolveMetric(datasourceId, baseName.trim(), path);
        if (!"SIMPLE".equals(base.metricType)) {
            throw new BizException("累计指标的 base metric 必须是 SIMPLE 指标: " + baseName);
        }
        ResolvedMetric resolved = new ResolvedMetric(metric.getName(), metric.getLabel(),
                base.mainModel(), base.models(), base.expr());
        resolved.cumulativeType = metric.getCumulativeType() == null ? "MTD" : metric.getCumulativeType();
        resolved.cumulativeWindow = metric.getCumulativeWindow();
        return resolved;
    }

    private ResolvedMetric resolveConversion(Long datasourceId, MetricEntity metric, Set<String> path) {
        ResolvedMetric resolved = resolveRatio(datasourceId, metric, path);
        resolved.metricType = "CONVERSION";
        return resolved;
    }

    private static Set<String> parseAllowedDimensions(String json) {
        if (json == null || json.isBlank()) {
            return Set.of();
        }
        Set<String> out = new LinkedHashSet<>();
        String text = json.trim();
        try {
            JsonNode node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(text);
            if (node.isArray()) {
                node.forEach(n -> {
                    String value = n.asText(null);
                    if (value != null && !value.isBlank()) {
                        out.add(value.trim());
                    }
                });
                return out;
            }
        } catch (Exception ignored) {
            // 兼容逗号分隔
        }
        for (String part : text.split(",")) {
            if (!part.isBlank()) {
                out.add(part.trim());
            }
        }
        return out;
    }

    private ResolvedMetric resolveSimple(MetricEntity metric) {
        String modelKey = requireModel(metric.getModelId()).getName();
        SmMeasureEntity measure = requireMeasure(modelKey, metric.getMeasureName());
        List<Filter> filters = parseMetricFilters(metric, modelKey);
        Expr expr = measureExpr(modelKey, measure, filters);
        return new ResolvedMetric(metric.getName(), metric.getLabel(), modelKey, Set.of(modelKey), expr);
    }

    private ResolvedMetric resolveRatio(Long datasourceId, MetricEntity metric, Set<String> path) {
        MetricEntity numRef = findMetricByName(datasourceId, metric.getNumeratorMeasure());
        MetricEntity denRef = findMetricByName(datasourceId, metric.getDenominatorMeasure());
        if (numRef != null && denRef != null) {
            // 新语义：分子分母引用指标（dbt ratio 风格），各自可带口径筛选
            ResolvedMetric num = resolveMetric(datasourceId, numRef.getName(), path);
            ResolvedMetric den = resolveMetric(datasourceId, denRef.getName(), path);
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

    private MetricEntity findMetricByName(Long datasourceId, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        LambdaQueryWrapper<MetricEntity> wrapper = new LambdaQueryWrapper<MetricEntity>()
                .eq(MetricEntity::getName, name.trim());
        if (datasourceId != null) {
            wrapper.eq(MetricEntity::getDatasourceId, datasourceId);
        }
        MetricEntity metric = metricMapper.selectOne(wrapper.last("LIMIT 1"));
        if (metric == null && datasourceId != null) {
            // 兼容迁移前未回填数据源的存量指标
            metric = metricMapper.selectOne(new LambdaQueryWrapper<MetricEntity>()
                    .eq(MetricEntity::getName, name.trim())
                    .isNull(MetricEntity::getDatasourceId).last("LIMIT 1"));
        }
        return metric;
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

    private ResolvedMetric resolveDerived(Long datasourceId, MetricEntity metric, Set<String> path) {
        String expression = metric.getExpression();
        if (expression == null || expression.isBlank()) {
            throw new BizException("DERIVED 指标 " + metric.getName() + " 缺少表达式");
        }
        Function<String, Expr> refResolver = refName -> resolveMetric(datasourceId, refName, path).expr();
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
        } else if (expr instanceof Expr.Func f) {
            for (Expr arg : f.args()) {
                collectInto(arg, out);
            }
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
        // 半累加度量（余额、库存）：跨期不能 SUM，按 LAST/FIRST 取期末/期初快照。
        if (measure.getNonAdditive() != null && measure.getNonAdditive() == 1
                && aggFn != AggFunction.NONE && aggFn != AggFunction.COUNT
                && aggFn != AggFunction.COUNT_DISTINCT) {
            String mode = measure.getNonAdditiveMode() == null ? "LAST" : measure.getNonAdditiveMode();
            aggFn = "FIRST".equalsIgnoreCase(mode) ? AggFunction.MIN : AggFunction.MAX;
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
            // 业务标签兜底：LLM/前端常传中文维度标签（如“区域”→“region”）
            for (String modelKey : involved) {
                SemanticModelEntity model = requireModelByName(modelKey);
                for (SmDimensionEntity dim : dimensionsOf(model)) {
                    if (dim.getLabel() != null && dim.getLabel().trim().equalsIgnoreCase(ref)
                            && dim.getName() != null) {
                        return new DimRef(modelKey, dim.getName());
                    }
                }
                // 时间别名兜底：月份/日期/时间等统一落到模型默认时间维度
                boolean timeAlias = ref.contains("月") || ref.contains("日期") || ref.contains("时间")
                        || ref.contains("日") || ref.contains("季度") || ref.contains("年");
                if (timeAlias && model.getDefaultTimeDim() != null) {
                    return new DimRef(modelKey, model.getDefaultTimeDim());
                }
            }
            throw new BizException(404, "维度不存在: " + ref + "（若属于其它模型请用 模型名.维度名 引用）");
        }
        throw new BizException("维度 " + ref + " 存在于多个模型（" + String.join("、", hits) + "），请用 模型名.维度名 指定");
    }

    /** 跨模型兜底：在同数据源全部模型中搜索维度（用于 timeDim 跨模型场景） */
    private DimRef resolveDimRefInDatasource(String ref, Long datasourceId) {
        BuildContext ctx = ctx();
        if (ref.contains(".")) {
            String modelKey = ref.substring(0, ref.indexOf('.'));
            String dim = ref.substring(ref.indexOf('.') + 1);
            SemanticModelEntity model = ctx.modelByName.get(modelKey);
            if (model == null) {
                throw new BizException(404, "维度不存在: " + ref + "（模型 " + modelKey + " 不存在）");
            }
            requireDimension(model, dim);
            return new DimRef(modelKey, dim);
        }
        List<String> hits = new ArrayList<>();
        for (Map.Entry<String, SemanticModelEntity> entry : ctx.modelByName.entrySet()) {
            SemanticModelEntity model = entry.getValue();
            if (!datasourceId.equals(model.getDatasourceId())) {
                continue;
            }
            if (dimensionExists(model, ref)) {
                hits.add(entry.getKey());
            }
        }
        if (hits.isEmpty()) {
            throw new BizException(404, "维度不存在: " + ref + "（若属于其它模型请用 模型名.维度名 引用）");
        }
        if (hits.size() > 1) {
            throw new BizException("维度 " + ref + " 存在于多个模型（" + String.join("、", hits) + "），请用 模型名.维度名 指定");
        }
        return new DimRef(hits.get(0), ref);
    }

    private String dimAlias(String ref) {
        return ref.contains(".") ? ref.substring(ref.indexOf('.') + 1) : ref;
    }

    private boolean dimensionExists(SemanticModelEntity model, String dim) {
        return findDimension(model, dim) != null;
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

    private void beginContext(Long datasourceId) {
        BuildContext ctx = new BuildContext();
        ctx.datasourceId = datasourceId;
        List<SemanticModelEntity> models = modelMapper.selectList(new LambdaQueryWrapper<SemanticModelEntity>()
                .eq(SemanticModelEntity::getDatasourceId, datasourceId));
        for (SemanticModelEntity model : models) {
            ctx.modelById.put(model.getId(), model);
            ctx.modelByName.put(model.getName(), model);
        }
        List<Long> modelIds = models.stream().map(SemanticModelEntity::getId).toList();
        if (!modelIds.isEmpty()) {
            for (SmDimensionEntity dim : dimensionMapper.selectList(new LambdaQueryWrapper<SmDimensionEntity>()
                    .in(SmDimensionEntity::getModelId, modelIds))) {
                ctx.dimensionsByModel.computeIfAbsent(dim.getModelId(), k -> new ArrayList<>()).add(dim);
            }
            for (SmMeasureEntity measure : measureMapper.selectList(new LambdaQueryWrapper<SmMeasureEntity>()
                    .in(SmMeasureEntity::getModelId, modelIds))) {
                ctx.measuresByModel.computeIfAbsent(measure.getModelId(), k -> new ArrayList<>()).add(measure);
            }
        }
        ctx.joins = joinMapper.selectList(null);
        List<Long> tableIds = models.stream().map(SemanticModelEntity::getTableMetaId)
                .filter(id -> id != null).distinct().toList();
        if (!tableIds.isEmpty()) {
            for (ColumnMetaEntity col : columnMetaMapper.selectList(new LambdaQueryWrapper<ColumnMetaEntity>()
                    .in(ColumnMetaEntity::getTableMetaId, tableIds))) {
                if (col.getColumnName() != null) {
                    ctx.columnTypes.put(col.getTableMetaId() + "|" + col.getColumnName().toLowerCase(),
                            col.getDataType());
                }
            }
        }
        DataSourceEntity ds = dataSourceMapper.selectById(datasourceId);
        ctx.dbType = ds == null ? null : ds.getDbType();
        buildContext.set(ctx);
    }

    private BuildContext ctx() {
        return buildContext.get();
    }

    private List<SmDimensionEntity> dimensionsOf(SemanticModelEntity model) {
        BuildContext ctx = ctx();
        if (ctx == null) {
            return dimensionMapper.selectList(new LambdaQueryWrapper<SmDimensionEntity>()
                    .eq(SmDimensionEntity::getModelId, model.getId()));
        }
        return ctx.dimensionsByModel.computeIfAbsent(model.getId(), id ->
                dimensionMapper.selectList(new LambdaQueryWrapper<SmDimensionEntity>()
                        .eq(SmDimensionEntity::getModelId, id)));
    }

    private List<SmMeasureEntity> measuresOf(SemanticModelEntity model) {
        BuildContext ctx = ctx();
        if (ctx == null) {
            return measureMapper.selectList(new LambdaQueryWrapper<SmMeasureEntity>()
                    .eq(SmMeasureEntity::getModelId, model.getId()));
        }
        return ctx.measuresByModel.computeIfAbsent(model.getId(), id ->
                measureMapper.selectList(new LambdaQueryWrapper<SmMeasureEntity>()
                        .eq(SmMeasureEntity::getModelId, id)));
    }

    private SmDimensionEntity findDimension(SemanticModelEntity model, String dimName) {
        for (SmDimensionEntity dim : dimensionsOf(model)) {
            if (dim.getName() != null && dim.getName().equalsIgnoreCase(dimName)) {
                return dim;
            }
        }
        return null;
    }

    /** 维度底层物理列类型（column_meta.dataType）；取不到时返回 null，按文本处理 */
    private String dimensionDataType(String modelKey, String dimensionName) {
        SemanticModelEntity model = requireModelByName(modelKey);
        if (model.getTableMetaId() == null) {
            return null;
        }
        SmDimensionEntity dim = findDimension(model, dimensionName);
        String column = dimensionName;
        if (dim != null) {
            column = dim.getColumnName() == null || dim.getColumnName().isBlank()
                    ? dim.getName() : dim.getColumnName();
        }
        if (column == null || column.isBlank()) {
            return null;
        }
        String key = model.getTableMetaId() + "|" + column.toLowerCase();
        BuildContext held = ctx();
        if (held != null && held.columnTypes.containsKey(key)) {
            return held.columnTypes.get(key);
        }
        ColumnMetaEntity meta = columnMetaMapper.selectOne(new LambdaQueryWrapper<ColumnMetaEntity>()
                .eq(ColumnMetaEntity::getTableMetaId, model.getTableMetaId())
                .eq(ColumnMetaEntity::getColumnName, column).last("LIMIT 1"));
        String dataType = meta == null ? null : meta.getDataType();
        if (held != null) {
            held.columnTypes.put(key, dataType);
        }
        return dataType;
    }

    /**
     * 按列类型绑定筛选参数。
     * 字符串参数直接绑到 smallint/date 等列上，PostgreSQL 会报 operator does not exist，
     * 因此数值/布尔/日期/时间戳列必须按原生类型绑定；值不匹配时提前给出可读报错。
     */
    private Object filterValue(String modelKey, String dimensionName, String raw) {
        if (raw == null) {
            return null;
        }
        String type = dimensionDataType(modelKey, dimensionName);
        String t = type == null ? "" : type.toLowerCase();
        String value = raw.trim();
        if (isNumericDataType(t)) {
            if (!value.matches("[+-]?(\\d+(?:\\.\\d*)?|\\.\\d+)")
                    && !value.matches("[+-]?\\d+[eE][+-]?\\d+")) {
                throw new BizException("维度 " + dimensionName + " 为数值类型(" + type + ")，筛选值「"
                        + raw + "」不是合法数字");
            }
            return new java.math.BigDecimal(value);
        }
        if (t.contains("bool")) {
            String v = value.toLowerCase();
            if (Set.of("true", "1", "t", "yes", "y").contains(v)) {
                return Boolean.TRUE;
            }
            if (Set.of("false", "0", "f", "no", "n").contains(v)) {
                return Boolean.FALSE;
            }
            throw new BizException("维度 " + dimensionName + " 为布尔类型，筛选值「" + raw + "」只能是 true/false");
        }
        if (t.contains("timestamp") || t.contains("datetime")) {
            try {
                String normalized = value.replace('/', '-').replace(' ', 'T');
                java.time.LocalDateTime ts = normalized.length() <= 10
                        ? java.time.LocalDate.parse(normalized).atStartOfDay()
                        : java.time.LocalDateTime.parse(normalized);
                return java.sql.Timestamp.valueOf(ts);
            } catch (Exception e) {
                throw new BizException("维度 " + dimensionName + " 为时间类型，筛选值「" + raw
                        + "」需为 yyyy-MM-dd 或 yyyy-MM-dd HH:mm:ss");
            }
        }
        if (t.contains("date")) {
            try {
                return java.sql.Date.valueOf(java.time.LocalDate.parse(value.replace('/', '-')));
            } catch (Exception e) {
                throw new BizException("维度 " + dimensionName + " 为日期类型，筛选值「" + raw + "」需为 yyyy-MM-dd");
            }
        }
        if (t.equals("time") || t.startsWith("time ")) {
            try {
                return java.sql.Time.valueOf(java.time.LocalTime.parse(value));
            } catch (Exception e) {
                throw new BizException("维度 " + dimensionName + " 为时间类型，筛选值「" + raw + "」需为 HH:mm:ss");
            }
        }
        return raw;
    }

    private boolean isNumericDataType(String type) {
        return Set.of("smallint", "int2", "integer", "int", "int4", "bigint", "int8", "tinyint", "mediumint",
                "serial", "smallserial", "bigserial", "numeric", "decimal", "dec", "number", "real", "float",
                "double", "double precision", "money").contains(type);
    }

    /** 文本类型判定；类型未知时按文本处理，保持原有 SQL 形态 */
    private boolean isTextDataType(String type) {
        if (type == null || type.isBlank()) {
            return true;
        }
        String t = type.toLowerCase();
        for (String name : Set.of("char", "text", "string", "clob", "uuid", "enum", "set", "json", "citext", "name")) {
            if (t.contains(name)) {
                return true;
            }
        }
        return false;
    }

    /** 非文本列转文本，用于 enumDict 的 CASE 翻译统一类型 */
    private String asText(String expression) {
        BuildContext held = ctx();
        String dbType = held == null ? null : held.dbType;
        return "CAST(" + expression + " AS " + (DialectHints.useBackquote(dbType) ? "CHAR(255)" : "TEXT") + ")";
    }

    private JoinGraph loadGraph(Long datasourceId) {
        Map<Long, SemanticModelEntity> byId = new HashMap<>();
        Map<String, SemanticModelEntity> byName = new HashMap<>();
        BuildContext held = ctx();
        if (held != null && datasourceId.equals(held.datasourceId)) {
            byId.putAll(held.modelById);
            byName.putAll(held.modelByName);
        } else {
            modelMapper.selectList(new LambdaQueryWrapper<SemanticModelEntity>()
                    .eq(SemanticModelEntity::getDatasourceId, datasourceId)).forEach(m -> {
                byId.put(m.getId(), m);
                byName.put(m.getName(), m);
            });
        }
        Map<Long, List<SmJoinEntity>> adjacency = new HashMap<>();
        List<SmJoinEntity> joins = held != null && datasourceId.equals(held.datasourceId)
                ? held.joins : joinMapper.selectList(null);
        joins.forEach(j -> {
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

    /** 归因等上层能力复用：解析时间区间（period 或 start/end） */
    public LocalDate[] resolveRange(TimeRange range) {
        return resolveTimeRange(range);
    }

    /** 归因等上层能力复用：按对比周期平移时间区间，与比较查询的 prev 口径保持一致 */
    public LocalDate[] shiftRange(LocalDate start, LocalDate end, String comparison, boolean alignSamePeriod) {
        return shift(start, end, normalizeComparison(comparison), alignSamePeriod);
    }

    private LocalDate[] shift(LocalDate start, LocalDate end, String comparison, boolean alignSamePeriod) {
        LocalDate prevStart = switch (comparison) {
            case "YOY" -> start.minusYears(1);
            case "MOM" -> start.minusMonths(1);
            default -> start.minusDays(1);
        };
        if (!alignSamePeriod) {
            return switch (comparison) {
                case "YOY" -> new LocalDate[]{start.minusYears(1), end.minusYears(1)};
                case "MOM" -> new LocalDate[]{start.minusMonths(1), end.minusMonths(1)};
                default -> new LocalDate[]{start.minusDays(1), end.minusDays(1)};
            };
        }
        long days = ChronoUnit.DAYS.between(start, end);
        LocalDate prevEnd = prevStart.plusDays(days);
        LocalDate cap = switch (comparison) {
            case "YOY" -> prevStart.plusYears(1).minusDays(1);
            case "MOM" -> YearMonth.from(prevStart).atEndOfMonth();
            default -> prevStart;
        };
        return new LocalDate[]{prevStart, prevEnd.isAfter(cap) ? cap : prevEnd};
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
        BuildContext held = ctx();
        if (held != null && held.modelById.containsKey(id)) {
            return held.modelById.get(id);
        }
        SemanticModelEntity model = modelMapper.selectById(id);
        if (model == null) {
            throw new BizException(404, "模型不存在: id=" + id);
        }
        return model;
    }

    private SemanticModelEntity requireModelByName(String name) {
        BuildContext held = ctx();
        if (held != null && held.modelByName.containsKey(name)) {
            return held.modelByName.get(name);
        }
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
        for (SmMeasureEntity measure : measuresOf(model)) {
            if (measureName.equals(measure.getName())) {
                return measure;
            }
        }
        throw new BizException(404, "度量不存在: " + modelKey + "." + measureName);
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
            } else if (c == '[') {
                // 方括号引用指标名：[paid_gmv]，与「插入引用」生成的写法保持一致
                int j = i + 1;
                while (j < expression.length() && expression.charAt(j) != ']') {
                    if (expression.charAt(j) == '[') {
                        throw new BizException("表达式方括号引用不支持嵌套: "
                                + expression.substring(i, j + 1));
                    }
                    j++;
                }
                if (j >= expression.length()) {
                    throw new BizException("表达式缺少右方括号 ]: " + expression.substring(i));
                }
                String ref = expression.substring(i + 1, j).trim();
                if (ref.isEmpty()) {
                    throw new BizException("表达式包含空的指标引用 []");
                }
                tokens.add(new Token("REF", ref));
                i = j + 1;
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
            } else if ("+-*/(),".indexOf(c) >= 0) {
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
            if ("REF".equals(t.type())) {
                return refResolver.apply(t.value());
            }
            if ("IDENT".equals(t.type())) {
                if (pos < tokens.size() && "(".equals(tokens.get(pos).value())) {
                    pos++;
                    String fn = t.value().toUpperCase();
                    if (!Set.of("ROUND", "ABS", "GREATEST", "LEAST", "COALESCE").contains(fn)) {
                        throw new BizException("表达式函数不支持: " + t.value());
                    }
                    List<Expr> args = new ArrayList<>();
                    if (pos < tokens.size() && !")".equals(tokens.get(pos).value())) {
                        args.add(expr());
                        while (pos < tokens.size() && ",".equals(tokens.get(pos).value())) {
                            pos++;
                            args.add(expr());
                        }
                    }
                    expect(")");
                    if (("ROUND".equals(fn) || "ABS".equals(fn) || "COALESCE".equals(fn))
                            && (args.isEmpty() || args.size() > 2)) {
                        throw new BizException(fn + " 参数数量不合法");
                    }
                    if (("GREATEST".equals(fn) || "LEAST".equals(fn)) && args.size() < 2) {
                        throw new BizException(fn + " 至少需要两个参数");
                    }
                    return new Expr.Func(fn, args);
                }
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
