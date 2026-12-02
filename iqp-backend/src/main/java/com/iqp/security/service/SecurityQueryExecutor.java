package com.iqp.security.service;

import com.iqp.chat.service.QueryLogService;
import com.iqp.chat.support.TraceContext;
import com.iqp.nl2sql.service.TargetQueryExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.iqp.security.entity.ColumnPermissionEntity;
import com.iqp.security.entity.RowPermissionEntity;
/**
 * 查询统一出口（所有对目标库的查询必经）：
 * 行权限树形条件 AST 注入 → 执行 → 列 MASK/DENY 后处理 → query_log 记录。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SecurityQueryExecutor {

    private final TargetQueryExecutor targetQueryExecutor;
    private final PermissionService permissionService;
    private final PermissionSqlCompiler permissionSqlCompiler;
    private final RowFilterInjector rowFilterInjector;
    private final QueryLogService queryLogService;

    public TargetQueryExecutor.QueryResult execute(TraceContext ctx, Long datasourceId,
                                                   String routeChannel, String sql, List<Object> params) {
        return execute(ctx, datasourceId, routeChannel, sql, params, 0);
    }

    public TargetQueryExecutor.QueryResult execute(TraceContext ctx, Long datasourceId,
                                                   String routeChannel, String sql, List<Object> params,
                                                   int fetchLimit) {
        long start = System.currentTimeMillis();
        String status = "SUCCESS";
        String errorMsg = null;
        long rowCount = 0;
        try {
            String finalSql = sql;
            if (ctx != null && ctx.getUserId() != null) {
                List<RowPermissionEntity> rules =
                        permissionService.effectiveRowRules(ctx.getUserId(), datasourceId);
                if (!rules.isEmpty()) {
                    String rowFilter = permissionSqlCompiler.compileRules(rules, ctx.getUserId());
                    if (rowFilter != null && !rowFilter.isBlank()) {
                        finalSql = rowFilterInjector.inject(finalSql, rowFilter);
                    }
                }
            }
            TargetQueryExecutor.QueryResult result =
                    targetQueryExecutor.execute(datasourceId, finalSql, params, fetchLimit);
            rowCount = result.getRowCount();
            if (ctx != null && ctx.getUserId() != null) {
                applyColumnPermissions(ctx.getUserId(), datasourceId, result, finalSql);
            }
            return result;
        } catch (RuntimeException e) {
            status = "ERROR";
            errorMsg = e.getMessage();
            throw e;
        } finally {
            if (ctx != null) {
                queryLogService.record(ctx.getTraceId(), ctx.getUserId(), ctx.getConversationId(),
                        ctx.getMessageId(), datasourceId, routeChannel, sql,
                        rowCount, System.currentTimeMillis() - start, status, errorMsg);
            }
        }
    }

    /** 列 MASK 脱敏（保留首尾各1字符）/ DENY 剔除（列与数据一起移除）；按源列名匹配，防 AS 别名绕过 */
    private void applyColumnPermissions(Long userId, Long datasourceId,
                                        TargetQueryExecutor.QueryResult result, String sql) {
        List<ColumnPermissionEntity> rules =
                permissionService.effectiveColumnRules(userId, datasourceId);
        if (rules.isEmpty()) {
            return;
        }
        Map<String, String> aliasMap = sourceColumnAlias(sql);
        List<ColumnPermissionEntity> denyRules = rules.stream()
                .filter(r -> "DENY".equalsIgnoreCase(r.getAction())).toList();
        List<ColumnPermissionEntity> maskRules = rules.stream()
                .filter(r -> !"DENY".equalsIgnoreCase(r.getAction())).toList();
        if (!denyRules.isEmpty()) {
            removeDeniedColumns(result, denyRules, aliasMap);
        }
        if (!maskRules.isEmpty() && !result.getColumns().isEmpty()) {
            for (ColumnPermissionEntity rule : maskRules) {
                for (String column : result.getColumns()) {
                    if (!columnMatches(rule.getColumnName(), column, aliasMap)) {
                        continue;
                    }
                    for (Map<String, Object> row : result.getRows()) {
                        Object value = row.get(column);
                        if (value != null) {
                            row.put(column, mask(String.valueOf(value)));
                        }
                    }
                }
            }
        }
    }

    /** 规则列名匹配：输出列名相等，或该输出列的源列名相等（SELECT col AS alias 场景） */
    private static boolean columnMatches(String ruleColumn, String outputColumn, Map<String, String> aliasMap) {
        if (ruleColumn == null || outputColumn == null) {
            return false;
        }
        if (ruleColumn.equalsIgnoreCase(outputColumn)) {
            return true;
        }
        String source = aliasMap.get(outputColumn);
        return source != null && ruleColumn.equalsIgnoreCase(source);
    }

    /** 顶层 SELECT 裸列的 alias → 源列名映射（解析失败返回空映射，退化为仅按输出列名匹配） */
    private static Map<String, String> sourceColumnAlias(String sql) {
        Map<String, String> map = new HashMap<>();
        if (sql == null || sql.isBlank()) {
            return map;
        }
        try {
            if (!(CCJSqlParserUtil.parse(sql) instanceof Select select)
                    || !(select instanceof PlainSelect plain)) {
                return map;
            }
            for (SelectItem<?> item : plain.getSelectItems()) {
                Expression expr = item.getExpression();
                String alias = item.getAlias() == null ? null : item.getAlias().getName();
                if (expr instanceof Column col && alias != null && !alias.isBlank()) {
                    map.put(alias, col.getColumnName());
                }
            }
        } catch (Exception ignored) {
            return map;
        }
        return map;
    }

    private void removeDeniedColumns(TargetQueryExecutor.QueryResult result,
                                     List<ColumnPermissionEntity> denyRules,
                                     Map<String, String> aliasMap) {
        List<String> denied = new ArrayList<>();
        for (ColumnPermissionEntity rule : denyRules) {
            for (String column : result.getColumns()) {
                if (columnMatches(rule.getColumnName(), column, aliasMap) && !denied.contains(column)) {
                    denied.add(column);
                }
            }
        }
        if (denied.isEmpty()) {
            return;
        }
        result.setColumns(result.getColumns().stream()
                .filter(c -> !denied.contains(c))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new)));
        List<Map<String, Object>> maskedRows = new ArrayList<>();
        for (Map<String, Object> row : result.getRows()) {
            Map<String, Object> filtered = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : row.entrySet()) {
                if (!denied.contains(entry.getKey())) {
                    filtered.put(entry.getKey(), entry.getValue());
                }
            }
            maskedRows.add(filtered);
        }
        result.setRows(maskedRows);
    }

    private static String mask(String value) {
        if (value.length() <= 2) {
            return "***";
        }
        return value.charAt(0) + "****" + value.charAt(value.length() - 1);
    }
}
