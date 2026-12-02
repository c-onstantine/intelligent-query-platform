package com.iqp.security.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iqp.common.exception.BizException;
import com.iqp.common.sql.SqlLiterals;
import lombok.RequiredArgsConstructor;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.iqp.security.entity.RowPermissionEntity;
/**
 * 行权限树形条件编译器：filter_tree JSON → SQL WHERE 片段。
 * 防注入：字段名白名单（SqlLiterals.isIdentifier）、字面量转义（单引号翻倍 + 拒反斜杠/控制字符）。
 * 系统变量：${user.id/username/nickname/email/department}，属性白名单防越权（如 ${user.password} 拒绝）。
 * 子查询：IN_QUERY/NOT_IN_QUERY 的 value 为单列 SELECT，JSqlParser AST 只读校验后规范化输出。
 * 编译后的条件为常量字面量（无参数占位符），可直接 AST 注入既有参数化 SQL。
 */
@Service
@RequiredArgsConstructor
public class PermissionSqlCompiler {

    private static final Pattern SYSTEM_VAR = Pattern.compile("\\$\\{user\\.([a-zA-Z_][a-zA-Z0-9_]*)}");
    private static final Map<String, String> USER_ATTR_COLUMNS = Map.of(
            "id", "id",
            "username", "username",
            "nickname", "nickname",
            "email", "email",
            "department", "department");

    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbcTemplate;

    /** 编译单条规则：返回带外层括号的 WHERE 片段 */
    public String compile(String filterTreeJson, Long userId) {
        JsonNode root;
        try {
            root = objectMapper.readTree(filterTreeJson == null ? "" : filterTreeJson);
        } catch (Exception e) {
            throw new BizException("行权限条件不是合法 JSON: " + e.getMessage());
        }
        String compiled = compileNode(root, userId);
        if (compiled == null || compiled.isBlank()) {
            throw new BizException("行权限条件为空");
        }
        return "(" + compiled + ")";
    }

    /** 多条规则合并为 (rule1) AND (rule2) AND ... */
    public String compileRules(List<RowPermissionEntity> rules, Long userId) {
        if (rules == null || rules.isEmpty()) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (RowPermissionEntity rule : rules) {
            parts.add(compile(rule.getFilterTree(), userId));
        }
        return String.join(" AND ", parts);
    }

    private String compileNode(JsonNode node, Long userId) {
        String type = node.path("type").asText("condition");
        if ("group".equals(type)) {
            JsonNode children = node.path("children");
            if (!children.isArray() || children.isEmpty()) {
                throw new BizException("条件组至少包含一个子条件");
            }
            String logic = "OR".equalsIgnoreCase(node.path("logic").asText("AND")) ? " OR " : " AND ";
            List<String> parts = new ArrayList<>();
            for (JsonNode child : children) {
                String compiled = compileNode(child, userId);
                if (compiled != null && !compiled.isBlank()) {
                    parts.add(compiled);
                }
            }
            if (parts.isEmpty()) {
                throw new BizException("条件组内无有效条件");
            }
            return "(" + String.join(logic, parts) + ")";
        }
        return compileCondition(node, userId);
    }

    private String compileCondition(JsonNode node, Long userId) {
        String field = node.path("field").asText("");
        if (!SqlLiterals.isIdentifier(field)) {
            throw new BizException("行权限字段名非法: " + field);
        }
        String op = node.path("op").asText("").trim().toUpperCase();
        return switch (op) {
            case "IS NULL" -> field + " IS NULL";
            case "IS NOT NULL" -> field + " IS NOT NULL";
            case "IN_QUERY", "NOT_IN_QUERY" -> {
                String sql = node.path("value").asText("");
                if (sql == null || sql.isBlank()) {
                    throw new BizException("子查询条件值不能为空: " + field);
                }
                String resolved = resolveVarsLiteral(sql.trim(), userId);
                String sqlOp = "IN_QUERY".equals(op) ? "IN" : "NOT IN";
                yield field + " " + sqlOp + " " + validatedSubquery(resolved);
            }
            case "IN", "NOT IN" -> {
                JsonNode value = node.path("value");
                if (!value.isArray() || value.isEmpty()) {
                    throw new BizException("IN/NOT IN 条件必须提供非空值数组: " + field);
                }
                List<String> literals = new ArrayList<>();
                value.forEach(v -> literals.add(literal(SqlLiterals.escape(resolveVarsRaw(v.asText(), userId)))));
                yield field + " " + op + " (" + String.join(", ", literals) + ")";
            }
            case "LIKE", "NOT LIKE" -> field + " " + op + " " + quote(SqlLiterals.escape(resolveVarsRaw(node.path("value").asText(), userId)));
            case "=", "!=", "<>", ">", "<", ">=", "<=" ->
                    field + " " + op + " " + literal(SqlLiterals.escape(resolveVarsRaw(node.path("value").asText(), userId)));
            default -> throw new BizException("行权限操作符非法: " + op);
        };
    }

    /** 单列只读子查询校验：仅 PlainSelect、无 WITH、无 INTO、单 select item；输出 AST 规范化结果 */
    private String validatedSubquery(String sql) {
        Statement stmt;
        try {
            stmt = CCJSqlParserUtil.parse(sql);
        } catch (Exception e) {
            throw new BizException("行权限子查询解析失败: " + e.getMessage());
        }
        if (!(stmt instanceof Select select)) {
            throw new BizException("行权限子查询必须是 SELECT 语句");
        }
        if (select.getWithItemsList() != null && !select.getWithItemsList().isEmpty()) {
            throw new BizException("行权限子查询不允许 WITH");
        }
        if (!(select instanceof PlainSelect plain)) {
            throw new BizException("行权限子查询必须是简单 SELECT");
        }
        if (plain.getIntoTables() != null && !plain.getIntoTables().isEmpty()) {
            throw new BizException("行权限子查询不允许 SELECT INTO");
        }
        if (plain.getSelectItems() == null || plain.getSelectItems().size() != 1) {
            throw new BizException("行权限子查询必须且仅返回一列");
        }
        return "(" + plain.toString() + ")";
    }

    /** 普通条件值中的系统变量：替换为原始值（后续统一 SqlLiterals.escape 转义） */
    private String resolveVarsRaw(String text, Long userId) {
        if (text == null || !text.contains("${user.")) {
            return text;
        }
        Matcher matcher = SYSTEM_VAR.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(sb, Matcher.quoteReplacement(userAttrRaw(matcher.group(1), userId)));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    /** 子查询中的系统变量：替换为安全字面量（数字裸值 / 字符串转义加引号），防止运行时数据破坏 SQL 结构 */
    private String resolveVarsLiteral(String sql, Long userId) {
        if (!sql.contains("${user.")) {
            return sql;
        }
        Matcher matcher = SYSTEM_VAR.matcher(sql);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String attr = matcher.group(1);
            Object value = userAttrValue(attr, userId);
            String replacement;
            if (value instanceof Number number) {
                replacement = String.valueOf(number);
            } else {
                replacement = quote(SqlLiterals.escape(String.valueOf(value)));
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private String userAttrRaw(String attr, Long userId) {
        Object value = userAttrValue(attr, userId);
        return value == null ? null : String.valueOf(value);
    }

    /** 属性白名单查询：未知属性直接拒绝（fail-closed） */
    private Object userAttrValue(String attr, Long userId) {
        String column = USER_ATTR_COLUMNS.get(attr);
        if (column == null) {
            throw new BizException("行权限系统变量不支持: ${user." + attr + "}");
        }
        if (userId == null) {
            throw new BizException("行权限系统变量需要登录用户上下文");
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT " + column + " FROM sys_user WHERE id = ? AND deleted = 0", userId);
        if (rows.isEmpty()) {
            throw new BizException("行权限系统变量：用户不存在");
        }
        Object value = rows.get(0).get(column);
        if (value == null) {
            throw new BizException("行权限系统变量 ${user." + attr + "} 对应属性为空，请先完善用户信息");
        }
        return value;
    }

    /** 数值不加引号（避免类型转换歧义），其余按字符串字面量 */
    private static String literal(String escaped) {
        return escaped.matches("-?\\d+(\\.\\d+)?") ? escaped : quote(escaped);
    }

    

    private static String quote(String literal) {
        return "'" + literal + "'";
    }
}
