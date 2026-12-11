package com.iqp.insight.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iqp.chat.service.LlmInvoker;
import com.iqp.chat.support.TraceContext;
import com.iqp.common.exception.BizException;
import com.iqp.common.service.AppConfigService;
import com.iqp.datasource.entity.DataSourceEntity;
import com.iqp.datasource.mapper.DataSourceMapper;
import com.iqp.llm.service.LlmClient;
import com.iqp.nl2sql.service.TargetQueryExecutor;
import com.iqp.security.service.PermissionService;
import com.iqp.security.service.SecurityQueryExecutor;
import com.iqp.security.support.CurrentUser;
import com.iqp.semantic.entity.MetricEntity;
import com.iqp.semantic.entity.SemanticModelEntity;
import com.iqp.semantic.entity.SmDimensionEntity;
import com.iqp.semantic.entity.SmMeasureEntity;
import com.iqp.semantic.mapper.MetricMapper;
import com.iqp.semantic.mapper.SemanticModelMapper;
import com.iqp.semantic.mapper.SmDimensionMapper;
import com.iqp.semantic.mapper.SmMeasureMapper;
import com.iqp.semantic.service.MetricQueryEngine;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 指标波动归因：总量 → 按维度成员拆解 → 贡献度排序。
 * 数值全部由代码计算，LLM 只负责把已算好的数字改写成结论。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AttributionService {

    private static final int MAX_TOP_N = 10;
    private static final int MEMBER_LIMIT = 1000;
    private static final String CHANNEL = "ATTRIBUTION";

    private final MetricQueryEngine queryEngine;
    private final SecurityQueryExecutor securityQueryExecutor;
    private final MetricMapper metricMapper;
    private final SemanticModelMapper modelMapper;
    private final SmDimensionMapper dimensionMapper;
    private final SmMeasureMapper measureMapper;
    private final DataSourceMapper dataSourceMapper;
    private final PermissionService permissionService;
    private final AppConfigService appConfigService;
    private final LlmInvoker llmInvoker;
    private final ObjectMapper objectMapper;

    /** 归因结论是可选增强：用独立线程池加超时，避免外部 LLM 抖动拖垮接口响应 */
    private final ExecutorService llmExecutor = Executors.newFixedThreadPool(2, r -> {
        Thread thread = new Thread(r, "iqp-attribution-llm");
        thread.setDaemon(true);
        return thread;
    });

    /** LLM 熔断截止时间：调用失败后暂停一段时间，不再拖慢接口 */
    private final java.util.concurrent.atomic.AtomicLong llmBlockedUntil =
            new java.util.concurrent.atomic.AtomicLong(0);

    @Data
    public static class AttributeRequest {
        private Long datasourceId;
        private String metric;
        private MetricQueryEngine.TimeRange timeRange;
        private String comparison;
        private Boolean alignSamePeriod;
        private String dimension;
        private Integer topN;
    }

    @Data
    public static class ContributionItem {
        private String member;
        private BigDecimal cur;
        private BigDecimal prev;
        private BigDecimal change;
        private BigDecimal changeRate;
        private BigDecimal contribution;
        private boolean newMember;
    }

    public Map<String, Object> attribute(AttributeRequest req) {
        long startMs = System.currentTimeMillis();
        if (req == null) {
            throw new BizException("请求体不能为空");
        }
        Long datasourceId = req.getDatasourceId();
        if (datasourceId == null) {
            throw new BizException("datasourceId 不能为空");
        }
        DataSourceEntity ds = dataSourceMapper.selectById(datasourceId);
        if (ds == null) {
            throw new BizException(404, "数据源不存在");
        }
        Long userId = CurrentUser.require();
        Set<Long> visible = permissionService.visibleDatasourceIds(userId);
        if (visible != null && !visible.contains(datasourceId)) {
            throw new BizException(403, "无该数据源权限");
        }
        String metricName = req.getMetric() == null ? "" : req.getMetric().trim();
        if (metricName.isEmpty()) {
            throw new BizException("metric 不能为空");
        }
        if (req.getTimeRange() == null) {
            throw new BizException("timeRange 不能为空（period 或 start/end）");
        }
        String comparison = normalizeComparison(req.getComparison());
        boolean align = Boolean.TRUE.equals(req.getAlignSamePeriod());

        MetricEntity metric = findMetric(datasourceId, metricName);
        if (metric == null) {
            throw new BizException(400, "指标不存在或不属于该数据源: " + metricName);
        }
        if (metric.getEnabled() != null && metric.getEnabled() == 0) {
            throw new BizException(400, "指标已停用: " + metricName);
        }

        LocalDate[] range = queryEngine.resolveRange(req.getTimeRange());
        LocalDate[] prevRange = queryEngine.shiftRange(range[0], range[1], comparison, align);

        TraceContext ctx = TraceContext.builder()
                .traceId(UUID.randomUUID().toString())
                .userId(userId)
                .build();

        Map<String, Object> totalRow = queryTotal(ctx, datasourceId, metricName, range, comparison, align);
        BigDecimal totalCur = dec(totalRow.get("cur_value"));
        BigDecimal totalPrev = dec(totalRow.get("prev_value"));
        BigDecimal totalChange;
        String mode;
        if (totalPrev == null && totalCur == null) {
            mode = "EMPTY";
            totalChange = BigDecimal.ZERO;
        } else if (totalPrev == null) {
            mode = "NO_BASE";
            totalChange = totalCur == null ? BigDecimal.ZERO : totalCur;
        } else if (totalCur == null) {
            mode = "NO_BASE";
            totalChange = BigDecimal.ZERO;
        } else if (totalChangeOf(totalCur, totalPrev).compareTo(BigDecimal.ZERO) == 0) {
            mode = "FLAT";
            totalChange = BigDecimal.ZERO;
        } else {
            mode = "DECOMPOSE";
            totalChange = totalChangeOf(totalCur, totalPrev);
        }

        // 只有可加指标（SUM/COUNT 且未标记不可加）才满足「各成员变化之和 = 总量变化」，
        // 比率、占比、派生、累计类指标做贡献度拆分会产生误导性的残差
        boolean additive = isAdditive(metric);
        if ("DECOMPOSE".equals(mode) && !additive) {
            mode = "NON_ADDITIVE";
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("metric", metricName);
        out.put("label", metric.getLabel());
        out.put("comparison", comparison);
        out.put("aligned", align);
        out.put("period", periodView(range, prevRange));
        out.put("total", totalView(totalCur, totalPrev, totalChange));
        out.put("mode", mode);

        List<DimCandidate> candidates = candidateDimensions(datasourceId, metric);
        out.put("candidateDimensions", candidates);

        String dimension = req.getDimension() == null ? null : req.getDimension().trim();
        if (dimension != null && dimension.isEmpty()) {
            dimension = null;
        }
        final String requestedDim = dimension;
        if (requestedDim != null && !candidates.isEmpty()
                && candidates.stream().noneMatch(c -> c.name.equals(requestedDim))) {
            throw new BizException(400, "指标 " + metricName + " 不允许按维度 " + requestedDim + " 归因");
        }
        out.put("dimension", dimension);
        out.put("dimensionLabel", dimension == null ? null : labelOf(candidates, dimension));

        int topN = req.getTopN() == null ? 5 : Math.max(1, Math.min(MAX_TOP_N, req.getTopN()));
        List<ContributionItem> items = List.of();
        ContributionItem others = null;
        if (dimension != null) {
            items = breakdown(ctx, datasourceId, metricName, dimension, range, comparison, align, topN,
                    totalChange, additive);
            others = items.isEmpty() || !additive ? null : residual(items, totalChange, totalCur, totalPrev);
        }
        out.put("items", items);
        out.put("others", others);
        out.put("top", items.isEmpty() ? null : topView(items.get(0)));

        String ruleSummary = buildRuleSummary(out, metric);
        String summary = ruleSummary;
        String summarySource = "RULE";
        if (dimension != null && !"NON_ADDITIVE".equals(mode)
                && appConfigService.getBool("insight.attribution.llm-enabled", true)) {
            String llm = interpret(ctx, out);
            if (llm != null && !llm.isBlank()) {
                summary = llm;
                summarySource = "LLM";
            }
        }
        out.put("summary", summary);
        out.put("summarySource", summarySource);
        out.put("elapsedMs", System.currentTimeMillis() - startMs);
        return out;
    }

    // ==================== 取数 ====================

    private Map<String, Object> queryTotal(TraceContext ctx, Long datasourceId, String metricName,
                                           LocalDate[] range, String comparison, boolean align) {
        MetricQueryEngine.QueryRequest request = baseRequest(metricName, range, comparison, align);
        request.setLimit(1);
        MetricQueryEngine.BuiltSql built = queryEngine.build(datasourceId, request);
        TargetQueryExecutor.QueryResult result = securityQueryExecutor.execute(
                ctx, datasourceId, CHANNEL, built.sql(), built.params());
        if (result.getRows().isEmpty()) {
            return Map.of();
        }
        return result.getRows().get(0);
    }

    private List<ContributionItem> breakdown(TraceContext ctx, Long datasourceId, String metricName, String dimension,
                                             LocalDate[] range, String comparison, boolean align,
                                             int topN, BigDecimal totalChange, boolean additive) {
        MetricQueryEngine.QueryRequest request = baseRequest(metricName, range, comparison, align);
        request.setDimensions(List.of(dimension));
        request.setLimit(MEMBER_LIMIT);
        MetricQueryEngine.BuiltSql built = queryEngine.build(datasourceId, request);
        TargetQueryExecutor.QueryResult result = securityQueryExecutor.execute(
                ctx, datasourceId, CHANNEL, built.sql(), built.params());

        String dimColumn = result.getColumns().isEmpty() ? null : result.getColumns().get(0);
        List<ContributionItem> rows = new ArrayList<>();
        for (Map<String, Object> row : result.getRows()) {
            ContributionItem item = new ContributionItem();
            Object raw = dimColumn == null ? null : row.get(dimColumn);
            item.setMember(raw == null || raw.toString().isBlank() ? "未分类" : raw.toString());
            item.setCur(dec(pick(row, "cur_value")));
            item.setPrev(dec(pick(row, "prev_value")));
            BigDecimal rate = dec(pick(row, "change_rate"));
            item.setChangeRate(rate == null ? null : rate.setScale(4, RoundingMode.HALF_UP));
            BigDecimal cur = item.getCur() == null ? BigDecimal.ZERO : item.getCur();
            BigDecimal prev = item.getPrev();
            item.setNewMember(prev == null);
            item.setChange(prev == null ? cur : cur.subtract(prev));
            rows.add(item);
        }

        rows.sort(Comparator.comparing((ContributionItem i) -> i.getChange().abs()).reversed());
        List<ContributionItem> top = new ArrayList<>(rows.subList(0, Math.min(topN, rows.size())));
        boolean decomposable = additive && totalChange != null && totalChange.compareTo(BigDecimal.ZERO) != 0;
        if (decomposable) {
            for (ContributionItem item : rows) {
                item.setContribution(contribution(item.getChange(), totalChange));
            }
        }
        return top;
    }

    /** 残差：总量 - topN 成员，吸收长尾成员与只存在于上一期的成员 */
    private ContributionItem residual(List<ContributionItem> top, BigDecimal totalChange,
                                      BigDecimal totalCur, BigDecimal totalPrev) {
        BigDecimal sum = BigDecimal.ZERO;
        BigDecimal cur = BigDecimal.ZERO;
        BigDecimal prev = BigDecimal.ZERO;
        for (ContributionItem item : top) {
            sum = sum.add(item.getChange());
            cur = cur.add(item.getCur() == null ? BigDecimal.ZERO : item.getCur());
            prev = prev.add(item.getPrev() == null ? BigDecimal.ZERO : item.getPrev());
        }
        ContributionItem other = new ContributionItem();
        other.setMember("其他");
        other.setChange(totalChange == null ? BigDecimal.ZERO : totalChange.subtract(sum));
        other.setCur(totalCur == null ? null : totalCur.subtract(cur));
        other.setPrev(totalPrev == null ? null : totalPrev.subtract(prev));
        if (totalChange != null && totalChange.compareTo(BigDecimal.ZERO) != 0) {
            other.setContribution(contribution(other.getChange(), totalChange));
        }
        return other;
    }

    private MetricQueryEngine.QueryRequest baseRequest(String metricName, LocalDate[] range,
                                                       String comparison, boolean align) {
        MetricQueryEngine.QueryRequest request = new MetricQueryEngine.QueryRequest();
        request.setMetrics(List.of(metricName));
        MetricQueryEngine.TimeRange timeRange = new MetricQueryEngine.TimeRange();
        timeRange.setStart(range[0]);
        timeRange.setEnd(range[1]);
        request.setTimeRange(timeRange);
        request.setComparison(comparison);
        request.setAlignSamePeriod(align);
        return request;
    }

    // ==================== 可加性判定 ====================

    /**
     * 可加指标判定：仅 SIMPLE 类型且底层度量为 SUM/COUNT、未标记 nonAdditive 时，
     * 各维度成员的数值之和才等于总量，贡献度与残差才有意义。
     */
    private boolean isAdditive(MetricEntity metric) {
        if (!"SIMPLE".equalsIgnoreCase(metric.getMetricType())) {
            return false;
        }
        if (metric.getModelId() == null || metric.getMeasureName() == null) {
            return false;
        }
        SmMeasureEntity measure = measureMapper.selectOne(
                new LambdaQueryWrapper<SmMeasureEntity>()
                        .eq(SmMeasureEntity::getModelId, metric.getModelId())
                        .eq(SmMeasureEntity::getName, metric.getMeasureName())
                        .last("limit 1"));
        if (measure == null) {
            return false;
        }
        if (measure.getNonAdditive() != null && measure.getNonAdditive() == 1) {
            return false;
        }
        String agg = measure.getAgg() == null ? "" : measure.getAgg().toUpperCase();
        return "SUM".equals(agg) || "COUNT".equals(agg);
    }

    // ==================== 维度候选 ====================

    private List<DimCandidate> candidateDimensions(Long datasourceId, MetricEntity metric) {
        Set<String> allowed = parseAllowedDimensions(metric.getAllowedDimensions());
        List<SmDimensionEntity> dims = datasourceDimensions(datasourceId);
        String timeDim = firstNonBlank(metric.getMetricTimeDim(), modelDefaultTimeDim(metric));
        List<DimCandidate> list = new ArrayList<>();
        if (!allowed.isEmpty()) {
            for (String token : allowed) {
                if ("metric_time".equals(token)) {
                    continue;
                }
                String name = token.contains(".") ? token.substring(token.indexOf('.') + 1) : token;
                if (timeDim != null && timeDim.equals(name)) {
                    continue;
                }
                if (looksIdentifier(name)) {
                    continue;
                }
                list.add(new DimCandidate(token, labelOfDim(dims, name)));
            }
            return list;
        }
        Long modelId = metric.getModelId();
        if (modelId == null) {
            return list;
        }
        for (SmDimensionEntity dim : dims) {
            if (!modelId.equals(dim.getModelId()) || "TIME".equalsIgnoreCase(dim.getDimType())) {
                continue;
            }
            if (timeDim != null && timeDim.equals(dim.getName())) {
                continue;
            }
            if (looksIdentifier(dim.getName())) {
                continue;
            }
            list.add(new DimCandidate(dim.getName(), firstNonBlank(dim.getLabel(), dim.getName())));
        }
        return list;
    }

    /** 主键/外键/单据号这类维度基数过高，拆解结果没有解释价值 */
    private boolean looksIdentifier(String name) {
        String n = name == null ? "" : name.toLowerCase();
        return "id".equals(n) || n.endsWith("_id") || n.endsWith("_no") || n.endsWith("_uuid");
    }

    private List<SmDimensionEntity> datasourceDimensions(Long datasourceId) {
        List<SemanticModelEntity> models = modelMapper.selectList(
                new LambdaQueryWrapper<SemanticModelEntity>().eq(SemanticModelEntity::getDatasourceId, datasourceId));
        if (models.isEmpty()) {
            return List.of();
        }
        List<Long> modelIds = models.stream().map(SemanticModelEntity::getId).toList();
        return dimensionMapper.selectList(
                new LambdaQueryWrapper<SmDimensionEntity>().in(SmDimensionEntity::getModelId, modelIds));
    }

    private String modelDefaultTimeDim(MetricEntity metric) {
        if (metric.getModelId() == null) {
            return null;
        }
        SemanticModelEntity model = modelMapper.selectById(metric.getModelId());
        return model == null ? null : model.getDefaultTimeDim();
    }

    private Set<String> parseAllowedDimensions(String json) {
        Set<String> out = new LinkedHashSet<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            String[] arr = objectMapper.readValue(json, String[].class);
            for (String s : arr) {
                if (s != null && !s.isBlank()) {
                    out.add(s.trim());
                }
            }
        } catch (Exception e) {
            log.warn("指标 allowedDimensions 解析失败，按无白名单处理: {}", e.getMessage());
        }
        return out;
    }

    /** 维度业务名索引：同一维度名在多模型出现时取首个非空标签 */
    private String labelOfDim(List<SmDimensionEntity> dims, String name) {
        for (SmDimensionEntity dim : dims) {
            if (!name.equals(dim.getName())) {
                continue;
            }
            String label = firstNonBlank(dim.getLabel(), dim.getName());
            if (label != null) {
                return label;
            }
        }
        return name;
    }

    private String labelOf(List<DimCandidate> candidates, String name) {
        for (DimCandidate c : candidates) {
            if (c.name.equals(name)) {
                return c.label;
            }
        }
        return name;
    }

    // ==================== 结论 ====================

    private String buildRuleSummary(Map<String, Object> out, MetricEntity metric) {
        String label = firstNonBlank(metric.getLabel(), metric.getName());
        String mode = String.valueOf(out.get("mode"));
        @SuppressWarnings("unchecked")
        Map<String, Object> total = (Map<String, Object>) out.get("total");
        String cur = fmt(dec(total.get("cur")));
        String prev = fmt(dec(total.get("prev")));
        String change = fmt(dec(total.get("change")));
        String rate = rateText(dec(total.get("changeRate")));
        if ("EMPTY".equals(mode)) {
            return "所选时间区间内没有查询到 " + label + " 的数据，无法归因。";
        }
        if ("NO_BASE".equals(mode)) {
            return label + " 当前区间为 " + cur + "，上一期无可对比数据（NO_BASE），只能给出总量、不做变化归因。";
        }
        if ("FLAT".equals(mode)) {
            return label + " 总量基本持平（" + prev + " → " + cur + "），总量级差异过小，贡献度不具备解释意义；"
                    + "下方按绝对变化量列出波动最大的成员。";
        }
        if ("NON_ADDITIVE".equals(mode)) {
            return label + " 为比率/派生类不可加指标，总量变化不等于各成员变化之和，不做贡献度拆分；"
                    + "下方按绝对变化量列出波动最大的成员及其自身对比。";
        }
        @SuppressWarnings("unchecked")
        List<ContributionItem> items = (List<ContributionItem>) out.get("items");
        @SuppressWarnings("unchecked")
        ContributionItem others = (ContributionItem) out.get("others");
        StringBuilder sb = new StringBuilder();
        sb.append(label).append(" 由 ").append(prev).append(" 变为 ").append(cur)
                .append("，变化 ").append(change).append("（").append(rate).append("）");
        if (items == null || items.isEmpty()) {
            return sb.append("。").toString();
        }
        sb.append("。");
        ContributionItem top = items.get(0);
        sb.append("主要驱动：").append(top.getMember()).append(" ")
                .append(signed(top.getChange()));
        if (top.getContribution() != null) {
            sb.append("（贡献 ").append(pct(top.getContribution())).append("）");
        }
        if (items.size() > 1) {
            ContributionItem second = items.get(1);
            sb.append("；其次 ").append(second.getMember()).append(" ").append(signed(second.getChange()));
            if (second.getContribution() != null) {
                sb.append("（贡献 ").append(pct(second.getContribution())).append("）");
            }
        }
        if (others != null && others.getChange() != null && others.getChange().compareTo(BigDecimal.ZERO) != 0) {
            sb.append("；其余成员合计 ").append(signed(others.getChange()));
        }
        sb.append("。");
        return sb.toString();
    }

    private String interpret(TraceContext ctx, Map<String, Object> out) {
        String userPrompt;
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("metric", out.get("metric"));
            payload.put("label", out.get("label"));
            payload.put("comparison", out.get("comparison"));
            payload.put("mode", out.get("mode"));
            payload.put("period", out.get("period"));
            payload.put("dimension", out.get("dimensionLabel"));
            payload.put("total", out.get("total"));
            payload.put("items", out.get("items"));
            payload.put("others", out.get("others"));
            userPrompt = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            log.warn("归因结论入参序列化失败: {}", e.getMessage());
            return null;
        }
        int timeoutMs = appConfigService.getInt("insight.attribution.llm-timeout-ms", 8000);
        long now = System.currentTimeMillis();
        if (now < llmBlockedUntil.get()) {
            return null;
        }
        Future<String> future = llmExecutor.submit(() -> {
            LlmClient.ChatResult chat = llmInvoker.call(ctx, "ATTRIBUTION", PROMPT, userPrompt);
            String content = chat == null ? null : chat.getContent();
            if (content == null) {
                return null;
            }
            String text = content.trim();
            return text.isEmpty() ? null : (text.length() > 300 ? text.substring(0, 300) : text);
        });
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            tripBreaker();
            log.warn("归因结论 LLM 超时（{}ms），降级模板文案并暂停调用", timeoutMs);
            return null;
        } catch (Exception e) {
            tripBreaker();
            log.warn("归因结论 LLM 解读失败，降级模板文案: {}", e.getMessage());
            return null;
        }
    }

    /** 外部 LLM 不可用时熔断一段时间，避免每次归因都等满超时 */
    private void tripBreaker() {
        long cooldown = appConfigService.getInt("insight.attribution.llm-cooldown-ms", 60000);
        llmBlockedUntil.set(System.currentTimeMillis() + Math.max(cooldown, 0));
    }

    private static final String PROMPT = """
            你是企业数据分析助手。输入是已经算好的归因结果（JSON）。
            只能用给定数字写 2 到 3 句中文结论：先给总量变化，再指出贡献最大的成员及其贡献度，最后提示抵消项。
            禁止重新计算、禁止推断业务原因、禁止编造输入中没有的数字，禁止 Markdown、标题和列表符号。
            """;

    // ==================== 工具 ====================

    private MetricEntity findMetric(Long datasourceId, String name) {
        List<MetricEntity> list = metricMapper.selectList(new LambdaQueryWrapper<MetricEntity>()
                .eq(MetricEntity::getDatasourceId, datasourceId)
                .eq(MetricEntity::getName, name));
        return list.isEmpty() ? null : list.get(0);
    }

    private String normalizeComparison(String raw) {
        if (raw == null || raw.isBlank()) {
            return "MOM";
        }
        String c = raw.trim().toUpperCase();
        if (!"MOM".equals(c) && !"YOY".equals(c) && !"DOD".equals(c)) {
            throw new BizException(400, "comparison 仅支持 MOM/YOY/DOD");
        }
        return c;
    }

    private Map<String, Object> periodView(LocalDate[] range, LocalDate[] prev) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("start", range[0].toString());
        view.put("end", range[1].toString());
        view.put("prevStart", prev[0].toString());
        view.put("prevEnd", prev[1].toString());
        return view;
    }

    private Map<String, Object> totalView(BigDecimal cur, BigDecimal prev, BigDecimal change) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("cur", cur);
        view.put("prev", prev);
        view.put("change", change);
        view.put("changeRate", prev == null || prev.compareTo(BigDecimal.ZERO) == 0 || cur == null
                ? null : change.divide(prev, 4, RoundingMode.HALF_UP));
        return view;
    }

    private Map<String, Object> topView(ContributionItem item) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("member", item.getMember());
        view.put("change", item.getChange());
        view.put("contribution", item.getContribution());
        view.put("isNew", item.isNewMember());
        return view;
    }

    private BigDecimal totalChangeOf(BigDecimal cur, BigDecimal prev) {
        return cur.subtract(prev);
    }

    private BigDecimal contribution(BigDecimal change, BigDecimal totalChange) {
        if (change == null || totalChange == null || totalChange.compareTo(BigDecimal.ZERO) == 0) {
            return null;
        }
        return change.divide(totalChange, 4, RoundingMode.HALF_UP);
    }

    private Object pick(Map<String, Object> row, String key) {
        for (Map.Entry<String, Object> e : row.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(key)) {
                return e.getValue();
            }
        }
        return null;
    }

    private BigDecimal dec(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal b) {
            return b;
        }
        if (value instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        try {
            return new BigDecimal(value.toString().trim());
        } catch (Exception e) {
            return null;
        }
    }

    private String fmt(BigDecimal value) {
        if (value == null) {
            return "—";
        }
        return new java.text.DecimalFormat("#,##0.00").format(value.setScale(2, RoundingMode.HALF_UP));
    }

    private String signed(BigDecimal value) {
        if (value == null) {
            return "—";
        }
        String s = fmt(value);
        return value.signum() > 0 ? "+" + s : s;
    }

    private String pct(BigDecimal ratio) {
        if (ratio == null) {
            return "—";
        }
        return ratio.multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    private String rateText(BigDecimal rate) {
        return rate == null ? "无基期" : pct(rate);
    }

    private String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        return b != null && !b.isBlank() ? b : null;
    }

    public record DimCandidate(String name, String label) {
    }
}