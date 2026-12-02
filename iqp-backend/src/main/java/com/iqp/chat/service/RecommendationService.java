package com.iqp.chat.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.service.AppConfigService;
import com.iqp.nl2sql.entity.SqlExampleEntity;
import com.iqp.nl2sql.mapper.SqlExampleMapper;
import com.iqp.semantic.entity.MetricEntity;
import com.iqp.semantic.entity.SmDimensionEntity;
import com.iqp.semantic.mapper.MetricMapper;
import com.iqp.semantic.mapper.SmDimensionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 猜你想问（输入框上方推荐，规则生成无 LLM 开销）：
 * 1. SQL 示例库问题优先（业务高频问法，人工筛选过）
 * 2. 启用指标模板补足（"最近30天{指标}整体表现如何" / "按{维度}看最近30天{指标}"）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecommendationService {

    private static final int MAX_METRIC_SCAN = 20;

    private final SqlExampleMapper sqlExampleMapper;
    private final MetricMapper metricMapper;
    private final SmDimensionMapper smDimensionMapper;
    private final com.iqp.semantic.mapper.SemanticModelMapper modelMapper;
    private final com.iqp.security.service.PermissionService permissionService;
    private final AppConfigService appConfigService;

    public List<String> recommend(Long datasourceId) {
        int topn = appConfigService.getInt("recommendation.topn", 5);
        if (topn <= 0) {
            return List.of();
        }
        Set<String> results = new LinkedHashSet<>();

        // SQL 示例优先（按数据源隔离；自动模式无数据源上下文，跳过）
        if (datasourceId != null) {
            List<SqlExampleEntity> examples = sqlExampleMapper.selectList(
                    new LambdaQueryWrapper<SqlExampleEntity>()
                            .eq(SqlExampleEntity::getDatasourceId, datasourceId)
                            .eq(SqlExampleEntity::getStatus, "ENABLED")
                            .orderByDesc(SqlExampleEntity::getPriority)
                            .orderByDesc(SqlExampleEntity::getId)
                            .last("LIMIT " + topn));
            for (SqlExampleEntity e : examples) {
                if (results.size() >= topn) {
                    break;
                }
                if (e.getQuestion() != null && !e.getQuestion().isBlank()) {
                    results.add(e.getQuestion().trim());
                }
            }
        }

        if (results.size() < topn) {
            Set<Long> visible = permissionService.visibleDatasourceIds(
                    com.iqp.security.support.CurrentUser.get());
            List<MetricEntity> metrics = metricMapper.selectList(
                    new LambdaQueryWrapper<MetricEntity>()
                            .eq(MetricEntity::getEnabled, 1)
                            .orderByDesc(MetricEntity::getId)
                            .last("LIMIT " + MAX_METRIC_SCAN));
            for (MetricEntity metric : metrics) {
                if (results.size() >= topn) {
                    break;
                }
                if (datasourceId != null || visible != null) {
                    if (metric.getModelId() == null) {
                        continue;
                    }
                    var model = modelMapper.selectById(metric.getModelId());
                    if (model == null) {
                        continue;
                    }
                    if (datasourceId != null && !datasourceId.equals(model.getDatasourceId())) {
                        continue;
                    }
                    if (visible != null && !visible.contains(model.getDatasourceId())) {
                        continue;
                    }
                }
                String label = metric.getLabel() == null || metric.getLabel().isBlank()
                        ? metric.getName() : metric.getLabel();
                if (label == null || label.isBlank()) {
                    continue;
                }
                results.add("最近30天" + label + "整体表现如何");
                if (results.size() < topn && metric.getModelId() != null) {
                    String dimQuestion = buildDimensionQuestion(metric.getModelId(), label);
                    if (dimQuestion != null) {
                        results.add(dimQuestion);
                    }
                }
            }
        }
        return new ArrayList<>(results);
    }

    /** 指标所属模型的第一个维度 → "按{维度}看最近30天{指标}" */
    private String buildDimensionQuestion(Long modelId, String metricLabel) {
        List<SmDimensionEntity> dims = smDimensionMapper.selectList(
                new LambdaQueryWrapper<SmDimensionEntity>()
                        .eq(SmDimensionEntity::getModelId, modelId)
                        .orderByAsc(SmDimensionEntity::getId)
                        .last("LIMIT 1"));
        if (dims.isEmpty()) {
            return null;
        }
        SmDimensionEntity dim = dims.get(0);
        String dimLabel = dim.getLabel() == null || dim.getLabel().isBlank()
                ? dim.getName() : dim.getLabel();
        if (dimLabel == null || dimLabel.isBlank()) {
            return null;
        }
        return "按" + dimLabel + "看最近30天" + metricLabel;
    }
}
