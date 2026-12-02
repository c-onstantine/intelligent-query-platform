package com.iqp.semantic.support;

/**
 * 维度类型：普通分类维度 / 时间维度。
 *
 * <p>作为 dim 请求体中 dimType 字段的唯一取值来源。
 */
public enum DimType {
    CATEGORICAL,
    TIME;

    /** 解析维度类型（忽略大小写与首尾空白），非法返回 null。 */
    public static DimType parse(String type) {
        if (type == null || type.isBlank()) {
            return null;
        }
        String normalized = type.trim();
        for (DimType t : values()) {
            if (t.name().equalsIgnoreCase(normalized)) {
                return t;
            }
        }
        return null;
    }

    public static boolean isValid(String type) {
        return parse(type) != null;
    }
}
