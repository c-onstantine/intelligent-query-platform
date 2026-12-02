package com.iqp.semantic.support;

import com.iqp.semantic.service.MetricQueryEngine;

/**
 * 度量聚合函数白名单（单一事实来源）。
 *
 * <p>新增聚合函数时只需在此登记，并补充 {@code MetricQueryEngine} 的 SQL 生成分支；
 * 校验逻辑统一走 {@link #isValid(String)} / {@link #parse(String)}，避免多处正则重复维护。
 */
public enum AggFunction {
    NONE,
    SUM,
    COUNT,
    COUNT_DISTINCT,
    AVG,
    MAX,
    MIN;

    /** 解析聚合函数名（忽略大小写与首尾空白），非法返回 null。 */
    public static AggFunction parse(String agg) {
        if (agg == null || agg.isBlank()) {
            return null;
        }
        String normalized = agg.trim();
        for (AggFunction fn : values()) {
            if (fn.name().equalsIgnoreCase(normalized)) {
                return fn;
            }
        }
        return null;
    }

    public static boolean isValid(String agg) {
        return parse(agg) != null;
    }
}
