package com.iqp.security.service;

import com.iqp.chat.service.QueryLogService;
import com.iqp.chat.support.TraceContext;
import com.iqp.nl2sql.service.TargetQueryExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.iqp.security.entity.ColumnPermissionEntity;
import com.iqp.security.entity.RowPermissionEntity;

/**
 * 查询统一出口（所有对目标库的查询必经）：
 * 行权限树形条件 AST 注入 → 列 DENY 前置拒绝 → 执行 → 列 MASK 后处理 → query_log 记录。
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
            List<ColumnPermissionEntity> columnRules = List.of();
            if (ctx != null && ctx.getUserId() != null) {
                List<RowPermissionEntity> rules =
                        permissionService.effectiveRowRules(ctx.getUserId(), datasourceId);
                if (!rules.isEmpty()) {
                    String rowFilter = permissionSqlCompiler.compileRules(rules, ctx.getUserId());
                    if (rowFilter != null && !rowFilter.isBlank()) {
                        finalSql = rowFilterInjector.inject(finalSql, rowFilter);
                    }
                }
                columnRules = permissionService.effectiveColumnRules(ctx.getUserId(), datasourceId);
                List<String> denied = columnRules.stream()
                        .filter(r -> "DENY".equalsIgnoreCase(r.getAction()))
                        .map(ColumnPermissionEntity::getColumnName)
                        .filter(name -> name != null && !name.isBlank())
                        .toList();
                SqlColumnGuard.assertNoDeniedColumn(finalSql, denied);
            }
            TargetQueryExecutor.QueryResult result =
                    targetQueryExecutor.execute(datasourceId, finalSql, params, fetchLimit);
            rowCount = result.getRowCount();
            if (!columnRules.isEmpty()) {
                applyColumnPermissions(columnRules, result, finalSql);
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
                        rowCount, System.currentTimeMillis() - start, status, errorMsg,
                        ctx.getPlanJson());
            }
        }
    }

    /** 列 MASK / DENY 后处理；按源列名匹配，防 AS 别名绕过 */
    private void applyColumnPermissions(List<ColumnPermissionEntity> rules,
                                        TargetQueryExecutor.QueryResult result, String sql) {
        Map<String, List<String>> aliasMap = sourceColumnAlias(sql);
        List<List<String>> selectSources = selectColumnSources(sql);
        List<ColumnPermissionEntity> denyRules = rules.stream()
                .filter(r -> "DENY".equalsIgnoreCase(r.getAction())).toList();
        List<ColumnPermissionEntity> maskRules = rules.stream()
                .filter(r -> !"DENY".equalsIgnoreCase(r.getAction())).toList();
        if (!denyRules.isEmpty()) {
            removeDeniedColumns(result, denyRules, aliasMap);
        }
        if (!maskRules.isEmpty() && !result.getColumns().isEmpty()) {
            for (ColumnPermissionEntity rule : maskRules) {
                for (int i = 0; i < result.getColumns().size(); i++) {
                    String column = result.getColumns().get(i);
                    boolean matched = columnMatches(rule.getColumnName(), column, aliasMap)
                            || (i < selectSources.size() && selectSources.get(i).stream()
                            .anyMatch(source -> normalizeIdent(rule.getColumnName())
                                    .equalsIgnoreCase(normalizeIdent(source))));
                    if (!matched) {
                        continue;
                    }
                    for (Map<String, Object> row : result.getRows()) {
                        Object value = row.get(column);
                        if (value != null) {
                            row.put(column, maskValue(value));
                        }
                    }
                }
            }
        }
    }

    /** 规则列名匹配：输出列名相等，或该输出列的源列名相等（SELECT col AS alias 场景） */
    private static boolean columnMatches(String ruleColumn, String outputColumn,
                                         Map<String, List<String>> aliasMap) {
        String rule = normalizeIdent(ruleColumn);
        String output = normalizeIdent(outputColumn);
        if (rule == null || output == null) {
            return false;
        }
        if (rule.equalsIgnoreCase(output)) {
            return true;
        }
        List<String> sources = aliasMap.get(outputColumn);
        return sources != null && sources.stream()
                .anyMatch(source -> rule.equalsIgnoreCase(normalizeIdent(source)));
    }

    private static String normalizeIdent(String value) {
        if (value == null) {
            return null;
        }
        return value.replace("\"", "").replace("`", "").replace("[", "").replace("]", "").trim();
    }

    /** 顶层 SELECT 表达式引用列 → 输出别名映射（聚合/函数内列同样纳入，防聚合绕过列掩码） */
    private static Map<String, List<String>> sourceColumnAlias(String sql) {
        Map<String, List<String>> map = new HashMap<>();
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
                if (expr == null || alias == null || alias.isBlank()) {
                    continue;
                }
                List<String> columns = new ArrayList<>();
                expr.accept(new ExpressionVisitorAdapter() {
                    @Override
                    public void visit(Column column) {
                        columns.add(column.getColumnName());
                    }
                });
                if (!columns.isEmpty()) {
                    map.put(alias, columns);
                }
            }
        } catch (Exception ignored) {
            return map;
        }
        return map;
    }

    /** 按 SELECT 顺序返回每个输出列引用的源列（聚合/函数/表达式均可识别） */
    private static List<List<String>> selectColumnSources(String sql) {
        List<List<String>> result = new ArrayList<>();
        if (sql == null || sql.isBlank()) {
            return result;
        }
        try {
            if (!(CCJSqlParserUtil.parse(sql) instanceof Select select)
                    || !(select instanceof PlainSelect plain)) {
                return result;
            }
            for (SelectItem<?> item : plain.getSelectItems()) {
                Expression expr = item.getExpression();
                if (expr == null) {
                    result.add(List.of());
                    continue;
                }
                List<String> columns = new ArrayList<>();
                expr.accept(new ExpressionVisitorAdapter() {
                    @Override
                    public void visit(Column column) {
                        columns.add(column.getColumnName());
                    }
                });
                result.add(columns);
            }
        } catch (Exception ignored) {
            return result;
        }
        return result;
    }

    private void removeDeniedColumns(TargetQueryExecutor.QueryResult result,
                                     List<ColumnPermissionEntity> denyRules,
                                     Map<String, List<String>> aliasMap) {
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

    /** 数值/布尔保持原类型，避免把金额、计数变成字符串破坏前端排序与图表。 */
    private static Object maskValue(Object value) {
        if (value instanceof Integer || value instanceof Long || value instanceof Short) {
            return 0;
        }
        if (value instanceof BigDecimal || value instanceof Double || value instanceof Float) {
            return BigDecimal.ZERO;
        }
        if (value instanceof Boolean) {
            return false;
        }
        String text = String.valueOf(value);
        if (text.length() <= 2) {
            return "***";
        }
        return text.charAt(0) + "****" + text.charAt(text.length() - 1);
    }
}
