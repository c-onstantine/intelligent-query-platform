package com.iqp.semantic.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.chat.service.EmbeddingService;
import com.iqp.chat.support.EmbedRefType;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.semantic.mapper.ColumnMetaMapper;
import com.iqp.semantic.mapper.TableMetaMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.net.ConnectException;
import java.nio.channels.ClosedChannelException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.iqp.semantic.entity.ColumnMetaEntity;
import com.iqp.semantic.entity.TableMetaEntity;
@Slf4j
@PreAuthorize("@authz.hasPermission('data:table')")
@RestController
@RequestMapping("/api/v1/tables")
@RequiredArgsConstructor
@Validated
public class TableMetaController {

    private final TableMetaMapper tableMetaMapper;
    private final ColumnMetaMapper columnMetaMapper;
    private final EmbeddingService embeddingService;

    @Data
    public static class TableUpdateReq {
        private String businessName;
        private String description;
        private String topic;
        private String tags;
        private Integer chatEnabled;
    }

    @Data
    public static class ColumnUpdateReq {
        @NotNull(message = "字段ID不能为空")
        private Long id;
        private String businessName;
        private String roleType;
        private String enumDict;
        private Integer isTimeField;
        private String timeFormat;
    }

    @GetMapping
    public R<List<Map<String, Object>>> list(@RequestParam(required = false) Long datasourceId,
                                             @RequestParam(required = false) String keyword,
                                             @RequestParam(required = false) String topic,
                                             @RequestParam(required = false) String businessName,
                                             @RequestParam(required = false) Integer chatEnabled,
                                             @RequestParam(required = false) Integer synced) {
        LambdaQueryWrapper<TableMetaEntity> wrapper = new LambdaQueryWrapper<TableMetaEntity>()
                .eq(datasourceId != null, TableMetaEntity::getDatasourceId, datasourceId)
                .like(keyword != null && !keyword.isBlank(), TableMetaEntity::getTableName, keyword)
                .like(businessName != null && !businessName.isBlank(), TableMetaEntity::getBusinessName, businessName)
                .eq(topic != null && !topic.isBlank(), TableMetaEntity::getTopic, topic)
                .eq(chatEnabled != null, TableMetaEntity::getChatEnabled, chatEnabled)
                .eq(synced != null, TableMetaEntity::getSynced, synced)
                .orderByAsc(TableMetaEntity::getId);
        List<Map<String, Object>> result = tableMetaMapper.selectList(wrapper).stream()
                .<Map<String, Object>>map(t -> Map.of(
                        "id", t.getId(),
                        "datasourceId", t.getDatasourceId(),
                        "schemaName", t.getSchemaName(),
                        "tableName", t.getTableName(),
                        "businessName", t.getBusinessName() == null ? "" : t.getBusinessName(),
                        "topic", t.getTopic() == null ? "" : t.getTopic(),
                        "chatEnabled", t.getChatEnabled() == null ? 0 : t.getChatEnabled(),
                        "synced", t.getSynced() == null ? 0 : t.getSynced()))
                .toList();
        return R.ok(result);
    }

    /** 表数量统计：只按数据源过滤，不受关键字/主题等筛选影响，供列表页展示总数 */
    @GetMapping("/count")
    public R<Long> count(@RequestParam(required = false) Long datasourceId) {
        long total = tableMetaMapper.selectCount(new LambdaQueryWrapper<TableMetaEntity>()
                .eq(datasourceId != null, TableMetaEntity::getDatasourceId, datasourceId));
        return R.ok(total);
    }

    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        TableMetaEntity table = require(id);
        List<ColumnMetaEntity> columns = columnMetaMapper.selectList(
                new LambdaQueryWrapper<ColumnMetaEntity>().eq(ColumnMetaEntity::getTableMetaId, id));
        return R.ok(Map.of("table", table, "columns", columns));
    }

    @PutMapping("/{id}")
    @Transactional
    public R<Void> update(@PathVariable Long id, @RequestBody @Valid TableUpdateReq req) {
        TableMetaEntity table = require(id);
        table.setBusinessName(req.getBusinessName());
        table.setDescription(req.getDescription());
        table.setTopic(req.getTopic());
        table.setTags(req.getTags());
        table.setChatEnabled(req.getChatEnabled());
        tableMetaMapper.updateById(table);
        syncTableEmbedding(table);
        return R.ok();
    }

    /**
     * chatEnabled 开启/信息变更 → 写入 TABLE 向量；关闭 → 删除（NL2SQL 召回依赖）。
     * 向量化失败视为保存失败：抛出 BizException 回滚事务，保证元数据与向量一致，
     * 错误信息以友好文案返回前端。
     */
    private void syncTableEmbedding(TableMetaEntity table) {
        if (table.getChatEnabled() == null || table.getChatEnabled() != 1) {
            embeddingService.delete(EmbedRefType.TABLE.name(), table.getId());
            return;
        }
        List<ColumnMetaEntity> columns = columnMetaMapper.selectList(
                new LambdaQueryWrapper<ColumnMetaEntity>()
                        .eq(ColumnMetaEntity::getTableMetaId, table.getId())
                        .orderByAsc(ColumnMetaEntity::getId));
        String columnSummary = columns.stream()
                .map(c -> c.getColumnName() + (c.getBusinessName() == null ? "" : "（" + c.getBusinessName() + "）"))
                .collect(Collectors.joining("、"));
        String content = "表 " + table.getTableName()
                + (table.getBusinessName() == null ? "" : "（" + table.getBusinessName() + "）")
                + (table.getDescription() == null ? "" : "，" + table.getDescription())
                + (table.getTopic() == null ? "" : "，主题：" + table.getTopic())
                + (table.getTags() == null ? "" : "，标签：" + table.getTags())
                + "，字段：" + columnSummary;
        try {
            embeddingService.upsert(EmbedRefType.TABLE.name(), table.getId(), table.getDatasourceId(), content);
        } catch (Exception e) {
            log.warn("表向量化失败，保存事务回滚: tableId={}, error={}", table.getId(), e.getMessage());
            throw new BizException("保存失败：" + embeddingFailureReason(e) + "。元数据未保存，服务恢复后请重试");
        }
    }

    /** 向量化失败原因转友好文案（区分网络不通与服务异常） */
    private String embeddingFailureReason(Exception e) {
        Throwable root = NestedExceptionUtils.getMostSpecificCause(e);
        if (root instanceof ConnectException || root instanceof ClosedChannelException) {
            return "无法连接向量化服务，请检查网络连通性";
        }
        return "向量化服务调用失败（" + root.getMessage() + "）";
    }

    @PutMapping("/{id}/columns")
    @Transactional
    public R<Void> updateColumns(@PathVariable Long id, @RequestBody @Valid List<ColumnUpdateReq> reqs) {
        TableMetaEntity table = require(id);
        for (ColumnUpdateReq req : reqs) {
            ColumnMetaEntity col = columnMetaMapper.selectById(req.getId());
            if (col == null || !col.getTableMetaId().equals(id)) {
                throw new BizException("字段不属于该表: " + req.getId());
            }
            if (req.getRoleType() != null && !req.getRoleType().matches("DIMENSION|MEASURE|TIME|ID")) {
                throw new BizException("非法角色类型: " + req.getRoleType());
            }
            col.setBusinessName(req.getBusinessName());
            col.setRoleType(req.getRoleType());
            col.setEnumDict(req.getEnumDict());
            col.setIsTimeField(req.getIsTimeField());
            col.setTimeFormat(req.getTimeFormat());
            columnMetaMapper.updateById(col);
        }
        // 字段摘要参与表向量内容，字段变更后同步刷新表向量（失败则回滚，保证数据一致）
        syncTableEmbedding(table);
        return R.ok();
    }

    private TableMetaEntity require(Long id) {
        TableMetaEntity table = tableMetaMapper.selectById(id);
        if (table == null) {
            throw new BizException(404, "表不存在");
        }
        return table;
    }
}
