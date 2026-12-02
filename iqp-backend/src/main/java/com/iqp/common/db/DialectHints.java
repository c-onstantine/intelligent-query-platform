package com.iqp.common.db;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 数据库方言注册表：13+ 库方言要点（NL2SQL prompt 注入）+ 可连接协议判定。
 * 可连接 = 平台内置 JDBC 驱动可直接建连：MySQL 协议系（mysql-connector-j）与 PG 协议系（postgresql 驱动）。
 * 其余方言仅提供生成提示（驱动需自备，暂不开放建连）。
 */
public final class DialectHints {

    private DialectHints() {
    }

    /** MySQL 协议系：可用 mysql-connector-j 连接，标识符用反引号 */
    public static final Set<String> MYSQL_PROTOCOL = Set.of("MYSQL", "MARIADB", "TIDB", "OCEANBASE", "DORIS", "STARROCKS");

    /** PG 协议系：可用 postgresql 驱动连接，标识符用双引号 */
    public static final Set<String> PG_PROTOCOL = Set.of("POSTGRES", "GAUSSDB", "KINGBASE");

    /** 允许创建数据源的类型（必须有内置驱动可建连） */
    public static final Set<String> CONNECTABLE = concat();

    private static Set<String> concat() {
        Set<String> all = new java.util.HashSet<>(MYSQL_PROTOCOL);
        all.addAll(PG_PROTOCOL);
        return Set.copyOf(all);
    }

    private static final Map<String, String> HINTS = buildHints();

    private static Map<String, String> buildHints() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("MYSQL", "MySQL：标识符用反引号 `col`；分页 LIMIT n OFFSET m；日期格式化 DATE_FORMAT(t,'%Y-%m-%d')；字符串拼接 CONCAT()；当前时间 NOW()");
        m.put("MARIADB", "MariaDB：语法与 MySQL 一致（反引号、LIMIT n OFFSET m、DATE_FORMAT、CONCAT）");
        m.put("TIDB", "TiDB：MySQL 兼容语法（反引号、LIMIT n OFFSET m、DATE_FORMAT、CONCAT）");
        m.put("OCEANBASE", "OceanBase（MySQL 模式）：MySQL 兼容语法（反引号、LIMIT n OFFSET m、DATE_FORMAT、CONCAT）");
        m.put("DORIS", "Apache Doris：MySQL 协议，分页 LIMIT n；日期 DATE_FORMAT/FROM_UNIXTIME；聚合函数与 MySQL 一致");
        m.put("STARROCKS", "StarRocks：MySQL 协议，分页 LIMIT n；日期 DATE_FORMAT/FROM_UNIXTIME；聚合函数与 MySQL 一致");
        m.put("POSTGRES", "PostgreSQL：标识符用双引号 \"col\"；分页 LIMIT n OFFSET m；日期格式化 to_char(t,'YYYY-MM-DD')；字符串拼接 ||；模糊匹配 ILIKE；当前时间 now()");
        m.put("GAUSSDB", "GaussDB：PostgreSQL 兼容语法（双引号、LIMIT/OFFSET、to_char、||）");
        m.put("KINGBASE", "KingbaseES：PostgreSQL 兼容语法（双引号、LIMIT/OFFSET、to_char、||）");
        m.put("ORACLE", "Oracle：标识符用双引号；分页用 FETCH FIRST n ROWS ONLY（12c+）或 ROWNUM 子查询，禁用 LIMIT；日期格式化 TO_CHAR(t,'YYYY-MM-DD')；字符串拼接 ||；当前时间 SYSDATE");
        m.put("SQLSERVER", "SQL Server：分页用 OFFSET n ROWS FETCH NEXT m ROWS ONLY（须配 ORDER BY）或 TOP n，禁用 LIMIT；日期格式化 FORMAT(t,'yyyy-MM-dd') 或 CONVERT；字符串拼接 +；当前时间 GETDATE()");
        m.put("DM", "达梦 DM：Oracle 兼容语法为主（双引号、TO_CHAR、||、SYSDATE），同时兼容 LIMIT n OFFSET m 分页");
        m.put("CLICKHOUSE", "ClickHouse：分页 LIMIT n；日期函数 toDate()/toStartOfMonth()/formatDateTime()；字符串拼接 concat()；聚合与 MySQL 类似但无事务");
        m.put("HIVE", "Hive：标识符用反引号；分页 LIMIT n（无 OFFSET）；日期 from_unixtime()/date_add()/to_date()；仅支持等值 JOIN，无 UPDATE/DELETE");
        m.put("DB2", "DB2：分页 FETCH FIRST n ROWS ONLY，禁用 LIMIT；日期格式化 VARCHAR_FORMAT(t,'YYYY-MM-DD')；字符串拼接 ||；当前时间 CURRENT TIMESTAMP");
        m.put("SQLITE", "SQLite：分页 LIMIT n OFFSET m；日期函数 date(t)/strftime('%Y-%m-%d',t)；字符串拼接 ||");
        return Map.copyOf(m);
    }

    /** 全部已注册方言（提示可用） */
    public static Set<String> registeredDialects() {
        return HINTS.keySet();
    }

    public static boolean isConnectable(String dbType) {
        return dbType != null && CONNECTABLE.contains(dbType.toUpperCase());
    }

    /** 时间粒度截断表达式（day/week/month/quarter/year）。 */
    public static String dateTrunc(String dbType, String granularity, String expression) {
        String unit = granularity == null ? "day" : granularity.toLowerCase();
        if (MYSQL_PROTOCOL.contains(dbType == null ? "" : dbType.toUpperCase())) {
            return switch (unit) {
                case "week" -> "DATE_FORMAT(DATE_SUB(" + expression + ", INTERVAL WEEKDAY(" + expression + ") DAY), '%Y-%m-%d')";
                case "month" -> "DATE_FORMAT(" + expression + ", '%Y-%m-01')";
                case "quarter" -> "CONCAT(YEAR(" + expression + "), '-Q', QUARTER(" + expression + "))";
                case "year" -> "DATE_FORMAT(" + expression + ", '%Y-01-01')";
                default -> "DATE_FORMAT(" + expression + ", '%Y-%m-%d')";
            };
        }
        return "DATE_TRUNC('" + unit + "', " + expression + ")";
    }

    /** 标识符引用字符：MySQL 协议系反引号，其余双引号 */
    public static boolean useBackquote(String dbType) {
        return dbType != null && MYSQL_PROTOCOL.contains(dbType.toUpperCase());
    }

    /** JDBC URL 协议前缀 */
    public static String jdbcProtocol(String dbType) {
        return useBackquote(dbType) ? "jdbc:mysql://" : "jdbc:postgresql://";
    }

    /** 方言生成要点（未注册类型回退 PostgreSQL 提示） */
    public static String hint(String dbType) {
        if (dbType == null) {
            return HINTS.get("POSTGRES");
        }
        return HINTS.getOrDefault(dbType.toUpperCase(), HINTS.get("POSTGRES"));
    }
}
