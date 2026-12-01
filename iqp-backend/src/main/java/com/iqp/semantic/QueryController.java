package com.iqp.semantic;

import com.iqp.chat.TraceContext;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.nl2sql.TargetQueryExecutor;
import com.iqp.security.CurrentUser;
import com.iqp.security.SecurityQueryExecutor;
import com.iqp.datasource.DataSourceEntity;
import com.iqp.datasource.DataSourceMapper;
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
        MetricQueryEngine.BuiltSql built = queryEngine.build(body.getDatasourceId(), body.getRequest());
        TraceContext ctx = TraceContext.builder().userId(CurrentUser.require()).build();
        TargetQueryExecutor.QueryResult result = securityQueryExecutor.execute(
                ctx, body.getDatasourceId(), "SEMANTIC_TRIAL", built.sql(), built.params());
        return R.ok(Map.of(
                "sql", built.sql(),
                "params", built.params(),
                "outputColumns", built.outputColumns(),
                "columns", result.getColumns(),
                "rows", result.getRows(),
                "rowCount", result.getRowCount()));
    }
}
