package com.iqp.nl2sql.service;

import com.iqp.common.exception.BizException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Table;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.Statements;
import net.sf.jsqlparser.statement.select.*;
import org.springframework.stereotype.Service;

import java.util.HashSet;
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

    private static final Set<String> FORBIDDEN_FUNCTIONS = Set.of(
            "pg_sleep", "pg_sleep_for", "pg_sleep_until", "pg_read_file", "pg_read_binary_file",
            "pg_ls_dir", "pg_stat_file", "pg_terminate_backend", "pg_cancel_backend", "pg_export_snapshot",
            "pg_advisory_lock", "dblink", "dblink_connect", "lo_import", "lo_export", "lo_create", "lo_unlink",
            "set_config", "query_to_xml", "copy_to_program", "generate_series", "generate_subscripts");

    private static final Pattern FORBIDDEN_FUNCTION = Pattern.compile(
            "(?i)\\b(" + String.join("|", FORBIDDEN_FUNCTIONS) + ")\\s*\\(");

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
            Set<String> scope = new HashSet<>(allowedTables);
            if (setOp.getWithItemsList() != null) {
                for (WithItem withItem : setOp.getWithItemsList()) {
                    if (withItem.getAlias() != null && withItem.getAlias().getName() != null) {
                        scope.add(withItem.getAlias().getName().replace("\"", "").toLowerCase());
                    }
                }
                setOp.getWithItemsList().forEach(w -> validateSelect(w, scope));
            }
            setOp.getSelects().forEach(s -> validateSelect(s, scope));
            if (setOp.getOrderByElements() != null) {
                for (OrderByElement ob : setOp.getOrderByElements()) {
                    validateExpression(ob.getExpression(), scope);
                }
            }
            if (setOp.getLimit() != null) {
                validateExpression(setOp.getLimit().getRowCount(), scope);
                validateExpression(setOp.getLimit().getOffset(), scope);
            }
            if (setOp.getOffset() != null) {
                validateExpression(setOp.getOffset().getOffset(), scope);
            }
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
            throw new BizException("不允许的查询结构: " + select.getClass().getSimpleName());
        }
        throw new BizException("不允许的 SQL 结构: " + node.getClass().getSimpleName());
    }

    private void validatePlain(PlainSelect plain, Set<String> allowedTables) {
        if (plain.getIntoTables() != null && !plain.getIntoTables().isEmpty()) {
            throw new BizException("不允许 SELECT INTO");
        }
        if (plain.getIntoTempTable() != null) {
            throw new BizException("不允许 SELECT INTO TEMP");
        }
        if (plain.getForUpdateTable() != null) {
            throw new BizException("不允许 FOR UPDATE 加锁查询");
        }
        Set<String> scope = new HashSet<>(allowedTables);
        if (plain.getWithItemsList() != null) {
            for (WithItem withItem : plain.getWithItemsList()) {
                if (withItem.getAlias() != null && withItem.getAlias().getName() != null) {
                    scope.add(withItem.getAlias().getName().replace("\"", "").toLowerCase());
                }
            }
            plain.getWithItemsList().forEach(w -> validateSelect(w, scope));
        }
        validateFrom(plain.getFromItem(), scope);
        validateJoins(plain.getJoins(), scope);
        validateExpression(plain.getWhere(), scope);
        if (plain.getGroupBy() != null) {
            validateGroupBy(plain.getGroupBy(), scope);
        }
        validateExpression(plain.getHaving(), scope);
        if (plain.getOrderByElements() != null) {
            for (OrderByElement ob : plain.getOrderByElements()) {
                validateExpression(ob.getExpression(), scope);
            }
        }
        if (plain.getSelectItems() != null) {
            for (SelectItem<?> item : plain.getSelectItems()) {
                validateExpression(item.getExpression(), scope);
            }
        }
        if (plain.getDistinct() != null && plain.getDistinct().getOnSelectItems() != null) {
            for (SelectItem<?> item : plain.getDistinct().getOnSelectItems()) {
                validateExpression(item.getExpression(), scope);
            }
        }
        if (plain.getLimit() != null) {
            validateExpression(plain.getLimit().getRowCount(), scope);
            validateExpression(plain.getLimit().getOffset(), scope);
        }
        if (plain.getOffset() != null) {
            validateExpression(plain.getOffset().getOffset(), scope);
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
        } else {
            throw new BizException("不允许的 FROM 结构: " + from.getClass().getSimpleName());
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
        if (expr instanceof List<?> list) {
            list.forEach(item -> validateExpression(item, allowedTables));
            return;
        }
        if (expr instanceof Expression e) {
            e.accept(new ExpressionValidationVisitor(allowedTables));
        }
    }

    /** 表达式遍历器：拒绝任何写操作/DDL 子结构；嵌套子查询仍走表白名单校验 */
    private class ExpressionValidationVisitor extends net.sf.jsqlparser.expression.ExpressionVisitorAdapter {

        private final Set<String> allowedTables;

        ExpressionValidationVisitor(Set<String> allowedTables) {
            this.allowedTables = allowedTables;
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.Function function) {
            String name = function.getName() == null ? "" : function.getName().toLowerCase()
                    .replace("\"", "").replace("`", "");
            int dot = name.lastIndexOf('.');
            if (dot >= 0) {
                name = name.substring(dot + 1);
            }
            if (FORBIDDEN_FUNCTIONS.contains(name)) {
                throw new BizException("不允许的函数: " + function.getName());
            }
            super.visit(function);
        }

        @Override
        public void visit(ParenthesedSelect select) {
            validateSelect(select, allowedTables);
        }

        @Override
        public void visit(Select select) {
            validateSelect(select, allowedTables);
        }

        @Override
        public void visit(net.sf.jsqlparser.expression.operators.relational.ExistsExpression exists) {
            validateExpression(exists.getRightExpression(), allowedTables);
        }
    }
}
