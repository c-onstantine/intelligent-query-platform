package com.iqp.semantic.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.chat.service.EmbeddingService;
import com.iqp.chat.support.EmbedRefType;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.common.sql.SqlLiterals;
import com.iqp.semantic.mapper.ColumnMetaMapper;
import com.iqp.semantic.mapper.MetricMapper;
import com.iqp.semantic.mapper.SemanticModelMapper;
import com.iqp.semantic.mapper.SmDimensionMapper;
import com.iqp.semantic.mapper.SmJoinMapper;
import com.iqp.semantic.mapper.SmMeasureMapper;
import com.iqp.semantic.mapper.TableMetaMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.iqp.semantic.support.AggFunction;
import com.iqp.semantic.support.ColumnHeuristics;
import com.iqp.semantic.entity.ColumnMetaEntity;
import com.iqp.semantic.support.ColumnRole;
import com.iqp.semantic.support.DimType;
import com.iqp.semantic.entity.MetricEntity;
import com.iqp.semantic.entity.SemanticModelEntity;
import com.iqp.semantic.entity.SmDimensionEntity;
import com.iqp.semantic.entity.SmJoinEntity;
import com.iqp.semantic.entity.SmMeasureEntity;
import com.iqp.semantic.entity.TableMetaEntity;
/**
 * 语义模型管理：模型（表+维度+度量+实体/join）。
 * 子资源（维度/度量/关联）随模型全量保存（整体替换），保证一次提交的一致性。
 */
@Slf4j
@PreAuthorize("@authz.hasPermission('data:model')")
@RestController
@RequestMapping("/api/v1/semantic-models")
@RequiredArgsConstructor
@Validated
public class SemanticModelController {

    private final SemanticModelMapper modelMapper;
    private final SmDimensionMapper dimensionMapper;
    private final SmMeasureMapper measureMapper;
    private final SmJoinMapper joinMapper;
    private final TableMetaMapper tableMetaMapper;
    private final ColumnMetaMapper columnMetaMapper;
    private final MetricMapper metricMapper;
    private final EmbeddingService embeddingService;

    // ==================== 请求结构 ====================

    @Data
    public static class DimItem {
        private String name;
        private String label;
        @NotBlank(message = "维度列不能为空")
        private String columnName;
        /** CATEGORICAL / TIME */
        private String dimType;
        private String enumDict;
    }

    @Data
    public static class MeasureItem {
        private String name;
        private String label;
        private String description;
        @NotBlank(message = "聚合函数不能为空")
        private String agg;
        private String columnName;
        private String unit;
        private Integer nonAdditive;
    }

    @Data
    public static class JoinItem {
        @NotNull(message = "关联模型不能为空")
        private Long rightModelId;
        @NotBlank(message = "本方字段不能为空")
        private String leftColumn;
        @NotBlank(message = "对方字段不能为空")
        private String rightColumn;
        /** LEFT / INNER */
        private String joinType;
        /** MANY_TO_ONE / ONE_TO_MANY / ONE_TO_ONE（左模型 → 右模型），缺省 MANY_TO_ONE */
        private String relationship;
    }

    @Data
    public static class ModelSaveReq {
        @NotNull(message = "数据源不能为空")
        private Long datasourceId;
        @NotNull(message = "表不能为空")
        private Long tableMetaId;
        @NotBlank(message = "模型名不能为空")
        private String name;
        @NotBlank(message = "业务名称不能为空")
        private String label;
        private String description;
        /** 主实体列（join key） */
        private String primaryEntity;
        /** 默认时间维度名 */
        private String defaultTimeDim;
        private Integer enabled;
        private List<DimItem> dimensions = new ArrayList<>();
        private List<MeasureItem> measures = new ArrayList<>();
        private List<JoinItem> joins = new ArrayList<>();
    }

    // ==================== CRUD ====================

    @GetMapping
    public R<List<SemanticModelEntity>> list(@RequestParam(required = false) Long datasourceId,
                                             @RequestParam(required = false) String keyword) {
        LambdaQueryWrapper<SemanticModelEntity> wrapper = new LambdaQueryWrapper<SemanticModelEntity>()
                .eq(datasourceId != null, SemanticModelEntity::getDatasourceId, datasourceId)
                .and(keyword != null && !keyword.isBlank(),
                        w -> w.like(SemanticModelEntity::getName, keyword)
                                .or().like(SemanticModelEntity::getLabel, keyword))
                .orderByAsc(SemanticModelEntity::getName);
        return R.ok(modelMapper.selectList(wrapper));
    }

    @GetMapping("/{id}")
    public R<java.util.Map<String, Object>> detail(@PathVariable Long id) {
        SemanticModelEntity model = requireModel(id);
        return R.ok(java.util.Map.of(
                "model", model,
                "dimensions", dimensionMapper.selectList(new LambdaQueryWrapper<SmDimensionEntity>()
                        .eq(SmDimensionEntity::getModelId, id).orderByAsc(SmDimensionEntity::getId)),
                "measures", measureMapper.selectList(new LambdaQueryWrapper<SmMeasureEntity>()
                        .eq(SmMeasureEntity::getModelId, id).orderByAsc(SmMeasureEntity::getId)),
                "joins", joinMapper.selectList(new LambdaQueryWrapper<SmJoinEntity>()
                        .eq(SmJoinEntity::getLeftModelId, id).orderByAsc(SmJoinEntity::getId))));
    }

    @PostMapping
    @Transactional
    public R<Long> create(@RequestBody @Valid ModelSaveReq req) {
        validate(req, null);
        SemanticModelEntity model = new SemanticModelEntity();
        apply(model, req);
        modelMapper.insert(model);
        saveChildren(model.getId(), req);
        upsertEmbedding(model);
        return R.ok(model.getId());
    }

    @PutMapping("/{id}")
    @Transactional
    public R<Void> update(@PathVariable Long id, @RequestBody @Valid ModelSaveReq req) {
        SemanticModelEntity model = requireModel(id);
        validate(req, id);
        if (!model.getDatasourceId().equals(req.getDatasourceId())) {
            throw new BizException("不允许修改模型所属数据源");
        }
        apply(model, req);
        modelMapper.updateById(model);
        replaceChildren(id, req);
        SemanticModelEntity fresh = requireModel(id);
        upsertEmbedding(fresh);
        return R.ok();
    }

    @DeleteMapping("/{id}")
    @Transactional
    public R<Void> delete(@PathVariable Long id) {
        SemanticModelEntity model = requireModel(id);
        Long refCount = metricMapper.selectCount(new LambdaQueryWrapper<MetricEntity>()
                .eq(MetricEntity::getModelId, id));
        if (refCount != null && refCount > 0) {
            throw new BizException("模型 " + model.getName() + " 被 " + refCount + " 个指标引用，请先删除或迁移相关指标");
        }
        dimensionMapper.delete(new LambdaQueryWrapper<SmDimensionEntity>().eq(SmDimensionEntity::getModelId, id));
        measureMapper.delete(new LambdaQueryWrapper<SmMeasureEntity>().eq(SmMeasureEntity::getModelId, id));
        joinMapper.delete(new LambdaQueryWrapper<SmJoinEntity>()
                .eq(SmJoinEntity::getLeftModelId, id).or().eq(SmJoinEntity::getRightModelId, id));
        modelMapper.deleteById(id);
        embeddingService.delete(EmbedRefType.MODEL.name(), id);
        return R.ok();
    }

    // ==================== 一键生成草稿（不落库） ====================

    @PostMapping("/generate")
    public R<ModelSaveReq> generate(@RequestBody java.util.Map<String, Object> body) {
        Long datasourceId = longOf(body.get("datasourceId"), "datasourceId 不能为空");
        Long tableMetaId = longOf(body.get("tableMetaId"), "tableMetaId 不能为空");
        TableMetaEntity table = tableMetaMapper.selectById(tableMetaId);
        if (table == null) {
            throw new BizException(404, "表不存在");
        }
        List<ColumnMetaEntity> columns = columnMetaMapper.selectList(new LambdaQueryWrapper<ColumnMetaEntity>()
                .eq(ColumnMetaEntity::getTableMetaId, tableMetaId).orderByAsc(ColumnMetaEntity::getId));
        ModelSaveReq draft = new ModelSaveReq();
        draft.setDatasourceId(datasourceId);
        draft.setTableMetaId(tableMetaId);
        draft.setName(table.getTableName());
        draft.setLabel(table.getBusinessName() == null || table.getBusinessName().isBlank()
                ? table.getTableName() : table.getBusinessName());
        draft.setDescription(table.getDescription());
        draft.setEnabled(1);
        List<DimItem> dims = new ArrayList<>();
        List<MeasureItem> measures = new ArrayList<>();
        String firstIdEntity = null;
        String firstPkEntity = null;
        for (ColumnMetaEntity col : columns) {
            String roleName = col.getRoleType() == null || col.getRoleType().isBlank()
                    ? ColumnHeuristics.guessRole(col.getColumnName(), col.getDataType())
                    : col.getRoleType();
            ColumnRole role = ColumnRole.parse(roleName);
            if (role == null) {
                role = ColumnRole.DIMENSION;
            }
            switch (role) {
                case MEASURE -> {
                    MeasureItem m = new MeasureItem();
                    m.setName(col.getColumnName());
                    m.setLabel(col.getBusinessName() == null || col.getBusinessName().isBlank()
                            ? col.getColumnName() : col.getBusinessName());
                    m.setDescription(col.getDescription());
                    m.setAgg(ColumnHeuristics.guessAgg(col.getColumnName(), col.getDataType()));
                    m.setColumnName(col.getColumnName());
                    m.setNonAdditive(0);
                    measures.add(m);
                }
                case TIME -> {
                    DimItem d = toDim(col, DimType.TIME.name());
                    dims.add(d);
                    draft.setDefaultTimeDim(d.getName());
                }
                case ID -> {
                    // 主键列优先作为主实体，否则取第一个 ID 角色列兜底
                    if (firstIdEntity == null) {
                        firstIdEntity = col.getColumnName();
                    }
                    if (firstPkEntity == null && col.getIsPrimaryKey() != null && col.getIsPrimaryKey() == 1) {
                        firstPkEntity = col.getColumnName();
                    }
                    dims.add(toDim(col, DimType.CATEGORICAL.name()));
                }
                default -> dims.add(toDim(col, DimType.CATEGORICAL.name()));
            }
        }
        draft.setDimensions(dims);
        draft.setMeasures(measures);
        draft.setPrimaryEntity(firstPkEntity != null ? firstPkEntity : firstIdEntity);
        return R.ok(draft);
    }

    private DimItem toDim(ColumnMetaEntity col, String dimType) {
        DimItem d = new DimItem();
        d.setName(col.getColumnName());
        d.setLabel(col.getBusinessName());
        d.setColumnName(col.getColumnName());
        d.setDimType(dimType);
        d.setEnumDict(col.getEnumDict());
        return d;
    }

    // ==================== 校验与保存 ====================

    private void validate(ModelSaveReq req, Long selfId) {
        trimNames(req);
        if (!SqlLiterals.isValidIdentifier(req.getName())) {
            throw new BizException("模型名仅允许字母数字下划线");
        }
        SemanticModelEntity exists = modelMapper.selectOne(new LambdaQueryWrapper<SemanticModelEntity>()
                .eq(SemanticModelEntity::getName, req.getName()).last("LIMIT 1"));
        if (exists != null && !exists.getId().equals(selfId)) {
            throw new BizException("模型名已存在: " + req.getName());
        }
        SemanticModelEntity sameTable = modelMapper.selectOne(new LambdaQueryWrapper<SemanticModelEntity>()
                .eq(SemanticModelEntity::getDatasourceId, req.getDatasourceId())
                .eq(SemanticModelEntity::getTableMetaId, req.getTableMetaId()).last("LIMIT 1"));
        if (sameTable != null && !sameTable.getId().equals(selfId)) {
            throw new BizException("该表已建模型: " + sameTable.getName());
        }
        TableMetaEntity table = tableMetaMapper.selectById(req.getTableMetaId());
        if (table == null || !table.getDatasourceId().equals(req.getDatasourceId())) {
            throw new BizException("表不存在或不属于该数据源");
        }
        Set<String> dimNames = new HashSet<>();
        for (DimItem d : orEmpty(req.getDimensions())) {
            if (!SqlLiterals.isValidIdentifier(d.getName())) {
                throw new BizException("维度名非法: " + d.getName());
            }
            if (!dimNames.add(d.getName())) {
                throw new BizException("维度名重复: " + d.getName());
            }
            if (!DimType.isValid(d.getDimType())) {
                throw new BizException("维度类型仅支持 CATEGORICAL/TIME: " + d.getName());
            }
            if (!SqlLiterals.isValidIdentifier(d.getColumnName())) {
                throw new BizException("维度列名非法: " + d.getColumnName());
            }
        }
        Set<String> measureNames = new HashSet<>();
        for (MeasureItem m : orEmpty(req.getMeasures())) {
            if (!SqlLiterals.isValidIdentifier(m.getName())) {
                throw new BizException("度量名非法: " + m.getName());
            }
            if (!measureNames.add(m.getName())) {
                throw new BizException("度量名重复: " + m.getName());
            }
            if (m.getAgg() == null || m.getAgg().isBlank()) {
                throw new BizException("度量 " + m.getName() + " 未选择聚合函数，请确认后再保存");
            }
            AggFunction agg = AggFunction.parse(m.getAgg());
            if (agg == null) {
                throw new BizException("聚合函数非法: " + m.getAgg());
            }
            if (agg != AggFunction.NONE && (m.getColumnName() == null || m.getColumnName().isBlank())) {
                throw new BizException("度量 " + m.getName() + " 需配置统计字段");
            }
            if (m.getColumnName() != null && !SqlLiterals.isValidIdentifier(m.getColumnName())) {
                throw new BizException("统计字段名非法: " + m.getColumnName());
            }
        }
        Set<String> seenJoin = new HashSet<>();
        for (JoinItem j : orEmpty(req.getJoins())) {
            SemanticModelEntity right = modelMapper.selectById(j.getRightModelId());
            if (right == null) {
                throw new BizException("关联模型不存在: " + j.getRightModelId());
            }
            if (!right.getDatasourceId().equals(req.getDatasourceId())) {
                throw new BizException("关联模型 " + right.getName() + " 属于其它数据源");
            }
            if (!seenJoin.add(j.getRightModelId() + ":" + j.getLeftColumn() + ":" + j.getRightColumn())) {
                throw new BizException("重复的关联配置");
            }
            if (!SqlLiterals.isValidIdentifier(j.getLeftColumn())) {
                throw new BizException("关联字段名非法: " + j.getLeftColumn());
            }
            if (!SqlLiterals.isValidIdentifier(j.getRightColumn())) {
                throw new BizException("关联字段名非法: " + j.getRightColumn());
            }
            if (j.getJoinType() != null && !j.getJoinType().matches("LEFT|INNER")) {
                throw new BizException("join 类型仅支持 LEFT/INNER");
            }
        }
        // 被指标引用的度量不可被删除/改名
        if (selfId != null) {
            List<MetricEntity> refs = metricMapper.selectList(new LambdaQueryWrapper<MetricEntity>()
                    .eq(MetricEntity::getModelId, selfId)
                    .in(MetricEntity::getMetricType, List.of("SIMPLE", "RATIO")));
            for (MetricEntity metric : refs) {
                List<String> needed = new ArrayList<>();
                if (metric.getMeasureName() != null) {
                    needed.add(metric.getMeasureName());
                }
                if (metric.getNumeratorMeasure() != null) {
                    needed.add(metric.getNumeratorMeasure());
                }
                if (metric.getDenominatorMeasure() != null) {
                    needed.add(metric.getDenominatorMeasure());
                }
                for (String need : needed) {
                    if (!measureNames.contains(need)) {
                        throw new BizException("度量 " + need + " 被指标 " + metric.getName() + " 引用，不能删除或改名");
                    }
                }
            }
        }
    }

    /** 裁剪所有名称/列名首尾空白，避免复制粘贴带入的空格、换行触发标识符校验失败 */
    private void trimNames(ModelSaveReq req) {
        req.setName(trim(req.getName()));
        req.setLabel(trim(req.getLabel()));
        req.setPrimaryEntity(trim(req.getPrimaryEntity()));
        req.setDefaultTimeDim(trim(req.getDefaultTimeDim()));
        for (DimItem d : orEmpty(req.getDimensions())) {
            d.setName(trim(d.getName()));
            d.setColumnName(trim(d.getColumnName()));
        }
        for (MeasureItem m : orEmpty(req.getMeasures())) {
            m.setName(trim(m.getName()));
            m.setColumnName(trim(m.getColumnName()));
        }
        for (JoinItem j : orEmpty(req.getJoins())) {
            j.setLeftColumn(trim(j.getLeftColumn()));
            j.setRightColumn(trim(j.getRightColumn()));
        }
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    private void apply(SemanticModelEntity model, ModelSaveReq req) {
        model.setDatasourceId(req.getDatasourceId());
        model.setTableMetaId(req.getTableMetaId());
        model.setName(req.getName());
        model.setLabel(req.getLabel());
        model.setDescription(req.getDescription());
        model.setPrimaryEntity(req.getPrimaryEntity());
        model.setDefaultTimeDim(req.getDefaultTimeDim());
        model.setEnabled(req.getEnabled() == null ? 1 : req.getEnabled());
    }

    private void saveChildren(Long modelId, ModelSaveReq req) {
        for (DimItem d : orEmpty(req.getDimensions())) {
            SmDimensionEntity e = new SmDimensionEntity();
            e.setModelId(modelId);
            e.setName(d.getName());
            e.setLabel(d.getLabel());
            e.setColumnName(d.getColumnName());
            e.setDimType(d.getDimType());
            e.setEnumDict(d.getEnumDict());
            dimensionMapper.insert(e);
        }
        for (MeasureItem m : orEmpty(req.getMeasures())) {
            SmMeasureEntity e = new SmMeasureEntity();
            e.setModelId(modelId);
            e.setName(m.getName());
            e.setLabel(m.getLabel());
            e.setDescription(m.getDescription());
            e.setAgg(m.getAgg());
            e.setColumnName(m.getColumnName());
            e.setUnit(m.getUnit());
            e.setNonAdditive(m.getNonAdditive() == null ? 0 : m.getNonAdditive());
            measureMapper.insert(e);
        }
        for (JoinItem j : orEmpty(req.getJoins())) {
            SmJoinEntity e = new SmJoinEntity();
            e.setLeftModelId(modelId);
            e.setRightModelId(j.getRightModelId());
            e.setLeftColumn(j.getLeftColumn());
            e.setRightColumn(j.getRightColumn());
            e.setJoinType(j.getJoinType() == null ? "LEFT" : j.getJoinType());
            e.setRelationship(normalizeRelationship(j.getRelationship()));
            joinMapper.insert(e);
        }
    }

    private String normalizeRelationship(String relationship) {
        if (relationship == null || relationship.isBlank()) {
            return "MANY_TO_ONE";
        }
        String value = relationship.toUpperCase().trim();
        if (!"MANY_TO_ONE".equals(value) && !"ONE_TO_MANY".equals(value) && !"ONE_TO_ONE".equals(value)) {
            throw new BizException("关联基数仅支持 MANY_TO_ONE / ONE_TO_MANY / ONE_TO_ONE");
        }
        return value;
    }

    private void replaceChildren(Long modelId, ModelSaveReq req) {
        dimensionMapper.delete(new LambdaQueryWrapper<SmDimensionEntity>().eq(SmDimensionEntity::getModelId, modelId));
        measureMapper.delete(new LambdaQueryWrapper<SmMeasureEntity>().eq(SmMeasureEntity::getModelId, modelId));
        joinMapper.delete(new LambdaQueryWrapper<SmJoinEntity>().eq(SmJoinEntity::getLeftModelId, modelId));
        saveChildren(modelId, req);
    }

    /** 模型向量化（NL2SQL 与语义路由召回） */
    private void upsertEmbedding(SemanticModelEntity model) {
        try {
            List<SmDimensionEntity> dims = dimensionMapper.selectList(new LambdaQueryWrapper<SmDimensionEntity>()
                    .eq(SmDimensionEntity::getModelId, model.getId()));
            List<SmMeasureEntity> measures = measureMapper.selectList(new LambdaQueryWrapper<SmMeasureEntity>()
                    .eq(SmMeasureEntity::getModelId, model.getId()));
            String content = "模型 " + model.getName() + "（" + model.getLabel() + "）"
                    + (model.getDescription() == null ? "" : "，" + model.getDescription())
                    + "，维度：" + dims.stream().map(d -> d.getName()
                            + (d.getLabel() == null ? "" : "（" + d.getLabel() + "）"))
                            .collect(Collectors.joining("、"))
                    + "，度量：" + measures.stream().map(m -> m.getName()
                            + (m.getLabel() == null ? "" : "（" + m.getLabel() + "）") + " " + m.getAgg())
                            .collect(Collectors.joining("、"));
            embeddingService.upsert(EmbedRefType.MODEL.name(), model.getId(), model.getDatasourceId(), content);
        } catch (Exception e) {
            log.warn("模型向量化失败（不阻断保存）: modelId={}, error={}", model.getId(), e.getMessage());
        }
    }

    private SemanticModelEntity requireModel(Long id) {
        SemanticModelEntity model = modelMapper.selectById(id);
        if (model == null) {
            throw new BizException(404, "模型不存在");
        }
        return model;
    }

    private Long longOf(Object value, String message) {
        if (value == null) {
            throw new BizException(message);
        }
        try {
            return Long.valueOf(value.toString());
        } catch (NumberFormatException e) {
            throw new BizException(message);
        }
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? new ArrayList<>() : list;
    }
}
