package com.iqp.nl2sql.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.chat.service.EmbeddingService;
import com.iqp.chat.support.EmbedRefType;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.feedback.entity.EvaluationCaseEntity;
import com.iqp.feedback.mapper.EvaluationCaseMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import com.iqp.nl2sql.entity.SqlExampleEntity;
import com.iqp.nl2sql.mapper.SqlExampleMapper;
/**
 * NL2SQL few-shot 示例管理：人工录入 + GOLDEN 评测案例一键转入。
 * question 变更自动重新向量化（embedding ref_type=FEWSHOT）。
 */
@Slf4j
@PreAuthorize("@authz.hasPermission('data:sqlexample')")
@RestController
@RequestMapping("/api/v1/sql-examples")
@RequiredArgsConstructor
@Validated
public class SqlExampleController {

    private final SqlExampleMapper sqlExampleMapper;
    private final EvaluationCaseMapper evaluationCaseMapper;
    private final EmbeddingService embeddingService;

    @GetMapping
    public R<List<SqlExampleEntity>> list(@RequestParam(required = false) Long datasourceId,
                                          @RequestParam(required = false) String status,
                                          @RequestParam(required = false) String keyword) {
        return R.ok(sqlExampleMapper.selectList(new LambdaQueryWrapper<SqlExampleEntity>()
                .eq(datasourceId != null, SqlExampleEntity::getDatasourceId, datasourceId)
                .eq(status != null && !status.isBlank(), SqlExampleEntity::getStatus, status)
                .and(keyword != null && !keyword.isBlank(),
                        w -> w.like(SqlExampleEntity::getQuestion, keyword)
                                .or().like(SqlExampleEntity::getTitle, keyword))
                .orderByDesc(SqlExampleEntity::getPriority)
                .orderByDesc(SqlExampleEntity::getId)));
    }

    @Data
    public static class SqlExampleReq {
        @NotNull(message = "数据源不能为空")
        private Long datasourceId;

        private String title;

        @NotBlank(message = "问题不能为空")
        private String question;

        @NotBlank(message = "SQL 不能为空")
        private String sqlText;

        private Integer priority;
    }

    @PostMapping
    @Transactional
    public R<SqlExampleEntity> create(@RequestBody @Valid SqlExampleReq req) {
        SqlExampleEntity entity = new SqlExampleEntity();
        apply(entity, req);
        entity.setStatus("ENABLED");
        entity.setSource("MANUAL");
        entity.setPriority(req.getPriority() == null ? 0 : req.getPriority());
        sqlExampleMapper.insert(entity);
        vectorize(entity);
        return R.ok(entity);
    }

    @PutMapping("/{id}")
    @Transactional
    public R<SqlExampleEntity> update(@PathVariable Long id, @RequestBody @Valid SqlExampleReq req) {
        SqlExampleEntity entity = require(id);
        boolean questionChanged = !entity.getQuestion().equals(req.getQuestion().trim())
                || !entity.getDatasourceId().equals(req.getDatasourceId());
        apply(entity, req);
        entity.setPriority(req.getPriority() == null ? 0 : req.getPriority());
        sqlExampleMapper.updateById(entity);
        if (questionChanged) {
            vectorize(entity);
        }
        return R.ok(entity);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public R<Void> delete(@PathVariable Long id) {
        require(id);
        sqlExampleMapper.deleteById(id);
        embeddingService.delete(EmbedRefType.FEWSHOT.name(), id);
        return R.ok();
    }

    @PostMapping("/{id}/toggle")
    @Transactional
    public R<SqlExampleEntity> toggle(@PathVariable Long id) {
        SqlExampleEntity entity = require(id);
        entity.setStatus("ENABLED".equals(entity.getStatus()) ? "DISABLED" : "ENABLED");
        sqlExampleMapper.updateById(entity);
        return R.ok(entity);
    }

    /** GOLDEN 评测案例一键转入（question + expectedSql → 示例） */
    @PostMapping("/from-evaluation/{caseId}")
    @Transactional
    public R<SqlExampleEntity> fromEvaluation(@PathVariable Long caseId) {
        EvaluationCaseEntity evalCase = evaluationCaseMapper.selectById(caseId);
        if (evalCase == null) {
            throw new BizException(404, "评测案例不存在");
        }
        if (!"GOLDEN".equals(evalCase.getCaseType())) {
            throw new BizException("仅 GOLDEN 案例可转入");
        }
        if (evalCase.getExpectedSql() == null || evalCase.getExpectedSql().isBlank()) {
            throw new BizException("该案例缺少标准 SQL，请先标注");
        }
        if (evalCase.getDatasourceId() == null) {
            throw new BizException("该案例缺少数据源，无法转入");
        }
        Long duplicated = sqlExampleMapper.selectCount(new LambdaQueryWrapper<SqlExampleEntity>()
                .eq(SqlExampleEntity::getRefCaseId, caseId));
        if (duplicated != null && duplicated > 0) {
            throw new BizException(409, "该案例已转入示例库");
        }
        SqlExampleEntity entity = new SqlExampleEntity();
        entity.setDatasourceId(evalCase.getDatasourceId());
        entity.setQuestion(evalCase.getQuestion());
        entity.setSqlText(evalCase.getExpectedSql());
        entity.setStatus("ENABLED");
        entity.setPriority(0);
        entity.setSource("FROM_EVALUATION");
        entity.setRefCaseId(caseId);
        sqlExampleMapper.insert(entity);
        vectorize(entity);
        return R.ok(entity);
    }

    private void apply(SqlExampleEntity entity, SqlExampleReq req) {
        entity.setDatasourceId(req.getDatasourceId());
        entity.setTitle(req.getTitle() == null || req.getTitle().isBlank() ? null : req.getTitle().trim());
        entity.setQuestion(req.getQuestion().trim());
        entity.setSqlText(req.getSqlText().trim());
    }

    /** question 向量化（失败不阻断保存，仅告警：示例主要靠字面召回兜底） */
    private void vectorize(SqlExampleEntity entity) {
        try {
            embeddingService.upsert(EmbedRefType.FEWSHOT.name(), entity.getId(), entity.getDatasourceId(), entity.getQuestion());
        } catch (Exception e) {
            log.warn("示例向量化失败（不阻断保存）: id={}, error={}", entity.getId(), e.getMessage());
        }
    }

    private SqlExampleEntity require(Long id) {
        SqlExampleEntity entity = sqlExampleMapper.selectById(id);
        if (entity == null) {
            throw new BizException(404, "示例不存在");
        }
        return entity;
    }
}
