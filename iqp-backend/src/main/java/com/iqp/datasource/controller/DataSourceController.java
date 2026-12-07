package com.iqp.datasource.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.service.CryptoService;
import com.iqp.common.api.R;
import com.iqp.common.db.DialectHints;
import com.iqp.common.exception.BizException;
import com.iqp.security.support.CurrentUser;
import com.iqp.security.service.PermissionService;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.iqp.datasource.entity.DataSourceEntity;
import com.iqp.datasource.mapper.DataSourceMapper;
import com.iqp.datasource.service.DynamicDataSourceManager;
import com.iqp.datasource.service.ExcelImportService;
import com.iqp.datasource.service.MetadataSyncService;
@RestController
@RequestMapping("/api/v1/datasources")
@RequiredArgsConstructor
@Validated
public class DataSourceController {

    private final DataSourceMapper dataSourceMapper;
    private final CryptoService cryptoService;
    private final DynamicDataSourceManager poolManager;
    private final MetadataSyncService metadataSyncService;
    private final ExcelImportService excelImportService;
    private final PermissionService permissionService;
    private final org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @Data
    public static class DsReq {
        @NotBlank(message = "名称不能为空")
        private String name;
        @NotBlank(message = "数据库类型不能为空")
        private String dbType;
        @NotBlank(message = "主机不能为空")
        private String host;
        @NotNull(message = "端口不能为空")
        private Integer port;
        @NotBlank(message = "库名不能为空")
        private String databaseName;
        @NotBlank(message = "用户名不能为空")
        private String username;
        @NotBlank(message = "密码不能为空")
        private String password;
        private String jdbcParams;
        private Integer poolMaxSize = 10;
        private Integer status = 1;
        /** NULL = 全工作空间共享 */
        private Long workspaceId;
    }

    @EqualsAndHashCode(callSuper = true)
    @Data
    public static class DsResp extends DsReq {
        private Long id;
        private LocalDateTime lastSyncAt;
    }

    /**
     * 保存前测试连接：用表单当前配置即时建立临时连接验证连通性，不落库。
     * 编辑时（id 不为空）密码可留空，此时用已保存的密码测试。
     */
    @Data
    public static class TestConnReq {
        private Long id;
        @NotBlank(message = "数据库类型不能为空")
        private String dbType;
        @NotBlank(message = "主机不能为空")
        private String host;
        @NotNull(message = "端口不能为空")
        private Integer port;
        @NotBlank(message = "库名不能为空")
        private String databaseName;
        @NotBlank(message = "用户名不能为空")
        private String username;
        private String password;
        private String jdbcParams;
    }

    @PostMapping
    @Transactional
    @PreAuthorize("@authz.hasPermission('data:datasource')")
    public R<Long> create(@RequestBody @Valid DsReq req) {
        if (!DialectHints.isConnectable(req.getDbType())) {
            throw new BizException("dbType 仅支持: " + String.join("/", DialectHints.CONNECTABLE));
        }
        DataSourceEntity ds = new DataSourceEntity();
        ds.setName(req.getName());
        ds.setDbType(req.getDbType().toUpperCase());
        ds.setHost(req.getHost());
        ds.setPort(req.getPort());
        ds.setDatabaseName(req.getDatabaseName());
        ds.setUsername(req.getUsername());
        ds.setPassword(cryptoService.encrypt(req.getPassword()));
        ds.setJdbcParams(req.getJdbcParams());
        ds.setPoolMaxSize(req.getPoolMaxSize());
        ds.setStatus(req.getStatus());
        ds.setWorkspaceId(req.getWorkspaceId());
        ds.setCreatedBy(CurrentUser.get());
        dataSourceMapper.insert(ds);
        return R.ok(ds.getId());
    }

    @PutMapping("/{id}")
    @Transactional
    @PreAuthorize("@authz.hasPermission('data:datasource')")
    public R<Void> update(@PathVariable Long id, @RequestBody @Valid DsReq req) {
        if (!DialectHints.isConnectable(req.getDbType())) {
            throw new BizException("dbType 仅支持: " + String.join("/", DialectHints.CONNECTABLE));
        }
        DataSourceEntity ds = require(id);
        ds.setName(req.getName());
        ds.setDbType(req.getDbType().toUpperCase());
        ds.setHost(req.getHost());
        ds.setPort(req.getPort());
        ds.setDatabaseName(req.getDatabaseName());
        ds.setUsername(req.getUsername());
        if (req.getPassword() != null && !req.getPassword().isBlank()) {
            ds.setPassword(cryptoService.encrypt(req.getPassword()));
        }
        ds.setJdbcParams(req.getJdbcParams());
        ds.setPoolMaxSize(req.getPoolMaxSize());
        ds.setStatus(req.getStatus());
        ds.setWorkspaceId(req.getWorkspaceId());
        dataSourceMapper.updateById(ds);
        poolManager.close(id);
        return R.ok();
    }

    @DeleteMapping("/{id}")
    @Transactional
    @PreAuthorize("@authz.hasPermission('data:datasource')")
    public R<Void> delete(@PathVariable Long id) {
        Integer modelRefs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM semantic_model WHERE datasource_id = ? AND deleted = 0", Integer.class, id);
        Integer metricRefs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM metric m LEFT JOIN semantic_model sm ON sm.id = m.model_id "
                        + "WHERE m.enabled = 1 AND (m.datasource_id = ? "
                        + "OR (m.datasource_id IS NULL AND sm.datasource_id = ?))",
                Integer.class, id, id);
        if ((modelRefs != null && modelRefs > 0) || (metricRefs != null && metricRefs > 0)) {
            // 有语义模型/启用指标引用时只停用，避免历史查询、分享与审计链断裂
            com.iqp.datasource.entity.DataSourceEntity ds = dataSourceMapper.selectById(id);
            if (ds != null) {
                ds.setStatus(0);
                dataSourceMapper.updateById(ds);
            }
            poolManager.close(id);
            return R.ok();
        }
        dataSourceMapper.deleteById(id);
        poolManager.close(id);
        return R.ok();
    }

    /**
     * 数据源可见性过滤 + 多条件查询：keyword（名称/库名/主机模糊）、dbType、status、
     * host、username 模糊、workspaceId（0 = 全工作空间共享）。
     */
    @GetMapping
    public R<List<DsResp>> list(@RequestParam(required = false) String keyword,
                                @RequestParam(required = false) String dbType,
                                @RequestParam(required = false) Integer status,
                                @RequestParam(required = false) Long workspaceId,
                                @RequestParam(required = false) String host,
                                @RequestParam(required = false) String username) {
        Set<Long> visible = permissionService.visibleDatasourceIds(CurrentUser.get());
        String kw = notBlank(keyword) ? keyword.trim() : null;
        String dbTypeUpper = notBlank(dbType) ? dbType.trim().toUpperCase() : null;
        String hostTrim = notBlank(host) ? host.trim() : null;
        String usernameTrim = notBlank(username) ? username.trim() : null;
        LambdaQueryWrapper<DataSourceEntity> wrapper = new LambdaQueryWrapper<DataSourceEntity>()
                .and(kw != null, w -> w.like(DataSourceEntity::getName, kw)
                        .or().like(DataSourceEntity::getDatabaseName, kw)
                        .or().like(DataSourceEntity::getHost, kw))
                .eq(dbTypeUpper != null, DataSourceEntity::getDbType, dbTypeUpper)
                .eq(status != null, DataSourceEntity::getStatus, status)
                .like(hostTrim != null, DataSourceEntity::getHost, hostTrim)
                .like(usernameTrim != null, DataSourceEntity::getUsername, usernameTrim)
                .orderByAsc(DataSourceEntity::getId);
        if (workspaceId != null) {
            if (workspaceId == 0) {
                wrapper.isNull(DataSourceEntity::getWorkspaceId);
            } else {
                wrapper.eq(DataSourceEntity::getWorkspaceId, workspaceId);
            }
        }
        List<DsResp> resp = dataSourceMapper.selectList(wrapper).stream()
                .filter(ds -> visible == null || visible.contains(ds.getId()))
                .map(this::toResp)
                .toList();
        return R.ok(resp);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    /** Excel 导入为数据源表（.xlsx 首个 sheet，独立可写连接，上限 1 万行） */
    @PostMapping("/{id}/excel")
    @PreAuthorize("@authz.hasPermission('data:datasource')")
    public R<Map<String, Object>> importExcel(@PathVariable Long id,
                                              @RequestParam("file") MultipartFile file,
                                              @RequestParam("tableName") String tableName) {
        return R.ok(excelImportService.importExcel(id, file, tableName));
    }

    @PostMapping("/{id}/test")
    @PreAuthorize("@authz.hasPermission('data:datasource')")
    public R<String> test(@PathVariable Long id) {
        DataSourceEntity ds = require(id);
        HikariDataSource pool = poolManager.get(id);
        try (Connection conn = pool.getConnection()) {
            if (conn.isReadOnly()) {
                return R.ok("连接成功（只读）");
            }
            return R.ok("连接成功（警告：非只读账号）");
        } catch (Exception e) {
            throw new BizException("连接失败: " + e.getMessage());
        }
    }

    @PostMapping("/test")
    @PreAuthorize("@authz.hasPermission('data:datasource')")
    public R<String> testConnection(@RequestBody @Valid TestConnReq req) {
        String dbType = req.getDbType().toUpperCase();
        if (!com.iqp.common.db.DialectHints.isConnectable(dbType)) {
            throw new BizException("dbType 仅支持: " + String.join("/", com.iqp.common.db.DialectHints.CONNECTABLE));
        }
        String password = req.getPassword();
        if (password == null || password.isBlank()) {
            if (req.getId() == null) {
                throw new BizException("请填写密码");
            }
            password = cryptoService.decrypt(require(req.getId()).getPassword());
        }
        String url = DynamicDataSourceManager.buildJdbcUrl(
                dbType, req.getHost(), req.getPort(), req.getDatabaseName(), req.getJdbcParams());
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setUsername(req.getUsername());
        config.setPassword(password);
        config.setMaximumPoolSize(1);
        config.setConnectionTimeout(10_000);
        config.setPoolName("iqp-ds-test");
        try (HikariDataSource pool = new HikariDataSource(config); Connection conn = pool.getConnection()) {
            if (conn.isReadOnly()) {
                return R.ok("连接成功（只读）");
            }
            return R.ok("连接成功（警告：非只读账号）");
        } catch (Exception e) {
            throw new BizException("连接失败: " + e.getMessage());
        }
    }

    @PostMapping("/{id}/sync")
    @PreAuthorize("@authz.hasPermission('data:datasource')")
    public R<Map<String, Integer>> sync(@PathVariable Long id) {
        int count = metadataSyncService.sync(id);
        return R.ok(Map.of("syncedColumns", count));
    }

    private DataSourceEntity require(Long id) {
        DataSourceEntity ds = dataSourceMapper.selectById(id);
        if (ds == null) {
            throw new BizException(404, "数据源不存在");
        }
        return ds;
    }

    private DsResp toResp(DataSourceEntity ds) {
        DsResp resp = new DsResp();
        resp.setId(ds.getId());
        resp.setName(ds.getName());
        resp.setDbType(ds.getDbType());
        resp.setHost(ds.getHost());
        resp.setPort(ds.getPort());
        resp.setDatabaseName(ds.getDatabaseName());
        resp.setUsername(ds.getUsername());
        resp.setJdbcParams(ds.getJdbcParams());
        resp.setPoolMaxSize(ds.getPoolMaxSize());
        resp.setStatus(ds.getStatus());
        resp.setWorkspaceId(ds.getWorkspaceId());
        resp.setLastSyncAt(ds.getLastSyncAt());
        return resp;
    }
}
