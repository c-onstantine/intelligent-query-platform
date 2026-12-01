package com.iqp.datasource;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.db.DialectHints;
import com.iqp.semantic.ColumnMetaEntity;
import com.iqp.semantic.TableMetaEntity;
import com.iqp.semantic.mapper.ColumnMetaMapper;
import com.iqp.semantic.mapper.TableMetaMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 元数据自动采集：通过 information_schema 拉取表/字段结构（PG/MySQL 通用），
 * 并读取表/字段注释回填业务名与描述（PG 走 pg_description，MySQL 走 *_comment）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MetadataSyncService {

    private final DataSourceMapper dataSourceMapper;
    private final DynamicDataSourceManager poolManager;
    private final TableMetaMapper tableMetaMapper;
    private final ColumnMetaMapper columnMetaMapper;

    @Transactional
    public int sync(Long datasourceId) {
        DataSourceEntity ds = dataSourceMapper.selectById(datasourceId);
        if (ds == null) {
            throw new IllegalArgumentException("数据源不存在");
        }
        Set<String> existingTables = new HashSet<>(
                tableMetaMapper.selectObjs(new LambdaQueryWrapper<TableMetaEntity>()
                                .select(TableMetaEntity::getTableName)
                                .eq(TableMetaEntity::getDatasourceId, datasourceId))
                        .stream().map(Object::toString).toList());
        if (!existingTables.isEmpty()) {
            log.debug("数据源 {} 已有 {} 张表", datasourceId, existingTables.size());
        }

        int count = 0;
        try (Connection conn = poolManager.get(datasourceId).getConnection()) {
            String catalog = conn.getCatalog();
            boolean isMysql = DialectHints.MYSQL_PROTOCOL.contains(ds.getDbType() == null ? "" : ds.getDbType().toUpperCase());
            // MySQL 取 column_comment / table_comment；PG 走 col_description / obj_description 读原生 COMMENT
            String columnSql = isMysql
                    ? "SELECT c.table_schema, c.table_name, c.column_name, c.data_type, " +
                    "c.column_comment, t.table_comment " +
                    "FROM information_schema.columns c " +
                    "JOIN information_schema.tables t ON t.table_schema = c.table_schema AND t.table_name = c.table_name " +
                    "WHERE c.table_schema = ? ORDER BY c.table_name, c.ordinal_position"
                    : "SELECT c.table_schema, c.table_name, c.column_name, c.data_type, " +
                    "col_description(pc.oid, a.attnum) AS column_comment, " +
                    "obj_description(pc.oid, 'pg_class') AS table_comment " +
                    "FROM information_schema.columns c " +
                    "JOIN pg_namespace n ON n.nspname = c.table_schema " +
                    "JOIN pg_class pc ON pc.relname = c.table_name AND pc.relnamespace = n.oid " +
                    "LEFT JOIN pg_attribute a ON a.attrelid = pc.oid AND a.attname = c.column_name AND a.attnum > 0 " +
                    "WHERE c.table_catalog = ? " +
                    "AND c.table_schema NOT IN ('pg_catalog', 'information_schema') ORDER BY c.table_name, c.ordinal_position";

            Set<String> syncedTables = new HashSet<>();
            Set<String> syncedTableNames = new HashSet<>();
            try (PreparedStatement ps = conn.prepareStatement(columnSql)) {
                ps.setString(1, catalog);
                ResultSet rs = ps.executeQuery();
                while (rs.next()) {
                    String tableName = rs.getString("table_name");
                    TableMetaEntity table = getOrCreateTable(datasourceId, rs.getString("table_schema"), tableName,
                            rs.getString("table_comment"));
                    String qualified = schemaQualified(rs.getString("table_schema"), tableName);
                    syncedTables.add(qualified);
                    syncedTableNames.add(tableName);
                    upsertColumn(table.getId(), rs.getString("column_name"), rs.getString("data_type"), rs.getString("column_comment"));
                    count++;
                }
            }
            for (TableMetaEntity t : tableMetaMapper.selectList(new LambdaQueryWrapper<TableMetaEntity>()
                    .eq(TableMetaEntity::getDatasourceId, datasourceId))) {
                boolean matched = syncedTables.contains(schemaQualified(t.getSchemaName(), t.getTableName()))
                        || syncedTableNames.contains(t.getTableName());
                if (matched) {
                    if (t.getSynced() == null || t.getSynced() != 1) {
                        t.setSynced(1);
                        tableMetaMapper.updateById(t);
                    }
                } else if (t.getSynced() != null && t.getSynced() == 1) {
                    t.setDeleted(1);
                    tableMetaMapper.updateById(t);
                }
            }
        } catch (Exception e) {
            log.error("元数据同步失败: {}", e.getMessage());
            throw new IllegalStateException("元数据同步失败: " + e.getMessage(), e);
        }
        ds.setLastSyncAt(LocalDateTime.now());
        dataSourceMapper.updateById(ds);
        return count;
    }

    private TableMetaEntity getOrCreateTable(Long datasourceId, String schema, String tableName, String tableComment) {
        TableMetaEntity table = tableMetaMapper.selectOne(new LambdaQueryWrapper<TableMetaEntity>()
                .eq(TableMetaEntity::getDatasourceId, datasourceId)
                .eq(TableMetaEntity::getSchemaName, schema)
                .eq(TableMetaEntity::getTableName, tableName));
        if (table == null) {
            table = new TableMetaEntity();
            table.setDatasourceId(datasourceId);
            table.setSchemaName(schema);
            table.setTableName(tableName);
            table.setBusinessName(shortLabel(tableComment));
            table.setDescription(fullComment(tableComment));
            table.setChatEnabled(0);
            table.setSynced(1);
            tableMetaMapper.insert(table);
        } else if (backfillTableComment(table, tableComment)) {
            tableMetaMapper.updateById(table);
        }
        return table;
    }

    /**
     * 表注释回填：只填空字段，不覆盖人工维护过的业务名/描述。
     */
    private boolean backfillTableComment(TableMetaEntity table, String tableComment) {
        if (!hasText(tableComment)) {
            return false;
        }
        boolean changed = false;
        if (!hasText(table.getBusinessName())) {
            table.setBusinessName(shortLabel(tableComment));
            changed = true;
        }
        if (!hasText(table.getDescription())) {
            table.setDescription(fullComment(tableComment));
            changed = true;
        }
        return changed;
    }

    private String schemaQualified(String schema, String tableName) {
        return (schema == null ? "" : schema + ".") + tableName;
    }

    private void upsertColumn(Long tableMetaId, String columnName, String dataType, String comment) {
        ColumnMetaEntity col = columnMetaMapper.selectOne(new LambdaQueryWrapper<ColumnMetaEntity>()
                .eq(ColumnMetaEntity::getTableMetaId, tableMetaId)
                .eq(ColumnMetaEntity::getColumnName, columnName));
        if (col == null) {
            col = new ColumnMetaEntity();
            col.setTableMetaId(tableMetaId);
            col.setColumnName(columnName);
            col.setDataType(dataType);
            col.setRoleType(guessRoleType(dataType));
            col.setBusinessName(shortLabel(comment));
            col.setDescription(fullComment(comment));
            col.setIsPrimaryKey(0);
            col.setIsTimeField(guessTimeField(dataType) ? 1 : 0);
            columnMetaMapper.insert(col);
            return;
        }
        boolean changed = false;
        if (!Objects.equals(dataType, col.getDataType())) {
            col.setDataType(dataType);
            changed = true;
        }
        if (hasText(comment)) {
            if (!hasText(col.getBusinessName())) {
                col.setBusinessName(shortLabel(comment));
                changed = true;
            }
            if (!hasText(col.getDescription())) {
                col.setDescription(fullComment(comment));
                changed = true;
            }
        }
        if (changed) {
            columnMetaMapper.updateById(col);
        }
    }

    /**
     * 取注释的第一个分句作为业务名，如「订单状态：1=待付款 2=已付款」→「订单状态」，超长截断。
     */
    private String shortLabel(String comment) {
        if (!hasText(comment)) {
            return null;
        }
        String label = comment.trim().split("[，,；;。：:\n]", 2)[0].trim();
        if (label.isEmpty()) {
            label = comment.trim();
        }
        return label.length() > 64 ? label.substring(0, 64) : label;
    }

    private String fullComment(String comment) {
        return hasText(comment) ? comment.trim() : null;
    }

    private boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    private boolean guessTimeField(String dataType) {
        if (dataType == null) {
            return false;
        }
        String lower = dataType.toLowerCase();
        return lower.contains("date") || lower.contains("time");
    }

    private String guessRoleType(String dataType) {
        if (dataType == null) {
            return "DIMENSION";
        }
        String lower = dataType.toLowerCase();
        if (lower.contains("int") || lower.contains("numeric") || lower.contains("decimal")
                || lower.contains("float") || lower.contains("double") || lower.contains("money")) {
            return "MEASURE";
        }
        if (lower.contains("date") || lower.contains("time")) {
            return "TIME";
        }
        return "DIMENSION";
    }
}
