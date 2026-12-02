package com.iqp.security.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

import com.iqp.security.entity.ColumnPermissionEntity;
import com.iqp.security.mapper.ColumnPermissionMapper;
import com.iqp.security.support.CurrentUser;
import com.iqp.security.entity.DataPermissionBindingEntity;
import com.iqp.security.mapper.DataPermissionBindingMapper;
import com.iqp.security.service.PermissionService;
import com.iqp.security.service.PermissionSqlCompiler;
import com.iqp.security.service.RowFilterInjector;
import com.iqp.security.entity.RowPermissionEntity;
import com.iqp.security.mapper.RowPermissionMapper;
@PreAuthorize("@authz.hasPermission('system:permission')")
@RestController
@RequestMapping("/api/v1/permissions")
@RequiredArgsConstructor
@Validated
public class PermissionController {

    private final RowPermissionMapper rowPermissionMapper;
    private final ColumnPermissionMapper columnPermissionMapper;
    private final DataPermissionBindingMapper dataPermissionBindingMapper;
    private final PermissionService permissionService;
    private final PermissionSqlCompiler permissionSqlCompiler;
    private final RowFilterInjector rowFilterInjector;
    private final JdbcTemplate jdbcTemplate;

    // ==================== 行权限 ====================

    @GetMapping("/row")
    public R<List<RowPermissionEntity>> listRow(@RequestParam(required = false) Long datasourceId) {
        return R.ok(rowPermissionMapper.selectList(new LambdaQueryWrapper<RowPermissionEntity>()
                .eq(datasourceId != null, RowPermissionEntity::getDatasourceId, datasourceId)
                .orderByDesc(RowPermissionEntity::getId)));
    }

    @Data
    public static class RowPermissionReq {
        @NotNull(message = "数据源不能为空")
        private Long datasourceId;

        @NotBlank(message = "规则名不能为空")
        private String ruleName;

        private Long roleId;

        private Long userId;

        @NotBlank(message = "过滤条件不能为空")
        private String filterTree;
    }

    @PostMapping("/row")
    @Transactional
    public R<RowPermissionEntity> createRow(@RequestBody @Valid RowPermissionReq req) {
        RowPermissionEntity entity = new RowPermissionEntity();
        applyRow(entity, req);
        entity.setEnabled(1);
        rowPermissionMapper.insert(entity);
        return R.ok(entity);
    }

    @PutMapping("/row/{id}")
    @Transactional
    public R<RowPermissionEntity> updateRow(@PathVariable Long id, @RequestBody @Valid RowPermissionReq req) {
        RowPermissionEntity entity = requireRow(id);
        applyRow(entity, req);
        rowPermissionMapper.updateById(entity);
        return R.ok(entity);
    }

    @DeleteMapping("/row/{id}")
    @Transactional
    public R<Void> deleteRow(@PathVariable Long id) {
        requireRow(id);
        rowPermissionMapper.deleteById(id);
        return R.ok();
    }

    @PostMapping("/row/{id}/toggle")
    @Transactional
    public R<RowPermissionEntity> toggleRow(@PathVariable Long id) {
        RowPermissionEntity entity = requireRow(id);
        entity.setEnabled(entity.getEnabled() != null && entity.getEnabled() == 1 ? 0 : 1);
        rowPermissionMapper.updateById(entity);
        return R.ok(entity);
    }

    @Data
    public static class RowFilterTestReq {
        @NotBlank(message = "SQL 不能为空")
        private String sql;

        @NotBlank(message = "过滤条件不能为空")
        private String filterTree;
    }

    /** 试跑：编译 + AST 注入，返回注入后的完整 SQL（不执行）；系统变量按当前登录用户解析 */
    @PostMapping("/row/test")
    public R<Map<String, String>> testRowFilter(@RequestBody @Valid RowFilterTestReq req) {
        permissionService.validateTree(req.getFilterTree());
        String compiled = permissionSqlCompiler.compile(req.getFilterTree(), CurrentUser.get());
        String injected = rowFilterInjector.inject(req.getSql(), compiled);
        return R.ok(Map.of("compiled", compiled, "injectedSql", injected));
    }

    private void applyRow(RowPermissionEntity entity, RowPermissionReq req) {
        permissionService.validateTree(req.getFilterTree());
        entity.setDatasourceId(req.getDatasourceId());
        entity.setRuleName(req.getRuleName().trim());
        entity.setRoleId(req.getRoleId());
        entity.setUserId(req.getUserId());
        entity.setFilterTree(req.getFilterTree());
    }

    private RowPermissionEntity requireRow(Long id) {
        RowPermissionEntity entity = rowPermissionMapper.selectById(id);
        if (entity == null) {
            throw new BizException(404, "行权限规则不存在");
        }
        return entity;
    }

    // ==================== 列权限 ====================

    @GetMapping("/column")
    public R<List<ColumnPermissionEntity>> listColumn(@RequestParam(required = false) Long datasourceId) {
        return R.ok(columnPermissionMapper.selectList(new LambdaQueryWrapper<ColumnPermissionEntity>()
                .eq(datasourceId != null, ColumnPermissionEntity::getDatasourceId, datasourceId)
                .orderByDesc(ColumnPermissionEntity::getId)));
    }

    @Data
    public static class ColumnPermissionReq {
        @NotNull(message = "数据源不能为空")
        private Long datasourceId;

        @NotBlank(message = "表名不能为空")
        private String tableName;

        @NotBlank(message = "列名不能为空")
        private String columnName;

        @NotBlank(message = "动作不能为空")
        private String action;

        private Long roleId;

        private Long userId;
    }

    @PostMapping("/column")
    @Transactional
    public R<ColumnPermissionEntity> createColumn(@RequestBody @Valid ColumnPermissionReq req) {
        ColumnPermissionEntity entity = new ColumnPermissionEntity();
        applyColumn(entity, req);
        entity.setEnabled(1);
        columnPermissionMapper.insert(entity);
        return R.ok(entity);
    }

    @PutMapping("/column/{id}")
    @Transactional
    public R<ColumnPermissionEntity> updateColumn(@PathVariable Long id, @RequestBody @Valid ColumnPermissionReq req) {
        ColumnPermissionEntity entity = requireColumn(id);
        applyColumn(entity, req);
        columnPermissionMapper.updateById(entity);
        return R.ok(entity);
    }

    @DeleteMapping("/column/{id}")
    @Transactional
    public R<Void> deleteColumn(@PathVariable Long id) {
        requireColumn(id);
        columnPermissionMapper.deleteById(id);
        return R.ok();
    }

    @PostMapping("/column/{id}/toggle")
    @Transactional
    public R<ColumnPermissionEntity> toggleColumn(@PathVariable Long id) {
        ColumnPermissionEntity entity = requireColumn(id);
        entity.setEnabled(entity.getEnabled() != null && entity.getEnabled() == 1 ? 0 : 1);
        columnPermissionMapper.updateById(entity);
        return R.ok(entity);
    }

    private void applyColumn(ColumnPermissionEntity entity, ColumnPermissionReq req) {
        if (!"MASK".equalsIgnoreCase(req.getAction()) && !"DENY".equalsIgnoreCase(req.getAction())) {
            throw new BizException("action 仅支持 MASK/DENY");
        }
        entity.setDatasourceId(req.getDatasourceId());
        entity.setTableName(req.getTableName().trim());
        entity.setColumnName(req.getColumnName().trim());
        entity.setAction(req.getAction().toUpperCase());
        entity.setRoleId(req.getRoleId());
        entity.setUserId(req.getUserId());
    }

    private ColumnPermissionEntity requireColumn(Long id) {
        ColumnPermissionEntity entity = columnPermissionMapper.selectById(id);
        if (entity == null) {
            throw new BizException(404, "列权限规则不存在");
        }
        return entity;
    }

    // ==================== 绑定对象下拉 ====================

    @GetMapping("/users-roles")
    public R<Map<String, Object>> usersAndRoles() {
        List<Map<String, Object>> users = jdbcTemplate.queryForList(
                "SELECT id, nickname, username, department FROM sys_user WHERE deleted = 0 ORDER BY id");
        List<Map<String, Object>> roles = jdbcTemplate.queryForList(
                "SELECT id, role_code, role_name FROM sys_role WHERE deleted = 0 ORDER BY id");
        return R.ok(Map.of("users", users, "roles", roles));
    }

    // ==================== 数据源访问控制绑定 ====================

    @GetMapping("/datasource-bindings")
    public R<List<DataPermissionBindingEntity>> listBindings(
            @RequestParam(required = false) Long datasourceId) {
        return R.ok(dataPermissionBindingMapper.selectList(new LambdaQueryWrapper<DataPermissionBindingEntity>()
                .eq(datasourceId != null, DataPermissionBindingEntity::getDatasourceId, datasourceId)
                .orderByDesc(DataPermissionBindingEntity::getId)));
    }

    @Data
    public static class BindingReq {
        @NotNull(message = "数据源不能为空")
        private Long datasourceId;

        /** 二选一：同时为空或同时非空均拒绝 */
        private Long userId;

        private Long roleId;
    }

    @PostMapping("/datasource-bindings")
    @Transactional
    public R<DataPermissionBindingEntity> createBinding(@RequestBody @Valid BindingReq req) {
        if ((req.getUserId() == null) == (req.getRoleId() == null)) {
            throw new BizException("userId 与 roleId 必须二选一");
        }
        DataPermissionBindingEntity entity = new DataPermissionBindingEntity();
        entity.setDatasourceId(req.getDatasourceId());
        entity.setUserId(req.getUserId());
        entity.setRoleId(req.getRoleId());
        dataPermissionBindingMapper.insert(entity);
        return R.ok(entity);
    }

    @DeleteMapping("/datasource-bindings/{id}")
    @Transactional
    public R<Void> deleteBinding(@PathVariable Long id) {
        dataPermissionBindingMapper.deleteById(id);
        return R.ok();
    }
}
