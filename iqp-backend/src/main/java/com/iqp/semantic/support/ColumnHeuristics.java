package com.iqp.semantic.support;

/**
 * 列角色与聚合函数的启发式推断。
 *
 * <p>只在两个场景作为默认值使用：同步表结构时给字段打初始角色、从表生成语义模型时给度量填初始聚合。
 * 推断只是粗筛，业务语义以人在「表结构」页配置的 roleType 为准，不会被这里的规则覆盖。
 *
 * <p>原则：判断不出来的聚合函数一律返回空串，交给使用者确认，避免生成 SUM(status) 这类无意义配置。
 * 角色与聚合名称统一取自 {@link ColumnRole}、{@link AggFunction}，不在本类重复定义字面量。
 */
public final class ColumnHeuristics {

    /** 数值类型但承载状态/枚举语义的列名（这些列是分组轴，不是被聚合的值） */
    private static final String[] CATEGORICAL_NAMES = {
            "status", "state", "type", "kind", "category", "flag", "code", "level", "grade",
            "gender", "sex", "enabled", "deleted", "valid", "active", "version", "mode",
            "stage", "step", "priority", "sort", "seq", "rank"
    };

    private static final String[] CATEGORICAL_SUFFIXES = {
            "_status", "_state", "_type", "_kind", "_code", "_level", "_grade", "_mode", "_flag"
    };

    private ColumnHeuristics() {
    }

    /**
     * 按列名 + 数据类型推断角色。
     *
     * @return {@link ColumnRole#ID}（名为 id）/ {@link ColumnRole#TIME}（日期时间类型）/
     *         {@link ColumnRole#MEASURE}（数值且非状态语义）/ {@link ColumnRole#DIMENSION}（其余）
     */
    public static String guessRole(String columnName, String dataType) {
        String name = lower(columnName);
        String type = lower(dataType);
        if (isTimeType(type)) {
            return ColumnRole.TIME.name();
        }
        if ("id".equals(name)) {
            return ColumnRole.ID.name();
        }
        if (isNumericType(type)) {
            return looksCategorical(name) ? ColumnRole.DIMENSION.name() : ColumnRole.MEASURE.name();
        }
        return ColumnRole.DIMENSION.name();
    }

    /**
     * 按列名推断默认聚合函数，仅在角色为 MEASURE 时有意义。
     *
     * @return {@link AggFunction} 名称；判断不出时返回空串，要求人工确认
     */
    public static String guessAgg(String columnName, String dataType) {
        if (!ColumnRole.MEASURE.name().equals(guessRole(columnName, dataType))) {
            return "";
        }
        String name = lower(columnName);
        if (name.startsWith("max_")) {
            return AggFunction.MAX.name();
        }
        if (name.startsWith("min_")) {
            return AggFunction.MIN.name();
        }
        if (name.startsWith("distinct_") || name.startsWith("unique_") || name.endsWith("_distinct")) {
            return AggFunction.COUNT_DISTINCT.name();
        }
        // 主键/外键/计数列：统计的是行数或实体个数，取 SUM 会得到无意义的求和
        // 注意不能用 contains("count")，否则 discount_price 这类列会被误判为计数列
        if ("id".equals(name) || name.endsWith("_id") || name.endsWith("_cnt") || "cnt".equals(name)
                || "count".equals(name) || name.startsWith("count_") || name.endsWith("_count")) {
            return AggFunction.COUNT.name();
        }
        // 率/占比/均价/评分类：求平均才有意义
        if (containsAny(name, "rate", "ratio", "percent", "pct", "avg", "average", "mean",
                "score", "price", "discount")) {
            return AggFunction.AVG.name();
        }
        // 金额/数量/时长类：求和
        if (containsAny(name, "amount", "amt", "gmv", "revenue", "turnover", "sales", "cost", "fee",
                "profit", "salary", "budget", "balance", "qty", "quantity", "num", "volume",
                "weight", "duration", "size", "hours", "days", "total", "sum")) {
            return AggFunction.SUM.name();
        }
        return "";
    }

    private static boolean looksCategorical(String name) {
        if (name.isEmpty()) {
            return false;
        }
        if (name.startsWith("is_") || name.startsWith("has_") || name.startsWith("can_")) {
            return true;
        }
        for (String suffix : CATEGORICAL_SUFFIXES) {
            if (name.endsWith(suffix)) {
                return true;
            }
        }
        for (String exact : CATEGORICAL_NAMES) {
            if (exact.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNumericType(String type) {
        if (type.isEmpty()) {
            return false;
        }
        return containsAny(type, "int", "numeric", "decimal", "float", "double", "money", "real", "serial", "number");
    }

    private static boolean isTimeType(String type) {
        return !type.isEmpty() && containsAny(type, "date", "time");
    }

    private static boolean containsAny(String text, String... keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase();
    }
}
