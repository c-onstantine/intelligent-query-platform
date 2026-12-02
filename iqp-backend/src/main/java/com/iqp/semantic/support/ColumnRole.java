package com.iqp.semantic.support;

/**
 * 列角色：维度、度量、时间、标识（join key）。
 *
 * <p>作为 column_meta.role_type 的唯一取值来源，替代各处的字符串字面量。
 */
public enum ColumnRole {
    DIMENSION,
    MEASURE,
    TIME,
    ID;

    /** 解析角色名（忽略大小写与首尾空白），非法返回 null。 */
    public static ColumnRole parse(String role) {
        if (role == null || role.isBlank()) {
            return null;
        }
        String normalized = role.trim();
        for (ColumnRole r : values()) {
            if (r.name().equalsIgnoreCase(normalized)) {
                return r;
            }
        }
        return null;
    }
}
