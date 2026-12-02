package com.iqp.security.service;

import com.iqp.common.exception.BizException;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.operators.conditional.AndExpression;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.ParenthesedSelect;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SetOperationList;
import org.springframework.stereotype.Service;

/**
 * 行权限条件 AST 注入器：把编译好的行过滤片段 AND 进 SQL 最外层 WHERE。
 * 只注入最外层（不碰子查询/CTE，保证聚合基于完整数据后再过滤）。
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
        Expression cond;
        try {
            cond = CCJSqlParserUtil.parseCondExpression(rowFilterSql);
        } catch (Exception e) {
            throw new BizException("行权限条件解析失败: " + e.getMessage());
        }
        injectSelect(select, cond);
        return stmt.toString();
    }

    private void injectSelect(Select select, Expression cond) {
        // WITH CTE：CTE 定义不注入（聚合完整性），只注入主查询
        if (select instanceof PlainSelect plain) {
            injectPlain(plain, cond);
        } else if (select instanceof SetOperationList setOp) {
            // UNION：每个分支都注入（各分支独立过滤后合并）
            if (setOp.getSelects() == null || setOp.getSelects().isEmpty()) {
                throw new BizException("行权限注入失败，UNION 语句无分支");
            }
            for (Select branch : setOp.getSelects()) {
                injectSelect(branch, cond);
            }
        } else if (select instanceof ParenthesedSelect paren) {
            if (paren.getSelect() == null) {
                throw new BizException("行权限注入失败，不支持的查询结构");
            }
            injectSelect(paren.getSelect(), cond);
        } else {
            throw new BizException("行权限注入失败，不支持的查询结构: "
                    + select.getClass().getSimpleName());
        }
    }

    private void injectPlain(PlainSelect plain, Expression cond) {
        Expression where = plain.getWhere();
        if (where == null) {
            plain.setWhere(cond);
        } else {
            plain.setWhere(new AndExpression(where, cond));
        }
    }
}
