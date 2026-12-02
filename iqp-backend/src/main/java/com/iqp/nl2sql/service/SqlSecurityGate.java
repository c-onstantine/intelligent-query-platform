package com.iqp.nl2sql.service;

import com.iqp.common.exception.BizException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.Statements;
import net.sf.jsqlparser.statement.select.*;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * SQL 安全网关：AST 级只读白名单校验（NL2SQL 通道出口）。
 * - 仅允许单条 SELECT（含 UNION / 子查询 / WITH）
 * - 禁止 SELECT INTO / 写操作 / DDL / 危险函数 / VALUES
 * - 表名白名单：FROM/JOIN/子查询里的表必须在已授权集合内（数据范围硬边界）
 * - 输出规范化 SQL（剥离注释）
 */
@Service
public class SqlSecurityGate {

    private static final Pattern FORBIDDEN_FUNCTION = Pattern.compile(
            "(?i)\\b(pg_sleep|pg_read_file|pg_read_binary_file|pg_ls_dir|dblink|lo_import|lo_export"
                    + "|pg_catalog\\.pg_(read_file|ls_dir)|copy_to_program)\\s*\\(");

    public String sanitize(String sql, Set<String> allowedTables) {
        if (sql == null || sql.isBlank()) {
            throw new BizException("SQL 为空");
        }
        Statements statements;
        try {
            statements = CCJSqlParserUtil.parseStatements(sql);
        } catch (Exception e) {
            throw new BizException("SQL 解析失败: " + e.getMessage());
        }
        List<Statement> list = statements.getStatements();
        if (list.size() != 1) {
            throw new BizException("仅允许单条 SQL 语句");
        }
        Statement stmt = list.get(0);
        if (!(stmt instanceof Select)) {
            throw new BizException("仅允许 SELECT 查询");
        }
        validateSelect(stmt, allowedTables);
        String normalized = stmt.toString();
        if (FORBIDDEN_FUNCTION.matcher(normalized).find()) {
            throw new BizException("SQL 包含不允许的函数");
        }
        return normalized;
    }

    /** 递归校验 Select 结构（JSqlParser 4.9：PlainSelect/ParenthesedSelect 等均直接继承 Select） */
    private void validateSelect(Object node, Set<String> allowedTables) {
        if (node instanceof Values) {
            throw new BizException("不允许 VALUES 查询");
        }
        if (node instanceof WithItem withItem) {
            if (withItem.getWithItemsList() != null) {
                withItem.getWithItemsList().forEach(w -> validateSelect(w, allowedTables));
            }
            if (withItem.getSelect() == null) {
                throw new BizException("CTE 仅允许 SELECT 查询");
            }
            validateSelect(withItem.getSelect(), allowedTables);
            return;
        }
        if (node instanceof PlainSelect plain) {
            validatePlain(plain, allowedTables);
            return;
        }
        if (node instanceof SetOperationList setOp) {
            setOp.getSelects().forEach(s -> validateSelect(s, allowedTables));
            return;
        }
        if (node instanceof ParenthesedSelect paren) {
            if (paren.getWithItemsList() != null) {
                paren.getWithItemsList().forEach(w -> validateSelect(w, allowedTables));
            }
            if (paren.getSelect() != null) {
                validateSelect(paren.getSelect(), allowedTables);
            } else if (paren.getValues() != null) {
                throw new BizException("不允许 VALUES 查询");
            }
            return;
        }
        if (node instanceof LateralSubSelect lateral) {
            validateSelect(lateral.getSelect(), allowedTables);
            return;
        }
        if (node instanceof Select select) {
            if (select.getWithItemsList() != null) {
                select.getWithItemsList().forEach(w -> validateSelect(w, allowedTables));
            }
            return;
        }
        throw new BizException("不允许的 SQL 结构: " + node.getClass().getSimpleName());
    }

    private void validatePlain(PlainSelect plain, Set<String> allowedTables) {
        if (plain.getIntoTables() != null && !plain.getIntoTables().isEmpty()) {
            throw new BizException("不允许 SELECT INTO");
        }
        if (plain.getWithItemsList() != null) {
            plain.getWithItemsList().forEach(w -> validateSelect(w, allowedTables));
        }
        validateFrom(plain.getFromItem(), allowedTables);
        validateJoins(plain.getJoins(), allowedTables);
        validateExpression(plain.getWhere(), allowedTables);
        if (plain.getGroupBy() != null) {
            validateGroupBy(plain.getGroupBy(), allowedTables);
        }
        validateExpression(plain.getHaving(), allowedTables);
        if (plain.getOrderByElements() != null) {
            for (OrderByElement ob : plain.getOrderByElements()) {
                validateExpression(ob, allowedTables);
            }
        }
        if (plain.getSelectItems() != null) {
            for (SelectItem<?> item : plain.getSelectItems()) {
                validateExpression(item.getExpression(), allowedTables);
            }
        }
    }

    /** GROUP BY 元素（4.9：GroupByElement，含普通表达式与 grouping sets） */
    private void validateGroupBy(GroupByElement groupBy, Set<String> allowedTables) {
        if (groupBy.getGroupByExpressionList() != null) {
            validateExpression(groupBy.getGroupByExpressionList(), allowedTables);
        }
        if (groupBy.getGroupingSets() != null) {
            groupBy.getGroupingSets().forEach(g -> validateExpression(g, allowedTables));
        }
    }

    private void validateFrom(Object from, Set<String> allowedTables) {
        if (from == null) {
            return;
        }
        if (from instanceof ParenthesedSelect p) {
            validateSelect(p, allowedTables);
        } else if (from instanceof LateralSubSelect l) {
            validateSelect(l, allowedTables);
        } else if (from instanceof Table t) {
            validateTableName(t.getName(), allowedTables);
        } else if (from instanceof Values) {
            throw new BizException("不允许 FROM VALUES");
        }
    }

    private void validateJoins(List<Join> joins, Set<String> allowedTables) {
        if (joins == null) {
            return;
        }
        for (Join join : joins) {
            if (join.getRightItem() instanceof Table t) {
                validateTableName(t.getName(), allowedTables);
            } else {
                validateFrom(join.getRightItem(), allowedTables);
            }
            validateExpression(join.getOnExpression(), allowedTables);
            validateExpression(join.getUsingColumns(), allowedTables);
        }
    }

    /** 表名白名单：仅允许已授权（chat_enabled）的表；匹配 schema.table 与裸表名两形态 */
    private void validateTableName(String name, Set<String> allowedTables) {
        if (name == null) {
            return;
        }
        String normalized = name.replace("\"", "").toLowerCase();
        if (!allowedTables.contains(normalized)) {
            throw new BizException("不允许访问未授权表: " + name);
        }
    }

    /** 递归校验表达式中的子查询与危险结构 */
    private void validateExpression(Object expr, Set<String> allowedTables) {
        if (expr == null) {
            return;
        }
        if (expr instanceof ParenthesedSelect p) {
            validateSelect(p, allowedTables);
            return;
        }
        if (expr instanceof Select s) {
            validateSelect(s, allowedTables);
            return;
        }
        if (expr instanceof Expression e) {
            e.accept(new ExpressionValidationVisitor());
        }
    }

    /** 表达式遍历器：拒绝任何写操作/DDL 子结构 */
    private static class ExpressionValidationVisitor extends net.sf.jsqlparser.expression.ExpressionVisitorAdapter {
        @Override
        public void visit(net.sf.jsqlparser.expression.Function function) {
            String name = function.getName() == null ? "" : function.getName().toLowerCase();
            if (name.equals("pg_sleep") || name.equals("dblink")
                    || name.equals("pg_read_file") || name.equals("lo_import") || name.equals("lo_export")) {
                throw new BizException("不允许的函数: " + function.getName());
            }
            super.visit(function);
        }
    }
}
