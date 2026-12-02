package com.iqp.security.service;

import com.iqp.common.exception.BizException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.Join;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SelectItem;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 列 DENY 前置守卫：SQL 中出现被拒绝列时直接拒绝，避免“执行后剔除”造成侧信道。 */
final class SqlColumnGuard {

    private SqlColumnGuard() {
    }

    static void assertNoDeniedColumn(String sql, List<String> deniedColumns) {
        if (sql == null || sql.isBlank() || deniedColumns == null || deniedColumns.isEmpty()) {
            return;
        }
        Set<String> denied = new HashSet<>();
        for (String column : deniedColumns) {
            if (column != null && !column.isBlank()) {
                denied.add(normalize(column));
            }
        }
        if (denied.isEmpty()) {
            return;
        }
        Set<String> used = new HashSet<>();
        try {
            Statement stmt = CCJSqlParserUtil.parse(sql);
            if (!(stmt instanceof Select select)) {
                throw new BizException(403, "列权限校验失败，仅支持 SELECT");
            }
            scanSelect(select, used);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(403, "列权限校验失败，已拒绝执行");
        }
        for (String column : used) {
            if (denied.contains(column)) {
                throw new BizException(403, "查询包含无权访问的列: " + column);
            }
        }
    }

    private static void scanSelect(Select select, Set<String> used) {
        if (select instanceof PlainSelect plain) {
            for (SelectItem<?> item : plain.getSelectItems()) {
                scanExpression(item.getExpression(), used);
            }
            scanExpression(plain.getWhere(), used);
            scanExpression(plain.getHaving(), used);
            if (plain.getJoins() != null) {
                for (Join join : plain.getJoins()) {
                    scanExpression(join.getOnExpression(), used);
                    if (join.getRightItem() instanceof net.sf.jsqlparser.statement.select.ParenthesedSelect paren) {
                        scanSelect(paren.getSelect(), used);
                    }
                }
            }
            if (plain.getFromItem() instanceof net.sf.jsqlparser.statement.select.ParenthesedSelect paren) {
                scanSelect(paren.getSelect(), used);
            }
        } else if (select instanceof net.sf.jsqlparser.statement.select.SetOperationList setOp) {
            if (setOp.getSelects() != null) {
                for (Select branch : setOp.getSelects()) {
                    scanSelect(branch, used);
                }
            }
        } else if (select instanceof net.sf.jsqlparser.statement.select.ParenthesedSelect paren) {
            scanSelect(paren.getSelect(), used);
        }
    }

    private static void scanExpression(Expression expression, Set<String> used) {
        if (expression == null) {
            return;
        }
        expression.accept(new ExpressionVisitorAdapter() {
            @Override
            public void visit(Column column) {
                if (column.getColumnName() != null) {
                    used.add(normalize(column.getColumnName()));
                }
                super.visit(column);
            }

            @Override
            public void visit(net.sf.jsqlparser.statement.select.ParenthesedSelect select) {
                scanSelect(select, used);
            }

            @Override
            public void visit(Select select) {
                scanSelect(select, used);
            }
        });
    }

    private static String normalize(String name) {
        String value = name.trim();
        if (value.length() >= 2
                && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("`") && value.endsWith("`")))) {
            value = value.substring(1, value.length() - 1);
        }
        return value.toLowerCase();
    }
}
