package com.iqp.feedback.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iqp.chat.support.TraceContext;
import com.iqp.common.exception.BizException;
import com.iqp.nl2sql.service.Nl2SqlService;
import com.iqp.nl2sql.service.TargetQueryExecutor;
import com.iqp.security.support.CurrentUser;
import com.iqp.security.service.SecurityQueryExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.iqp.feedback.entity.EvaluationCaseEntity;
import com.iqp.feedback.mapper.EvaluationCaseMapper;
import com.iqp.feedback.entity.EvaluationRunEntity;
import com.iqp.feedback.mapper.EvaluationRunMapper;
/**
 * 回归评测运行：批量回放 GOLDEN 案例（expected_sql）→ NL2SQL 重新生成 SQL → 双 SQL 执行结果比对 → 准确率报告。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvaluationRunService {

    private final EvaluationCaseMapper caseMapper;
    private final EvaluationRunMapper runMapper;
    private final Nl2SqlService nl2SqlService;
    private final SecurityQueryExecutor securityQueryExecutor;
    private final ObjectMapper objectMapper;

    @Transactional
    public EvaluationRunEntity run() {
        Long userId = CurrentUser.require();
        List<EvaluationCaseEntity> cases = caseMapper.selectList(new LambdaQueryWrapper<EvaluationCaseEntity>()
                .eq(EvaluationCaseEntity::getCaseType, "GOLDEN")
                .eq(EvaluationCaseEntity::getStatus, "ANNOTATED")
                .isNotNull(EvaluationCaseEntity::getExpectedSql)
                .orderByAsc(EvaluationCaseEntity::getId));
        if (cases.isEmpty()) {
            throw new BizException("没有可评测的 GOLDEN 案例（请先标注 expectedSql）");
        }

        List<Map<String, Object>> details = new ArrayList<>();
        int passed = 0;
        TraceContext ctx = TraceContext.builder()
                .traceId(UUID.randomUUID().toString().replace("-", ""))
                .userId(userId)
                .build();

        for (EvaluationCaseEntity c : cases) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("id", c.getId());
            detail.put("question", c.getQuestion());
            detail.put("expectedSql", c.getExpectedSql());
            boolean ok = false;
            String actualSql = null;
            String diff = null;
            try {
                Nl2SqlService.GenerationResult gen = nl2SqlService.generate(ctx, c.getDatasourceId(), c.getQuestion());
                actualSql = gen.getSql();
                detail.put("actualSql", actualSql);
                TargetQueryExecutor.QueryResult expected = securityQueryExecutor.execute(
                        ctx, c.getDatasourceId(), "EVAL", c.getExpectedSql(), List.of());
                TargetQueryExecutor.QueryResult actual = securityQueryExecutor.execute(
                        ctx, c.getDatasourceId(), "EVAL", actualSql, gen.getParams());
                ok = compare(expected, actual);
                if (!ok) {
                    diff = "行数 " + expected.getRowCount() + " vs " + actual.getRowCount()
                            + (expected.getColumns().equals(actual.getColumns()) ? "" : "；列不一致");
                }
            } catch (Exception e) {
                log.warn("案例评测异常: id={}, error={}", c.getId(), e.getMessage());
                diff = "执行异常: " + e.getMessage();
            }
            detail.put("passed", ok);
            detail.put("diff", diff);
            if (ok) {
                passed++;
            }
            c.setActualSql(actualSql);
            c.setStatus(ok ? "PASS" : "FAIL");
            caseMapper.updateById(c);
            details.add(detail);
        }

        EvaluationRunEntity run = new EvaluationRunEntity();
        run.setRunBy(userId);
        run.setTotal(cases.size());
        run.setPassed(passed);
        run.setFailed(cases.size() - passed);
        run.setAccuracy(round(passed * 100.0 / cases.size()));
        try {
            run.setDetails(objectMapper.writeValueAsString(details));
        } catch (Exception e) {
            run.setDetails("[]");
        }
        runMapper.insert(run);
        return run;
    }

    public EvaluationRunEntity getRun(Long id) {
        EvaluationRunEntity run = runMapper.selectById(id);
        if (run == null) {
            throw new BizException(404, "评测运行记录不存在");
        }
        return run;
    }

    private boolean compare(TargetQueryExecutor.QueryResult expected, TargetQueryExecutor.QueryResult actual) {
        if (expected.getRowCount() != actual.getRowCount()) {
            return false;
        }
        if (!expected.getColumns().equals(actual.getColumns())) {
            return false;
        }
        String hashA = hashRows(expected.getRows());
        String hashB = hashRows(actual.getRows());
        return hashA != null && hashA.equals(hashB);
    }

    private String hashRows(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return "empty";
        }
        try {
            return Integer.toHexString(objectMapper.writeValueAsString(rows).hashCode());
        } catch (Exception e) {
            return null;
        }
    }

    private double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
