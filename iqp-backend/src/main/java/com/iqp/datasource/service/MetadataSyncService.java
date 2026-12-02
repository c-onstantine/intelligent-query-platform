package com.iqp.datasource.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.db.DialectHints;
import com.iqp.chat.support.EmbedRefType;
import com.iqp.semantic.support.ColumnHeuristics;
import com.iqp.semantic.entity.ColumnMetaEntity;
import com.iqp.semantic.support.ColumnRole;
import com.iqp.semantic.entity.SemanticModelEntity;
import com.iqp.semantic.entity.TableMetaEntity;
import com.iqp.semantic.mapper.ColumnMetaMapper;
import com.iqp.semantic.mapper.SemanticModelMapper;
import com.iqp.semantic.mapper.TableMetaMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.iqp.datasource.entity.DataSourceEntity;
import com.iqp.datasource.mapper.DataSourceMapper;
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
    private final SemanticModelMapper semanticModelMapper;
    private final JdbcTemplate jdbcTemplate;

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
                    "c.column_comment, t.table_comment, " +
                    "EXISTS (SELECT 1 FROM information_schema.key_column_usage k " +
                    "  WHERE k.table_schema = c.table_schema AND k.table_name = c.table_name " +
                    "  AND k.column_name = c.column_name AND k.constraint_name = 'PRIMARY') AS is_pk " +
                    "FROM information_schema.columns c " +
                    "JOIN information_schema.tables t ON t.table_schema = c.table_schema AND t.table_name = c.table_name " +
                    "WHERE c.table_schema = ? ORDER BY c.table_name, c.ordinal_position"
                    : "SELECT c.table_schema, c.table_name, c.column_name, c.data_type, " +
                    "col_description(pc.oid, a.attnum) AS column_comment, " +
                    "obj_description(pc.oid, 'pg_class') AS table_comment, " +
                    "EXISTS (SELECT 1 FROM pg_index i JOIN pg_attribute pka ON pka.attrelid = i.indrelid " +
                    "  AND pka.attnum = ANY(i.indkey) WHERE i.indrelid = pc.oid AND i.indisprimary " +
                    "  AND pka.attname = c.column_name) AS is_pk " +
                    "FROM information_schema.columns c " +
                    "JOIN pg_namespace n ON n.nspname = c.table_schema " +
                    "JOIN pg_class pc ON pc.relname = c.table_name AND pc.relnamespace = n.oid " +
                    "LEFT JOIN pg_attribute a ON a.attrelid = pc.oid AND a.attname = c.column_name AND a.attnum > 0 " +
                    "WHERE c.table_catalog = ? " +
                    "AND c.table_schema NOT IN ('pg_catalog', 'information_schema') ORDER BY c.table_name, c.ordinal_position";

            Set<String> syncedTables = new HashSet<>();
            Set<String> syncedTableNames = new HashSet<>();
            Map<Long, Set<String>> syncedColumnsByTable = new HashMap<>();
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
                    String colName = rs.getString("column_name");
                    upsertColumn(table.getId(), colName, rs.getString("data_type"), rs.getString("column_comment"), rs.getBoolean("is_pk"));
                    syncedColumnsByTable.computeIfAbsent(table.getId(), k -> new HashSet<>()).add(colName);
                    count++;
                }
            }
            // 列级清理：物理表中已消失的列标记 deleted=1
            for (Map.Entry<Long, Set<String>> entry : syncedColumnsByTable.entrySet()) {
                cleanupStaleColumns(entry.getKey(), entry.getValue());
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
                } else {
                    // 物理表已不存在：物理清理孤儿表元数据（含列、TABLE 向量），避免残留脏数据
                    purgeOrphanTable(t);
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

    /**
     * 列级清理：物理表中已消失的列标记 deleted=1（逻辑删除）。
     * 只处理本次同步到的表；物理表本身消失的情况由表级清理分支处理。
     */
    private void cleanupStaleColumns(Long tableMetaId, Set<String> syncedColumnNames) {
        List<ColumnMetaEntity> existing = columnMetaMapper.selectList(
                new LambdaQueryWrapper<ColumnMetaEntity>()
                        .eq(ColumnMetaEntity::getTableMetaId, tableMetaId));
        for (ColumnMetaEntity col : existing) {
            if (!syncedColumnNames.contains(col.getColumnName())) {
                columnMetaMapper.markDeleted(col.getId());
                log.info("列级清理: tableMetaId={} 列 {} 已从物理表消失，标记 deleted=1", tableMetaId, col.getColumnName());
            }
        }
    }

    /**
     * 清理孤儿表元数据：物理表已在数据源中消失。
     * <p>
     * 安全策略：若该表仍被语义模型引用（用户已配置维度/度量/指标），不做物理删除，
     * 仅告警交由人工处理，避免误删用户配置；否则物理删除列元数据、TABLE 向量、表元数据本身。
     */
    private void purgeOrphanTable(TableMetaEntity t) {
        Long modelCount = semanticModelMapper.selectCount(new LambdaQueryWrapper<SemanticModelEntity>()
                .eq(SemanticModelEntity::getTableMetaId, t.getId()));
        if (modelCount != null && modelCount > 0) {
            log.warn("表 {}.{} 物理已不存在，但仍被 {} 个语义模型引用，跳过物理删除，请人工确认后处理",
                    t.getSchemaName(), t.getTableName(), modelCount);
            return;
        }
        columnMetaMapper.deleteByTableMetaId(t.getId());
        jdbcTemplate.update("DELETE FROM embedding WHERE ref_type = ? AND ref_id = ?", EmbedRefType.TABLE.name(), t.getId());
        tableMetaMapper.hardDeleteById(t.getId());
        log.info("物理清理孤儿表元数据: {}.{} (table_meta id={})", t.getSchemaName(), t.getTableName(), t.getId());
    }

    private void upsertColumn(Long tableMetaId, String columnName, String dataType, String comment, boolean primaryKey) {
        ColumnMetaEntity col = columnMetaMapper.selectOne(new LambdaQueryWrapper<ColumnMetaEntity>()
                .eq(ColumnMetaEntity::getTableMetaId, tableMetaId)
                .eq(ColumnMetaEntity::getColumnName, columnName));
        if (col == null) {
            col = new ColumnMetaEntity();
            col.setTableMetaId(tableMetaId);
            col.setColumnName(columnName);
            col.setDataType(dataType);
            // 主键列直接标记 ID 角色（join key 语义），否则按列名+类型推断
            col.setRoleType(primaryKey ? ColumnRole.ID.name() : ColumnHeuristics.guessRole(columnName, dataType));
            col.setBusinessName(shortLabel(comment));
            col.setDescription(fullComment(comment));
            col.setIsPrimaryKey(primaryKey ? 1 : 0);
            col.setIsTimeField(!primaryKey && guessTimeField(dataType) ? 1 : 0);
            columnMetaMapper.insert(col);
            return;
        }
        boolean changed = false;
        if (!Objects.equals(dataType, col.getDataType())) {
            col.setDataType(dataType);
            changed = true;
        }
        // 主键标识以物理表约束为准，始终同步；主键列角色统一为 ID（join key 语义）
        int pk = primaryKey ? 1 : 0;
        if (!Objects.equals(pk, col.getIsPrimaryKey())) {
            col.setIsPrimaryKey(pk);
            changed = true;
        }
        if (primaryKey && !ColumnRole.ID.name().equals(col.getRoleType())) {
            col.setRoleType(ColumnRole.ID.name());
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

}
