package com.iqp.semantic.controller;

import com.iqp.chat.support.TraceContext;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.nl2sql.service.TargetQueryExecutor;
import com.iqp.security.support.CurrentUser;
import com.iqp.security.service.PermissionService;
import com.iqp.security.service.SecurityQueryExecutor;
import com.iqp.datasource.entity.DataSourceEntity;
import com.iqp.datasource.mapper.DataSourceMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import com.iqp.semantic.service.MetricQueryEngine;
/**
 * 语义层统一查询入口（试运行 + 问数共用）。
 * metrics + dimensions + timeRange + filters + comparison → 参数化 SQL → 安全执行。
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/queries")
@RequiredArgsConstructor
@Validated
@PreAuthorize("@authz.hasPermission('data:metric')")
public class QueryController {

    private final MetricQueryEngine queryEngine;
    private final SecurityQueryExecutor securityQueryExecutor;
    private final DataSourceMapper dataSourceMapper;
    private final PermissionService permissionService;

    @Data
    public static class QueryBody {
        private Long datasourceId;
        private MetricQueryEngine.QueryRequest request;
    }

    @PostMapping
    public R<Map<String, Object>> query(@RequestBody QueryBody body) {
        if (body.getDatasourceId() == null) {
            throw new BizException("datasourceId 不能为空");
        }
        DataSourceEntity ds = dataSourceMapper.selectById(body.getDatasourceId());
        if (ds == null) {
            throw new BizException(404, "数据源不存在");
        }
        Long userId = CurrentUser.require();
        java.util.Set<Long> visible = permissionService.visibleDatasourceIds(userId);
        if (visible != null && !visible.contains(body.getDatasourceId())) {
            throw new BizException(403, "无该数据源权限");
        }
        MetricQueryEngine.BuiltSql built = queryEngine.build(body.getDatasourceId(), body.getRequest());
        TraceContext ctx = TraceContext.builder()
                .traceId(java.util.UUID.randomUUID().toString())
                .userId(userId).build();
        TargetQueryExecutor.QueryResult result = securityQueryExecutor.execute(
                ctx, body.getDatasourceId(), "SEMANTIC_TRIAL", built.sql(), built.params());
        java.util.Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("sql", built.sql());
        out.put("params", built.params());
        out.put("outputColumns", built.outputColumns());
        out.put("plan", built.plan());
        out.put("metadata", built.metadata());
        out.put("columns", result.getColumns());
        out.put("rows", result.getRows());
        out.put("rowCount", result.getRowCount());
        return R.ok(out);
    }
}
