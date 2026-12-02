package com.iqp.nl2sql.service;

import com.iqp.common.config.IqpProperties;
import com.iqp.common.exception.BizException;
import com.iqp.datasource.service.DynamicDataSourceManager;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 目标库查询执行器：超时控制 + 行数上限（只读池）。
 */
@Service
@RequiredArgsConstructor
public class TargetQueryExecutor {

    private final DynamicDataSourceManager poolManager;
    private final IqpProperties properties;

    @Data
    public static class QueryResult {
        private List<String> columns = new ArrayList<>();
        private List<Map<String, Object>> rows = new ArrayList<>();
        private long rowCount;
        private boolean truncated;
        private long elapsedMs;
    }

    public QueryResult execute(Long datasourceId, String sql, List<Object> params) {
        return execute(datasourceId, sql, params, 0);
    }

    public QueryResult execute(Long datasourceId, String sql, List<Object> params, int fetchLimit) {
        javax.sql.DataSource dataSource = poolManager.lease(datasourceId);
        try {
            JdbcTemplate template = new JdbcTemplate(dataSource);
            template.setQueryTimeout(properties.getSql().getQueryTimeoutSeconds());
            int hardMax = (int) properties.getSql().getMaxRows();
            int maxRows = fetchLimit > 0 ? Math.min(fetchLimit + 1, hardMax) : hardMax;
            template.setMaxRows(maxRows);

            long start = System.currentTimeMillis();
            List<Map<String, Object>> raw = template.queryForList(sql, params != null ? params.toArray() : new Object[0]);
            long elapsed = System.currentTimeMillis() - start;

            QueryResult result = new QueryResult();
            result.setElapsedMs(elapsed);
            if (fetchLimit > 0 && raw.size() > fetchLimit) {
                raw = new ArrayList<>(raw.subList(0, fetchLimit));
                result.setTruncated(true);
            }
            if (raw.isEmpty()) {
                return result;
            }
            result.setColumns(new ArrayList<>(raw.get(0).keySet()));
            result.setRows(raw);
            result.setRowCount(raw.size());
            return result;
        } finally {
            poolManager.release(datasourceId);
        }
    }

    public long countExceeds(Long datasourceId, String sql, List<Object> params) {
        JdbcTemplate template = new JdbcTemplate(poolManager.get(datasourceId));
        template.setQueryTimeout(properties.getSql().getQueryTimeoutSeconds());
        Long count = template.queryForObject("SELECT COUNT(*) FROM (" + sql + ") _iqp_count", Long.class,
                params != null ? params.toArray() : new Object[0]);
        return count != null ? count : 0;
    }
}
