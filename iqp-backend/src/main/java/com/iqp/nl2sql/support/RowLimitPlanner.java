package com.iqp.nl2sql.support;

import net.sf.jsqlparser.expression.BinaryExpression;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.Parenthesis;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.Limit;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;
import net.sf.jsqlparser.statement.select.SetOperationList;

import java.util.Set;

/**
 * 明细查询行数上限：仅对无 GROUP BY、无聚合的明细 SQL 追加 LIMIT(limit+1)，
 * 多取一行用于判断是否截断；聚合查询保持原样，保证 COUNT/SUM 结果不被改变。
 */
public final class RowLimitPlanner {

    private static final Set<String> AGGREGATES = Set.of(
            "COUNT", "SUM", "AVG", "MIN", "MAX", "STDDEV", "STDDEV_POP", "STDDEV_SAMP",
            "VARIANCE", "VAR_POP", "VAR_SAMP", "STRING_AGG", "ARRAY_AGG", "GROUP_CONCAT");

    public record Plan(String sql, int fetchLimit) {
    }

    private RowLimitPlanner() {
    }

    public static Plan apply(String sql, int limit) {
        if (sql == null || limit <= 0) {
            return new Plan(sql, 0);
        }
        try {
            Statement statement = CCJSqlParserUtil.parse(sql);
            if (!(statement instanceof Select select) || !isDetailSelect(select)) {
                return new Plan(sql, 0);
            }
            if (select instanceof PlainSelect plain) {
                Limit existing = plain.getLimit();
                if (existing != null) {
                    if (!(existing.getRowCount() instanceof LongValue rowCount)) {
                        return new Plan(sql, 0);
                    }
                    if (rowCount.getValue() <= limit) {
                        return new Plan(sql, 0);
                    }
                }
                Limit cap = new Limit();
                cap.setRowCount(new LongValue((long) limit + 1));
                cap.setOffset(existing == null ? null : existing.getOffset());
                plain.setLimit(cap);
                return new Plan(plain.toString(), limit);
            }
            if (select instanceof SetOperationList setOp) {
                Limit existing = setOp.getLimit();
                if (existing != null) {
                    if (!(existing.getRowCount() instanceof LongValue rowCount)) {
                        return new Plan(sql, 0);
                    }
                    if (rowCount.getValue() <= limit) {
                        return new Plan(sql, 0);
                    }
                }
                // LIMIT 直接挂在 UNION 结果上，避免外层包一层导致行权限注入找不到原始列
                Limit cap = new Limit();
                cap.setRowCount(new LongValue((long) limit + 1));
                cap.setOffset(existing == null ? null : existing.getOffset());
                setOp.setLimit(cap);
                return new Plan(setOp.toString(), limit);
            }
            // 顶层括号子查询不做改写：行权限注入依赖原始列结构，交由硬上限兜底
            return new Plan(sql, 0);
        } catch (Exception e) {
            return new Plan(sql, 0);
        }
    }

    /** 明细查询：无 GROUP BY、无聚合；UNION 要求每一支都是明细 */
    private static boolean isDetailSelect(Select select) {
        if (select instanceof PlainSelect plain) {
            return plain.getGroupBy() == null && !hasAggregate(plain);
        }
        if (select instanceof SetOperationList setOp) {
            return setOp.getSelects().stream().allMatch(RowLimitPlanner::isDetailSelect);
        }
        if (select instanceof ParenthesedSelect paren) {
            return paren.getSelect() != null && isDetailSelect(paren.getSelect());
        }
        return false;
    }

    private static boolean hasAggregate(PlainSelect plain) {
        for (SelectItem<?> item : plain.getSelectItems()) {
            if (isAggregate(item.getExpression())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAggregate(Expression expression) {
        if (expression instanceof Function function) {
            return function.getName() != null
                    && AGGREGATES.contains(function.getName().toUpperCase());
        }
        if (expression instanceof BinaryExpression binary) {
            return isAggregate(binary.getLeftExpression()) || isAggregate(binary.getRightExpression());
        }
        if (expression instanceof Parenthesis parenthesis) {
            return isAggregate(parenthesis.getExpression());
        }
        return false;
    }
}
