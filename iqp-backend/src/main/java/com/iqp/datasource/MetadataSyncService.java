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
import java.util.Set;

/**
 * 元数据自动采集：通过 information_schema 拉取表/字段结构（PG/MySQL 通用）。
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
            // MySQL: table_schema = 库名，有 column_comment；PG: table_catalog = 库名，无 column_comment，排除系统 schema
            String columnSql = isMysql
                    ? "SELECT table_schema, table_name, column_name, data_type, column_comment " +
                    "FROM information_schema.columns WHERE table_schema = ? ORDER BY table_name, ordinal_position"
                    : "SELECT table_schema, table_name, column_name, data_type, NULL AS column_comment " +
                    "FROM information_schema.columns WHERE table_catalog = ? " +
                    "AND table_schema NOT IN ('pg_catalog', 'information_schema') ORDER BY table_name, ordinal_position";

            Set<String> syncedTables = new HashSet<>();
            Set<String> syncedTableNames = new HashSet<>();
            try (PreparedStatement ps = conn.prepareStatement(columnSql)) {
                ps.setString(1, catalog);
                ResultSet rs = ps.executeQuery();
                while (rs.next()) {
                    String tableName = rs.getString("table_name");
                    TableMetaEntity table = getOrCreateTable(datasourceId, rs.getString("table_schema"), tableName);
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

    private TableMetaEntity getOrCreateTable(Long datasourceId, String schema, String tableName) {
        TableMetaEntity table = tableMetaMapper.selectOne(new LambdaQueryWrapper<TableMetaEntity>()
                .eq(TableMetaEntity::getDatasourceId, datasourceId)
                .eq(TableMetaEntity::getSchemaName, schema)
                .eq(TableMetaEntity::getTableName, tableName));
        if (table == null) {
            table = new TableMetaEntity();
            table.setDatasourceId(datasourceId);
            table.setSchemaName(schema);
            table.setTableName(tableName);
            table.setChatEnabled(0);
            table.setSynced(1);
            tableMetaMapper.insert(table);
        }
        return table;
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
            col.setBusinessName(comment);
            col.setIsPrimaryKey(0);
            col.setIsTimeField(guessTimeField(dataType) ? 1 : 0);
            columnMetaMapper.insert(col);
        } else if (!dataType.equals(col.getDataType())) {
            col.setDataType(dataType);
            columnMetaMapper.updateById(col);
        }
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
