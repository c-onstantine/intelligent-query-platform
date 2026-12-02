package com.iqp.security.service;

import com.iqp.common.exception.BizException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.ExpressionVisitorAdapter;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SetOperationList;
import org.springframework.stereotype.Service;

/**
 * 行权限条件 AST 注入器：把编译好的行过滤片段 AND 进 SQL 最外层 WHERE，
 * 并按主表别名重写未限定列（t0.department），避免 JOIN/子查询下裸列歧义。
 */
@Service
public class RowFilterInjector {

    public String inject(String sql, String rowFilterSql) {
        Statement stmt;
        try {
            stmt = CCJSqlParserUtil.parse(sql);
        } catch (Exception e) {
            throw new BizException("行权限注入失败，SQL 解析错误: " + e.getMessage());
        }
        if (!(stmt instanceof Select select)) {
            throw new BizException("行权限注入失败，仅支持 SELECT 语句");
        }
        injectSelect(select, rowFilterSql);
        return stmt.toString();
    }

    private void injectSelect(Select select, String rowFilterSql) {
        if (select instanceof PlainSelect plain) {
            injectPlain(plain, rowFilterSql);
        } else if (select instanceof SetOperationList setOp) {
            if (setOp.getSelects() == null || setOp.getSelects().isEmpty()) {
                throw new BizException("行权限注入失败，UNION 语句无分支");
            }
            for (Select branch : setOp.getSelects()) {
                injectSelect(branch, rowFilterSql);
            }
        } else if (select instanceof ParenthesedSelect paren) {
            if (paren.getSelect() == null) {
                throw new BizException("行权限注入失败，不支持的查询结构");
            }
            injectSelect(paren.getSelect(), rowFilterSql);
        } else {
            throw new BizException("行权限注入失败，不支持的查询结构: "
                    + select.getClass().getSimpleName());
        }
    }

    private void injectPlain(PlainSelect plain, String rowFilterSql) {
        String alias = mainAlias(plain);
        Expression cond;
        try {
            cond = CCJSqlParserUtil.parseCondExpression(rowFilterSql);
        } catch (Exception e) {
            throw new BizException("行权限条件解析失败: " + e.getMessage());
        }
        qualify(cond, alias);
        Expression where = plain.getWhere();
        if (where == null) {
            plain.setWhere(cond);
        } else {
            plain.setWhere(new AndExpression(where, cond));
        }
    }

    /** 主表别名：显式别名优先，否则表名；派生表/无别名 fail-closed。 */
    private static String mainAlias(PlainSelect plain) {
        if (plain.getFromItem() instanceof Table table) {
            if (table.getAlias() != null && table.getAlias().getName() != null
                    && !table.getAlias().getName().isBlank()) {
                return table.getAlias().getName();
            }
            if (table.getName() != null && !table.getName().isBlank()) {
                return table.getName();
            }
        }
        throw new BizException("行权限注入失败：主表缺少可定位的别名，已拒绝执行");
    }

    /** 只重写外层未限定列；子查询内部列保持原样（其表别名与主查询不同）。 */
    private static void qualify(Expression expression, String alias) {
        expression.accept(new ExpressionVisitorAdapter() {
            @Override
            public void visit(Column column) {
                if (column.getTable() == null && column.getColumnName() != null) {
                    column.setTable(new Table(alias));
                }
                super.visit(column);
            }

            @Override
            public void visit(ParenthesedSelect select) {
                // 不进入子查询，避免把子查询内部列错误地绑定到外层别名
            }

            @Override
            public void visit(Select select) {
                // no-op
            }
        });
    }
}
