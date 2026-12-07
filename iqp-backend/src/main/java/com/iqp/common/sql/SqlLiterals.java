package com.iqp.common.sql;

import com.iqp.common.exception.BizException;

import java.util.regex.Pattern;

/**
 * SQL 字面量与标识符安全工具（语义层、行权限、元数据校验共用）。
 * 标识符：白名单正则；字面量：拒反斜杠/控制字符 + 单引号翻倍。
 */
public final class SqlLiterals {

    public static final Pattern IDENTIFIER = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");

    private SqlLiterals() {
    }

    public static boolean isIdentifier(String name) {
        return name != null && IDENTIFIER.matcher(name).matches();
    }

    /** 裁剪首尾空白后校验；含控制字符（换行/制表/零宽等）一律视为非法 */
    public static boolean isValidIdentifier(String name) {
        if (name == null) return false;
        String trimmed = name.trim();
        if (trimmed.isEmpty()) return false;
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isISOControl(trimmed.charAt(i))) return false;
        }
        return IDENTIFIER.matcher(trimmed).matches();
    }

    /** 转义字符串字面量内容（不含外层引号）；非法字符直接拒绝，不做降级 */
    public static String escape(String value) {
        if (value == null) {
            throw new BizException("SQL 字面量不能为空");
        }
        if (value.indexOf('\\') >= 0 || value.chars().anyMatch(c -> c < 0x20)) {
            throw new BizException("SQL 字面量含非法字符: " + value);
        }
        return value.replace("'", "''");
    }
}