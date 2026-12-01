package com.iqp.common.util;

/**
 * pgvector 字面量拼接：浮点数组 → "[v1,v2,...]"，供 ?::vector 参数使用。
 */
public final class PgVectorLiteral {

    private PgVectorLiteral() {
    }

    public static String of(float[] vector) {
        if (vector == null || vector.length == 0) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder(vector.length * 12 + 2).append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }
}