package com.iqp.semantic.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iqp.chat.service.CacheService;
import com.iqp.chat.service.EmbeddingService;
import com.iqp.chat.support.EmbedRefType;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.common.sql.SqlLiterals;
import com.iqp.semantic.mapper.MetricMapper;
import com.iqp.semantic.mapper.SemanticModelMapper;
import com.iqp.semantic.mapper.SmDimensionMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.iqp.semantic.entity.MetricEntity;
import com.iqp.semantic.service.MetricQueryEngine;
import com.iqp.semantic.entity.SemanticModelEntity;
import com.iqp.semantic.entity.SmDimensionEntity;
/**
 * 统一指标管理（SIMPLE / RATIO / DERIVED）。
 * 时间/过滤/分组/同环比为查询时参数（见 QueryController），不进指标定义。
 */
@Slf4j
@PreAuthorize("@authz.hasPermission('data:metric')")
@RestController
@RequestMapping("/api/v1/metrics")
@RequiredArgsConstructor
@Validated
public class MetricController {

    private final MetricMapper metricMapper;
    private final SemanticModelMapper modelMapper;
    private final SmDimensionMapper dimensionMapper;
    private final MetricQueryEngine queryEngine;
    private final EmbeddingService embeddingService;
    private final CacheService cacheService;
    private final ObjectMapper objectMapper;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    // ==================== 请求结构 ====================

    @Data
    public static class MetricSaveReq {
        @NotBlank(message = "指标名不能为空")
        private String name;
        @NotBlank(message = "业务名称不能为空")
        private String label;
        private String description;
        @NotBlank(message = "指标类型不能为空")
        private String metricType;
        /** SIMPLE / RATIO：所属模型 */
        private Long modelId;
        /** SIMPLE：引用度量名 */
        private String measureName;
        /** RATIO：分子度量名 */
        private String numeratorMeasure;
        /** RATIO：分母度量名（新版语义：引用指标名；旧版兼容：模型内度量名） */
        private String denominatorMeasure;
        /** RATIO：分子口径筛选器（JSON 数组，作用于分子指标底层度量） */
        private String numeratorFilters;
        /** RATIO：分母口径筛选器（JSON 数组，作用于分母指标底层度量） */
        private String denominatorFilters;
        /** DERIVED：表达式（引用其它指标名 + 四则运算） */
        private String expression;
        /** 指标级筛选器（口径固化，JSON 数组: [{"dim":"status","op":"=","value":"refunded"}]） */
        private String metricFilters;
        private String owner;
        private String tags;
        private Integer enabled;
        /** 允许维度（JSON 数组；空=全部） */
        private String allowedDimensions;
        private String metricTimeDim;
        private String unit;
        private String format;
        private Integer decimalScale;
        /** CUMULATIVE：MTD/YTD/ROLLING */
        private String cumulativeType;
        private Integer cumulativeWindow;
        private String conversionEntity;
        private Integer conversionWindowDays;
        /** 指标所属数据源（同一数据源内指标名唯一；缺省时按模型/引用推导） */
        private Long datasourceId;
    }

    // ==================== CRUD ====================

    @GetMapping
    public R<List<MetricEntity>> list(@RequestParam(required = false) String metricType,
                                      @RequestParam(required = false) String keyword,
                                      @RequestParam(required = false) Long modelId,
                                      @RequestParam(required = false) Long datasourceId) {
        LambdaQueryWrapper<MetricEntity> wrapper = new LambdaQueryWrapper<MetricEntity>()
                .eq(metricType != null && !metricType.isBlank(), MetricEntity::getMetricType, metricType)
                .eq(modelId != null, MetricEntity::getModelId, modelId)
                .and(keyword != null && !keyword.isBlank(),
                        w -> w.like(MetricEntity::getName, keyword).or().like(MetricEntity::getLabel, keyword))
                .orderByAsc(MetricEntity::getName);
        List<MetricEntity> metrics = metricMapper.selectList(wrapper);
        if (datasourceId == null) {
            return R.ok(metrics);
        }
        return R.ok(filterByDatasource(metrics, datasourceId));
    }

    /** 按数据源过滤：优先用指标上已存的归属，迁移前的老数据沿模型/引用链解析 */
    private List<MetricEntity> filterByDatasource(List<MetricEntity> metrics, Long datasourceId) {
        Map<Long, Long> modelDatasource = modelDatasourceIndex();
        Map<String, MetricEntity> metricByName = metricNameIndex();
        Map<Long, Long> resolved = new HashMap<>();
        return metrics.stream()
                .filter(m -> datasourceId.equals(resolveDatasourceIdQuietly(
                        m, modelDatasource, metricByName, resolved, new HashSet<>())))
                .toList();
    }

    /** modelId -> datasourceId，一次查询供批量解析使用 */
    private Map<Long, Long> modelDatasourceIndex() {
        Map<Long, Long> index = new HashMap<>();
        for (SemanticModelEntity model : modelMapper.selectList(null)) {
            index.put(model.getId(), model.getDatasourceId());
        }
        return index;
    }

    /** 指标名 -> 指标，一次查询供批量解析引用链使用（优先取未回填数据源的存量指标） */
    private Map<String, MetricEntity> metricNameIndex() {
        Map<String, MetricEntity> index = new HashMap<>();
        for (MetricEntity metric : metricMapper.selectList(null)) {
            MetricEntity old = index.get(metric.getName());
            if (old == null || old.getDatasourceId() != null) {
                index.put(metric.getName(), metric);
            }
        }
        return index;
    }

    /**
     * 安静版数据源解析：与 resolveDatasourceId 语义一致（RATIO 取分子、CUMULATIVE 取基础指标、
     * DERIVED 取首个可解析的引用指标），但解析失败或引用成环时返回 null，不抛异常。
     */
    private Long resolveDatasourceIdQuietly(MetricEntity metric, Map<Long, Long> modelDatasource,
                                            Map<String, MetricEntity> metricByName,
                                            Map<Long, Long> resolved, Set<Long> visiting) {
        if (metric == null || metric.getId() == null) {
            return null;
        }
        if (metric.getDatasourceId() != null) {
            return metric.getDatasourceId();
        }
        Long known = resolved.get(metric.getId());
        if (known != null) {
            return known;
        }
        if (!visiting.add(metric.getId())) {
            return null;
        }
        Long datasourceId = null;
        String type = metric.getMetricType();
        if ("RATIO".equals(type) || "CONVERSION".equals(type)) {
            datasourceId = resolveDatasourceIdQuietly(metricByName.get(metric.getNumeratorMeasure()),
                    modelDatasource, metricByName, resolved, visiting);
        } else if ("CUMULATIVE".equals(type)) {
            datasourceId = resolveDatasourceIdQuietly(metricByName.get(metric.getMeasureName()),
                    modelDatasource, metricByName, resolved, visiting);
        }
        if (datasourceId == null && metric.getModelId() != null) {
            datasourceId = modelDatasource.get(metric.getModelId());
        }
        if (datasourceId == null && "DERIVED".equals(type) && !isBlank(metric.getExpression())) {
            for (String ref : idents(metric.getExpression())) {
                datasourceId = resolveDatasourceIdQuietly(metricByName.get(ref),
                        modelDatasource, metricByName, resolved, visiting);
                if (datasourceId != null) {
                    break;
                }
            }
        }
        visiting.remove(metric.getId());
        if (datasourceId != null) {
            resolved.put(metric.getId(), datasourceId);
        }
        return datasourceId;
    }

    @GetMapping("/{id}")
    public R<MetricEntity> detail(@PathVariable Long id) {
        return R.ok(require(id));
    }

    @PostMapping
    @Transactional
    public R<Long> create(@RequestBody @Valid MetricSaveReq req) {
        Long datasourceId = resolveRequestDatasource(req, null);
        validate(req, null, datasourceId);
        MetricEntity metric = new MetricEntity();
        apply(metric, req);
        metric.setDatasourceId(datasourceId);
        metric.setVersion(1);
        metricMapper.insert(metric);
        if (metric.getEnabled() != null && metric.getEnabled() == 1) {
            queryEngine.validateCompiled(metric.getName(), datasourceId);
        }
        syncDependencies(metric);
        changeLog(metric, "CREATE", null);
        upsertEmbedding(metric);
        cacheService.bumpVersion();
        return R.ok(metric.getId());
    }

    @PutMapping("/{id}")
    @Transactional
    public R<Void> update(@PathVariable Long id, @RequestBody @Valid MetricSaveReq req) {
        MetricEntity metric = require(id);
        MetricEntity before = copy(metric);
        Long datasourceId = resolveRequestDatasource(req, metric);
        validate(req, id, datasourceId);
        if (!metric.getName().equals(req.getName())) {
            assertNotReferenced(datasourceId, metric.getName(), id, "重命名");
        }
        if (req.getEnabled() != null && req.getEnabled() == 0) {
            assertNotReferenced(datasourceId, metric.getName(), id, "停用");
        }
        apply(metric, req);
        metric.setDatasourceId(datasourceId);
        metric.setVersion((metric.getVersion() == null ? 1 : metric.getVersion()) + 1);
        metricMapper.updateById(metric);
        if (metric.getEnabled() != null && metric.getEnabled() == 1) {
            queryEngine.validateCompiled(metric.getName(), datasourceId);
        }
        syncDependencies(metric);
        changeLog(metric, "UPDATE", before);
        upsertEmbedding(metric);
        cacheService.bumpVersion();
        return R.ok();
    }

    @DeleteMapping("/{id}")
    @Transactional
    public R<Void> delete(@PathVariable Long id) {
        MetricEntity metric = require(id);
        assertNotReferenced(metric.getDatasourceId(), metric.getName(), id, "删除");
        metricMapper.deleteById(id);
        jdbcTemplate.update("DELETE FROM metric_dependency WHERE metric_id = ? OR depends_on_metric_id = ?", id, id);
        changeLog(metric, "DELETE", copy(metric));
        embeddingService.delete(EmbedRefType.METRIC.name(), id);
        cacheService.bumpVersion();
        return R.ok();
    }

    /** 重新向量化单个指标（修复 embedding 缺失）——仅管理员 */
    @PostMapping("/{id}/revectorize")
    @org.springframework.security.access.prepost.PreAuthorize("@authz.isCurrentAdmin()")
    public R<Void> revectorize(@PathVariable Long id) {
        MetricEntity metric = require(id);
        if (metric.getEnabled() == null || metric.getEnabled() != 1) {
            throw new BizException("指标已停用，无法向量化");
        }
        upsertEmbedding(metric);
        return R.ok();
    }

    /** 批量重新向量化（按数据源或全部），修复 embedding 表缺失——仅管理员 */
    @PostMapping("/revectorize-batch")
    @org.springframework.security.access.prepost.PreAuthorize("@authz.isCurrentAdmin()")
    @Transactional
    public R<java.util.Map<String, Object>> revectorizeBatch(
            @RequestParam(required = false) Long datasourceId) {
        LambdaQueryWrapper<MetricEntity> wrapper = new LambdaQueryWrapper<MetricEntity>()
                .eq(MetricEntity::getEnabled, 1);
        List<MetricEntity> metrics = metricMapper.selectList(wrapper);
        int success = 0;
        int fail = 0;
        int total = 0;
        List<String> failedNames = new ArrayList<>();
        Map<Long, Long> modelDatasource = modelDatasourceIndex();
        Map<String, MetricEntity> metricByName = metricNameIndex();
        Map<Long, Long> resolved = new HashMap<>();
        for (MetricEntity metric : metrics) {
            if (datasourceId != null) {
                Long dsId = metric.getDatasourceId();
                if (dsId == null) {
                    dsId = resolveDatasourceIdQuietly(metric, modelDatasource, metricByName, resolved, new HashSet<>());
                }
                if (!datasourceId.equals(dsId)) {
                    continue;
                }
            }
            total++;
            try {
                upsertEmbedding(metric);
                success++;
            } catch (Exception e) {
                fail++;
                failedNames.add(metric.getName() + ": " + e.getMessage());
            }
        }
        log.info("批量重向量化完成: datasourceId={}, total={}, success={}, fail={}",
                datasourceId, total, success, fail);
        return R.ok(java.util.Map.of(
                "total", total,
                "success", success,
                "fail", fail,
                "failed", failedNames));
    }

    /** SQL 预览（不执行）：单指标默认查询。limit=0 表示不拼 LIMIT——预览只验证 SQL 形态，不截断结果 */
    @PostMapping("/{id}/preview")
    public R<java.util.Map<String, Object>> preview(@PathVariable Long id) {
        MetricEntity metric = require(id);
        MetricQueryEngine.QueryRequest request = new MetricQueryEngine.QueryRequest();
        request.setMetrics(List.of(metric.getName()));
        request.setLimit(0);
        Long datasourceId = resolveDatasourceId(metric);        MetricQueryEngine.BuiltSql built = queryEngine.build(datasourceId, request);
        return R.ok(java.util.Map.of(
                "sql", built.sql(),
                "params", built.params(),
                "outputColumns", built.outputColumns(),
                "plan", built.plan(),
                "metadata", built.metadata()));
    }

    // ==================== 校验 ====================

    private void validate(MetricSaveReq req, Long selfId, Long datasourceId) {
        if (!SqlLiterals.isIdentifier(req.getName())) {
            throw new BizException("指标名仅允许字母数字下划线");
        }
        if (!Set.of("SIMPLE", "RATIO", "DERIVED", "CUMULATIVE", "CONVERSION")
                .contains(req.getMetricType())) {
            throw new BizException("指标类型仅支持 SIMPLE/RATIO/DERIVED/CUMULATIVE/CONVERSION");
        }
        LambdaQueryWrapper<MetricEntity> existsWrapper = new LambdaQueryWrapper<MetricEntity>()
                .eq(MetricEntity::getName, req.getName());
        if (datasourceId != null) {
            existsWrapper.eq(MetricEntity::getDatasourceId, datasourceId);
        }
        MetricEntity exists = metricMapper.selectOne(existsWrapper.last("LIMIT 1"));
        if (exists != null && !exists.getId().equals(selfId)) {
            throw new BizException("该数据源下指标名已存在: " + req.getName() + "（指标名在同一数据源内唯一）");
        }
        switch (req.getMetricType()) {
            case "SIMPLE" -> {
                if (req.getModelId() == null) {
                    throw new BizException("SIMPLE 指标必须指定模型");
                }
                if (isBlank(req.getMeasureName())) {
                    throw new BizException("SIMPLE 指标必须指定度量");
                }
                validateModelDatasource(req.getModelId(), datasourceId);
                validateMetricFilters(req);
            }
            case "RATIO", "CONVERSION" -> {
                MetricEntity numRef = isBlank(req.getNumeratorMeasure()) ? null
                        : findMetric(req.getNumeratorMeasure(), datasourceId);
                MetricEntity denRef = isBlank(req.getDenominatorMeasure()) ? null
                        : findMetric(req.getDenominatorMeasure(), datasourceId);
                if (numRef != null || denRef != null) {
                    // 新语义：分子分母引用指标（dbt ratio 风格），模型非必填
                    if (numRef == null || denRef == null) {
                        throw new BizException("RATIO 分子/分母必须同时引用该数据源下已存在的指标");
                    }
                    if (numRef.getEnabled() == null || numRef.getEnabled() != 1
                            || denRef.getEnabled() == null || denRef.getEnabled() != 1) {
                        throw new BizException("RATIO 引用的指标已停用: "
                                + (numRef.getEnabled() != 1 ? numRef.getName() : denRef.getName()));
                    }
                    if (req.getNumeratorMeasure().equals(req.getDenominatorMeasure())) {
                        throw new BizException("RATIO 指标分子分母不能相同");
                    }
                    if (req.getName().equals(numRef.getName()) || req.getName().equals(denRef.getName())) {
                        throw new BizException("RATIO 指标不能引用自身");
                    }
                    assertSameDatasource(List.of(numRef, denRef), "RATIO 分子/分母");
                    validateSideFilters(req.getNumeratorFilters(), numRef, "分子");
                    validateSideFilters(req.getDenominatorFilters(), denRef, "分母");
                } else {
                    // 旧语义（存量数据）：模型内度量 + 共享口径筛选
                    if (req.getModelId() == null) {
                        throw new BizException("RATIO 指标必须指定模型（旧版引用度量）");
                    }
                    if (isBlank(req.getNumeratorMeasure()) || isBlank(req.getDenominatorMeasure())) {
                        throw new BizException("RATIO 指标必须指定分子与分母度量");
                    }
                    validateModelDatasource(req.getModelId(), datasourceId);
                    validateMetricFilters(req);
                }
            }
            case "CUMULATIVE" -> {
                if (isBlank(req.getMeasureName())) {
                    throw new BizException("CUMULATIVE 指标必须填写 base metric（measureName）");
                }
                MetricEntity base = findMetric(req.getMeasureName(), datasourceId);
                if (base == null || base.getEnabled() == null || base.getEnabled() != 1) {
                    throw new BizException("CUMULATIVE base metric 在该数据源下不存在或已停用");
                }
                if (!"SIMPLE".equals(base.getMetricType())) {
                    throw new BizException("CUMULATIVE base metric 必须是 SIMPLE 指标");
                }
                if (req.getName().equals(base.getName())) {
                    throw new BizException("CUMULATIVE 指标不能引用自身");
                }
                String type = req.getCumulativeType() == null ? "MTD" : req.getCumulativeType().toUpperCase();
                if (!Set.of("MTD", "YTD", "ROLLING").contains(type)) {
                    throw new BizException("累计方式仅支持 MTD/YTD/ROLLING");
                }
            }
            case "DERIVED" -> {
                if (isBlank(req.getExpression())) {
                    throw new BizException("DERIVED 指标必须填写表达式");
                }
                if (!isBlank(req.getMetricFilters())) {
                    throw new BizException("DERIVED 指标不支持口径筛选，请在引用的底层指标上配置");
                }
                Set<String> refs = idents(req.getExpression());
                if (refs.isEmpty()) {
                    throw new BizException("DERIVED 表达式未引用任何指标");
                }
                List<MetricEntity> refMetrics = new ArrayList<>();
                for (String ref : refs) {
                    MetricEntity target = findMetric(ref, datasourceId);
                    if (target == null) {
                        throw new BizException(404, "表达式引用的指标在该数据源下不存在: " + ref);
                    }
                    if (target.getEnabled() == null || target.getEnabled() != 1) {
                        throw new BizException("表达式引用的指标已停用: " + ref);
                    }
                    refMetrics.add(target);
                }
                assertNoCycle(req.getName(), req.getExpression(), datasourceId);
                assertSameDatasource(refMetrics, "DERIVED 表达式引用的指标");
            }
            default -> {
            }
        }
    }

    /** 模型必须属于指标所在数据源 */
    private void validateModelDatasource(Long modelId, Long datasourceId) {
        SemanticModelEntity model = modelMapper.selectById(modelId);
        if (model == null) {
            throw new BizException(404, "模型不存在: " + modelId);
        }
        if (datasourceId != null && !datasourceId.equals(model.getDatasourceId())) {
            throw new BizException("模型 " + model.getName() + " 属于其它数据源，请先切换数据源");
        }
    }

    /** 口径筛选器校验：JSON 数组、维度存在、op 白名单、value 必填、NONE 度量拒绝 */
    private void validateMetricFilters(MetricSaveReq req) {
        if (isBlank(req.getMetricFilters())) {
            return;
        }
        JsonNode arr;
        try {
            arr = objectMapper.readTree(req.getMetricFilters());
        } catch (Exception e) {
            throw new BizException("口径筛选配置非法（需 JSON 数组）");
        }
        if (!arr.isArray()) {
            throw new BizException("口径筛选配置必须是 JSON 数组");
        }
        for (JsonNode n : arr) {
            String dim = n.path("dim").asText(null);
            String op = n.path("op").asText(null);
            String value = n.path("value").asText(null);
            if (dim == null || dim.isBlank()) {
                throw new BizException("口径筛选缺少 dim");
            }
            if (op == null || !op.toUpperCase().matches("=|!=|<>|>=|<=|>|<|LIKE|IN")) {
                throw new BizException("口径筛选操作符非法: " + op);
            }
            if (value == null || value.isBlank()) {
                throw new BizException("口径筛选缺少 value");
            }
            boolean exists = dimensionMapper.selectCount(new LambdaQueryWrapper<SmDimensionEntity>()
                    .eq(SmDimensionEntity::getModelId, req.getModelId())
                    .eq(SmDimensionEntity::getName, dim)) > 0;
            if (!exists) {
                throw new BizException(404, "口径筛选维度不存在: " + dim);
            }
        }
    }

    /** RATIO 侧口径筛选校验：维度必须属于被引用指标的模型 */
    private void validateSideFilters(String json, MetricEntity refMetric, String side) {
        if (isBlank(json)) {
            return;
        }
        if (!"SIMPLE".equals(refMetric.getMetricType())) {
            throw new BizException(side + "口径筛选仅支持引用 SIMPLE 指标: " + refMetric.getName());
        }
        if (refMetric.getModelId() == null) {
            throw new BizException("被引用指标 " + refMetric.getName() + " 未绑定模型");
        }
        JsonNode arr;
        try {
            arr = objectMapper.readTree(json);
        } catch (Exception e) {
            throw new BizException(side + "口径筛选配置非法（需 JSON 数组）");
        }
        if (!arr.isArray()) {
            throw new BizException(side + "口径筛选配置必须是 JSON 数组");
        }
        SemanticModelEntity model = modelMapper.selectById(refMetric.getModelId());
        if (model == null) {
            throw new BizException(404, "被引用指标 " + refMetric.getName() + " 的模型不存在");
        }
        for (JsonNode n : arr) {
            String dim = n.path("dim").asText(null);
            String op = n.path("op").asText(null);
            String value = n.path("value").asText(null);
            if (dim == null || dim.isBlank()) {
                throw new BizException(side + "口径筛选缺少 dim");
            }
            if (op == null || !op.toUpperCase().matches("=|!=|<>|>=|<=|>|<|LIKE|IN")) {
                throw new BizException(side + "口径筛选操作符非法: " + op);
            }
            if (value == null || value.isBlank()) {
                throw new BizException(side + "口径筛选缺少 value");
            }
            boolean exists = dimensionMapper.selectCount(new LambdaQueryWrapper<SmDimensionEntity>()
                    .eq(SmDimensionEntity::getModelId, model.getId())
                    .eq(SmDimensionEntity::getName, dim)) > 0;
            if (!exists) {
                throw new BizException(404, side + "口径筛选维度不存在: " + dim);
            }
        }
    }

    /**
     * 跨数据源引用校验：一组被引用指标必须同属同一数据源。
     * 指标归属由引用链解析，跨源引用会让指标归属不唯一，按数据源管理时不落在任何一侧。
     * 解析不出数据源的指标跳过，交由其它校验兜底。
     */
    private void assertSameDatasource(List<MetricEntity> metrics, String what) {
        Map<Long, Long> modelDatasource = modelDatasourceIndex();
        Map<String, MetricEntity> metricByName = metricNameIndex();
        Long expected = null;
        String expectedName = null;
        for (MetricEntity metric : metrics) {
            Long datasourceId = resolveDatasourceIdQuietly(metric, modelDatasource, metricByName,
                    new HashMap<>(), new HashSet<>());
            if (datasourceId == null) {
                continue;
            }
            if (expected == null) {
                expected = datasourceId;
                expectedName = metric.getName();
            } else if (!expected.equals(datasourceId)) {
                throw new BizException(what + "必须属于同一数据源：" + expectedName + " 与 " + metric.getName());
            }
        }
    }

    /** 按「数据源 + 指标名」查指标；数据源为空时按名称全局兜底（仅兼容迁移前数据） */
    private MetricEntity findMetric(String name, Long datasourceId) {
        if (isBlank(name)) {
            return null;
        }
        LambdaQueryWrapper<MetricEntity> wrapper = new LambdaQueryWrapper<MetricEntity>()
                .eq(MetricEntity::getName, name.trim());
        if (datasourceId != null) {
            wrapper.eq(MetricEntity::getDatasourceId, datasourceId);
        }
        MetricEntity metric = metricMapper.selectOne(wrapper.last("LIMIT 1"));
        if (metric == null && datasourceId != null) {
            metric = metricMapper.selectOne(new LambdaQueryWrapper<MetricEntity>()
                    .eq(MetricEntity::getName, name.trim())
                    .isNull(MetricEntity::getDatasourceId).last("LIMIT 1"));
        }
        return metric;
    }

    /**
     * 解析本次保存的指标归属数据源：请求显式指定优先；更新时沿用已有归属且不允许变更；
     * 缺省时按模型 / 引用的指标推导。
     */
    private Long resolveRequestDatasource(MetricSaveReq req, MetricEntity existing) {
        Long existingDs = existing == null ? null : existing.getDatasourceId();
        Long requestedDs = req.getDatasourceId();
        if (existingDs != null) {
            if (requestedDs != null && !requestedDs.equals(existingDs)) {
                throw new BizException("指标所属数据源不可变更，请在目标数据源下重新创建指标");
            }
            return existingDs;
        }
        if (requestedDs != null) {
            return requestedDs;
        }
        if (req.getModelId() != null) {
            SemanticModelEntity model = modelMapper.selectById(req.getModelId());
            if (model == null) {
                throw new BizException(404, "模型不存在: " + req.getModelId());
            }
            return model.getDatasourceId();
        }
        MetricEntity ref = findReferencedMetric(req);
        if (ref != null) {
            Long refDs = ref.getDatasourceId();
            if (refDs == null) {
                refDs = resolveDatasourceIdQuietly(ref, modelDatasourceIndex(), metricNameIndex(),
                        new HashMap<>(), new HashSet<>());
            }
            if (refDs != null) {
                return refDs;
            }
        }
        throw new BizException("无法确定指标所属数据源，请指定数据源或绑定模型");
    }

    /** 按指标类型取一个用于推导数据源的引用指标 */
    private MetricEntity findReferencedMetric(MetricSaveReq req) {
        String type = req.getMetricType();
        if ("RATIO".equals(type) || "CONVERSION".equals(type)) {
            MetricEntity num = findMetric(req.getNumeratorMeasure(), null);
            return num != null ? num : findMetric(req.getDenominatorMeasure(), null);
        }
        if ("CUMULATIVE".equals(type)) {
            return findMetric(req.getMeasureName(), null);
        }
        if ("DERIVED".equals(type) && !isBlank(req.getExpression())) {
            for (String ref : idents(req.getExpression())) {
                MetricEntity target = findMetric(ref, null);
                if (target != null) {
                    return target;
                }
            }
        }
        return null;
    }

    /** DERIVED 环检测：从表达式引用出发 DFS，回到自身即环（引用限定在同一数据源内） */
    private void assertNoCycle(String name, String expression, Long datasourceId) {
        Set<String> visited = new HashSet<>();
        Deque<String> stack = new ArrayDeque<>(idents(expression));
        while (!stack.isEmpty()) {
            String current = stack.poll();
            if (current.equals(name)) {
                throw new BizException("指标循环引用: " + name);
            }
            if (!visited.add(current)) {
                continue;
            }
            MetricEntity metric = findMetric(current, datasourceId);
            if (metric == null) {
                throw new BizException(404, "引用指标在该数据源下不存在: " + current);
            }
            if ("DERIVED".equals(metric.getMetricType()) && !isBlank(metric.getExpression())) {
                stack.addAll(idents(metric.getExpression()));
            }
        }
    }

    /** 停用/删除前检查：是否被同一数据源内的其它 DERIVED / RATIO 指标引用 */
    private void assertNotReferenced(Long datasourceId, String name, Long selfId, String action) {
        List<MetricEntity> derived = metricMapper.selectList(new LambdaQueryWrapper<MetricEntity>()
                .eq(MetricEntity::getMetricType, "DERIVED"));
        for (MetricEntity m : derived) {
            if (m.getId().equals(selfId) || !sameDatasource(m, datasourceId)) {
                continue;
            }
            if (!isBlank(m.getExpression()) && idents(m.getExpression()).contains(name)) {
                throw new BizException("指标 " + name + " 被 DERIVED 指标 " + m.getName() + " 引用，请先处理该指标再" + action);
            }
        }
        List<MetricEntity> ratios = metricMapper.selectList(new LambdaQueryWrapper<MetricEntity>()
                .eq(MetricEntity::getMetricType, "RATIO"));
        for (MetricEntity m : ratios) {
            if (m.getId().equals(selfId) || !sameDatasource(m, datasourceId)) {
                continue;
            }
            if (name.equals(m.getNumeratorMeasure()) || name.equals(m.getDenominatorMeasure())) {
                throw new BizException("指标 " + name + " 被 RATIO 指标 " + m.getName()
                        + " 的分子/分母引用，请先处理该指标再" + action);
            }
        }
    }

    private boolean sameDatasource(MetricEntity metric, Long datasourceId) {
        if (datasourceId == null || metric.getDatasourceId() == null) {
            return true;
        }
        return datasourceId.equals(metric.getDatasourceId());
    }

    /** 提取表达式中的标识符（指标引用名） */
    private Set<String> idents(String expression) {
        Set<String> out = new HashSet<>();
        int i = 0;
        while (i < expression.length()) {
            char c = expression.charAt(i);
            if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (j < expression.length() && (Character.isLetterOrDigit(expression.charAt(j))
                        || expression.charAt(j) == '_')) {
                    j++;
                }
                String ident = expression.substring(i, j);
                boolean function = j < expression.length() && expression.charAt(j) == '(';
                if (!function && !Set.of("ROUND", "ABS", "GREATEST", "LEAST", "COALESCE")
                        .contains(ident.toUpperCase())) {
                    out.add(ident);
                }
                i = j;
            } else {
                i++;
            }
        }
        return out;
    }

    private void apply(MetricEntity metric, MetricSaveReq req) {
        metric.setName(req.getName());
        metric.setLabel(req.getLabel());
        metric.setDescription(req.getDescription());
        metric.setMetricType(req.getMetricType());
        if ("DERIVED".equals(req.getMetricType())) {
            metric.setModelId(null);
            metric.setMeasureName(null);
            metric.setNumeratorMeasure(null);
            metric.setDenominatorMeasure(null);
        } else if ("CUMULATIVE".equals(req.getMetricType())) {
            metric.setModelId(null);
            metric.setMeasureName(req.getMeasureName());
            metric.setNumeratorMeasure(null);
            metric.setDenominatorMeasure(null);
            metric.setExpression(null);
        } else {
            metric.setModelId(req.getModelId());
            if ("SIMPLE".equals(req.getMetricType())) {
                metric.setMeasureName(req.getMeasureName());
                metric.setNumeratorMeasure(null);
                metric.setDenominatorMeasure(null);
            } else {
                metric.setMeasureName(null);
                metric.setNumeratorMeasure(req.getNumeratorMeasure());
                metric.setDenominatorMeasure(req.getDenominatorMeasure());
            }
            metric.setExpression(null);
        }
        if ("DERIVED".equals(req.getMetricType())) {
            metric.setExpression(req.getExpression());
            List<String> refs = new ArrayList<>(idents(req.getExpression()));
            refs.sort(String::compareTo);
            metric.setRefMetricNames(String.join(",", refs));
        } else {
            metric.setRefMetricNames(null);
        }
        metric.setAllowedDimensions(isBlank(req.getAllowedDimensions()) ? null : req.getAllowedDimensions().trim());
        metric.setMetricTimeDim(blankToNull(req.getMetricTimeDim()));
        metric.setUnit(blankToNull(req.getUnit()));
        metric.setFormat(blankToNull(req.getFormat()));
        metric.setDecimalScale(req.getDecimalScale());
        metric.setCumulativeType(blankToNull(req.getCumulativeType()));
        metric.setCumulativeWindow(req.getCumulativeWindow());
        metric.setConversionEntity(blankToNull(req.getConversionEntity()));
        metric.setConversionWindowDays(req.getConversionWindowDays());
        metric.setOwner(req.getOwner());
        metric.setTags(req.getTags());
        metric.setMetricFilters(isBlank(req.getMetricFilters()) ? null : req.getMetricFilters().trim());
        metric.setNumeratorFilters(isBlank(req.getNumeratorFilters()) ? null : req.getNumeratorFilters().trim());
        metric.setDenominatorFilters(isBlank(req.getDenominatorFilters()) ? null : req.getDenominatorFilters().trim());
        metric.setEnabled(req.getEnabled() == null ? 1 : req.getEnabled());
        if (metric.getVersion() == null) {
            metric.setVersion(1);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private MetricEntity copy(MetricEntity metric) {
        return objectMapper.convertValue(metric, MetricEntity.class);
    }

    private void changeLog(MetricEntity metric, String action, MetricEntity before) {
        try {
            Long operator = com.iqp.security.support.CurrentUser.get();
            jdbcTemplate.update("INSERT INTO metric_change_log "
                            + "(metric_id, metric_name, action, before_json, after_json, operator_id) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    metric.getId(), metric.getName(), action,
                    before == null ? null : objectMapper.writeValueAsString(before),
                    objectMapper.writeValueAsString(metric), operator);
        } catch (Exception e) {
            log.warn("指标变更审计写入失败: metric={}, action={}, error={}", metric.getName(), action, e.getMessage());
        }
    }

    private void syncDependencies(MetricEntity metric) {
        jdbcTemplate.update("DELETE FROM metric_dependency WHERE metric_id = ?", metric.getId());
        List<String> refs = new ArrayList<>();
        if ("DERIVED".equals(metric.getMetricType())) {
            refs.addAll(idents(metric.getExpression() == null ? "" : metric.getExpression()));
        } else if ("RATIO".equals(metric.getMetricType()) || "CONVERSION".equals(metric.getMetricType())) {
            if (!isBlank(metric.getNumeratorMeasure())) refs.add(metric.getNumeratorMeasure());
            if (!isBlank(metric.getDenominatorMeasure())) refs.add(metric.getDenominatorMeasure());
        } else if ("CUMULATIVE".equals(metric.getMetricType()) && !isBlank(metric.getMeasureName())) {
            refs.add(metric.getMeasureName());
        }
        for (String ref : new HashSet<>(refs)) {
            MetricEntity target = findMetric(ref, metric.getDatasourceId());
            if (target == null || target.getId().equals(metric.getId())) {
                continue;
            }
            jdbcTemplate.update("INSERT INTO metric_dependency "
                            + "(metric_id, depends_on_metric_id, dependency_type) VALUES (?, ?, ?) "
                            + "ON CONFLICT (metric_id, depends_on_metric_id) DO NOTHING",
                    metric.getId(), target.getId(), metric.getMetricType());
        }
    }

    /** 指标 → 数据源：优先取已存归属；迁移前的老数据按模型 / 引用链推导 */
    private Long resolveDatasourceId(MetricEntity metric) {
        if (metric.getDatasourceId() != null) {
            return metric.getDatasourceId();
        }
        if ("RATIO".equals(metric.getMetricType()) || "CONVERSION".equals(metric.getMetricType())) {
            MetricEntity numRef = findMetric(metric.getNumeratorMeasure(), null);
            if (numRef != null && numRef.getModelId() != null) {
                SemanticModelEntity model = modelMapper.selectById(numRef.getModelId());
                if (model != null) {
                    return model.getDatasourceId();
                }
            }
        }
        if ("CUMULATIVE".equals(metric.getMetricType())) {
            MetricEntity base = findMetric(metric.getMeasureName(), null);
            if (base != null) {
                return resolveDatasourceId(base);
            }
        }
        if (metric.getModelId() != null) {
            SemanticModelEntity model = modelMapper.selectById(metric.getModelId());
            if (model == null) {
                throw new BizException(404, "模型不存在: " + metric.getModelId());
            }
            return model.getDatasourceId();
        }
        Set<String> refs = idents(metric.getExpression() == null ? "" : metric.getExpression());
        for (String ref : refs) {
            MetricEntity target = findMetric(ref, null);
            if (target != null && target.getDatasourceId() != null) {
                return target.getDatasourceId();
            }
            if (target != null && target.getModelId() != null) {
                SemanticModelEntity model = modelMapper.selectById(target.getModelId());
                if (model != null) {
                    return model.getDatasourceId();
                }
            }
        }
        throw new BizException("无法确定指标 " + metric.getName() + " 所属数据源");
    }

    /** 指标向量化（问数召回） */
    private void upsertEmbedding(MetricEntity metric) {
        try {
            Long datasourceId = resolveDatasourceId(metric);
            // 向量化文本聚焦自然语言（label + description + tags），去掉英文度量名/筛选 JSON/[METRIC] 前缀等噪声
            StringBuilder content = new StringBuilder();
            if (metric.getLabel() != null && !metric.getLabel().isBlank()) {
                content.append(metric.getLabel());
            }
            if (metric.getDescription() != null && !metric.getDescription().isBlank()) {
                if (content.length() > 0) content.append("：");
                content.append(metric.getDescription());
            }
            if (metric.getTags() != null && !metric.getTags().isBlank()) {
                if (content.length() > 0) content.append("，");
                content.append(metric.getTags());
            }
            if (content.length() == 0) {
                content.append(metric.getName());
            }
            embeddingService.upsert(EmbedRefType.METRIC.name(), metric.getId(), datasourceId, content.toString());
        } catch (Exception e) {
            log.warn("指标向量化失败（不阻断保存）: metricId={}, error={}", metric.getId(), e.getMessage());
        }
    }

    private MetricEntity require(Long id) {
        MetricEntity metric = metricMapper.selectById(id);
        if (metric == null) {
            throw new BizException(404, "指标不存在");
        }
        return metric;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
