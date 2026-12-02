package com.iqp.security.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iqp.common.service.AppConfigService;
import com.iqp.common.exception.BizException;
import com.iqp.common.sql.SqlLiterals;
import com.iqp.datasource.entity.DataSourceEntity;
import com.iqp.datasource.mapper.DataSourceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.iqp.security.entity.ColumnPermissionEntity;
import com.iqp.security.mapper.ColumnPermissionMapper;
import com.iqp.security.entity.DataPermissionBindingEntity;
import com.iqp.security.mapper.DataPermissionBindingMapper;
import com.iqp.security.entity.RowPermissionEntity;
import com.iqp.security.mapper.RowPermissionMapper;
/**
 * 权限规则解析：user 规则优先（用户有规则则忽略其角色规则）。
 * 树形条件静态校验（防注入：字段名白名单 + op 白名单 + 深度/节点数限制）。
 * 数据源可见性：访问控制开关开启时按绑定白名单（user/role）过滤；叠加工作空间归属过滤；ADMIN 豁免。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PermissionService {

    private static final Set<String> ALLOWED_OPS = Set.of(
            "=", "!=", "<>", ">", "<", ">=", "<=", "IN", "NOT IN",
            "LIKE", "NOT LIKE", "IS NULL", "IS NOT NULL",
            "IN_QUERY", "NOT_IN_QUERY");
    public static final String ACCESS_CONTROL_KEY = "permission.datasource.access-control-enabled";
    private static final int MAX_DEPTH = 5;
    private static final int MAX_NODES = 50;

    private final RowPermissionMapper rowPermissionMapper;
    private final ColumnPermissionMapper columnPermissionMapper;
    private final DataPermissionBindingMapper dataPermissionBindingMapper;
    private final DataSourceMapper dataSourceMapper;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final AppConfigService appConfigService;

    /** 当前用户生效的行权限规则（user 优先，user 有规则时忽略 role 规则） */
    public List<RowPermissionEntity> effectiveRowRules(Long userId, Long datasourceId) {
        List<RowPermissionEntity> userRules = rowPermissionMapper.selectList(
                new LambdaQueryWrapper<RowPermissionEntity>()
                        .eq(RowPermissionEntity::getUserId, userId)
                        .eq(RowPermissionEntity::getDatasourceId, datasourceId)
                        .eq(RowPermissionEntity::getEnabled, 1));
        if (!userRules.isEmpty()) {
            return userRules;
        }
        List<Long> roleIds = jdbcTemplate.queryForList(
                "SELECT role_id FROM sys_user_role WHERE user_id = ?", Long.class, userId);
        if (roleIds.isEmpty()) {
            return List.of();
        }
        return rowPermissionMapper.selectList(new LambdaQueryWrapper<RowPermissionEntity>()
                .in(RowPermissionEntity::getRoleId, roleIds)
                .isNull(RowPermissionEntity::getUserId)
                .eq(RowPermissionEntity::getDatasourceId, datasourceId)
                .eq(RowPermissionEntity::getEnabled, 1));
    }

    /** 当前用户生效的列权限规则（user 规则与 role 规则合并生效） */
    public List<ColumnPermissionEntity> effectiveColumnRules(Long userId, Long datasourceId) {
        List<ColumnPermissionEntity> result = new ArrayList<>(columnPermissionMapper.selectList(
                new LambdaQueryWrapper<ColumnPermissionEntity>()
                        .eq(ColumnPermissionEntity::getUserId, userId)
                        .eq(ColumnPermissionEntity::getDatasourceId, datasourceId)
                        .eq(ColumnPermissionEntity::getEnabled, 1)));
        List<Long> roleIds = jdbcTemplate.queryForList(
                "SELECT role_id FROM sys_user_role WHERE user_id = ?", Long.class, userId);
        if (!roleIds.isEmpty()) {
            result.addAll(columnPermissionMapper.selectList(new LambdaQueryWrapper<ColumnPermissionEntity>()
                    .in(ColumnPermissionEntity::getRoleId, roleIds)
                    .isNull(ColumnPermissionEntity::getUserId)
                    .eq(ColumnPermissionEntity::getDatasourceId, datasourceId)
                    .eq(ColumnPermissionEntity::getEnabled, 1)));
        }
        return result;
    }

    /**
     * 当前用户可见数据源集合。
     * 返回 null 表示不过滤（访问控制关闭且无工作空间约束，或 ADMIN 豁免）。
     * 非 null 时：工作空间过滤（数据源 workspace_id 为 NULL=共享，或属于用户所属空间集合）∩ 绑定白名单（开启访问控制后无绑定=不可见）。
     */
    public Set<Long> visibleDatasourceIds(Long userId) {
        if (userId == null) {
            return null;
        }
        if (isAdmin(userId)) {
            return null;
        }
        Set<Long> memberWorkspaceIds = new HashSet<>(jdbcTemplate.queryForList(
                "SELECT wm.workspace_id FROM workspace_member wm "
                        + "JOIN sys_user u ON u.id = wm.user_id AND u.deleted = 0 "
                        + "WHERE wm.user_id = ?", Long.class, userId));
        boolean accessControl = appConfigService.getBool(ACCESS_CONTROL_KEY, false);
        if (!accessControl && memberWorkspaceIds.isEmpty()) {
            return null;
        }
        List<DataSourceEntity> all = dataSourceMapper.selectList(new LambdaQueryWrapper<>());
        Set<Long> visible = new HashSet<>();
        for (DataSourceEntity ds : all) {
            if (memberWorkspaceIds.isEmpty()
                    || ds.getWorkspaceId() == null
                    || memberWorkspaceIds.contains(ds.getWorkspaceId())) {
                visible.add(ds.getId());
            }
        }
        if (accessControl) {
            Set<Long> bound = boundDatasourceIds(userId);
            if (bound.isEmpty()) {
                return Set.of();
            }
            visible.retainAll(bound);
        }
        return visible;
    }

    /** 绑定白名单：user 绑定 ∪ 用户各角色的绑定 */
    public Set<Long> boundDatasourceIds(Long userId) {
        Set<Long> bound = new HashSet<>();
        List<DataPermissionBindingEntity> userBindings = dataPermissionBindingMapper.selectList(
                new LambdaQueryWrapper<DataPermissionBindingEntity>()
                        .eq(DataPermissionBindingEntity::getUserId, userId));
        userBindings.forEach(b -> bound.add(b.getDatasourceId()));
        List<Long> roleIds = jdbcTemplate.queryForList(
                "SELECT role_id FROM sys_user_role WHERE user_id = ?", Long.class, userId);
        if (!roleIds.isEmpty()) {
            List<DataPermissionBindingEntity> roleBindings = dataPermissionBindingMapper.selectList(
                    new LambdaQueryWrapper<DataPermissionBindingEntity>()
                            .in(DataPermissionBindingEntity::getRoleId, roleIds)
                            .isNull(DataPermissionBindingEntity::getUserId));
            roleBindings.forEach(b -> bound.add(b.getDatasourceId()));
        }
        return bound;
    }

    /** ADMIN 角色豁免数据源过滤 */
    public boolean isAdmin(Long userId) {
        List<String> codes = jdbcTemplate.queryForList(
                "SELECT r.role_code FROM sys_role r JOIN sys_user_role ur ON ur.role_id = r.id "
                        + "WHERE ur.user_id = ? AND r.deleted = 0", String.class, userId);
        return codes.stream().anyMatch("ADMIN"::equalsIgnoreCase);
    }

    /** filter_tree 静态校验（保存与编译前均校验） */
    public void validateTree(String filterTreeJson) {
        JsonNode root;
        try {
            root = objectMapper.readTree(filterTreeJson == null ? "" : filterTreeJson);
        } catch (Exception e) {
            throw new BizException("行权限条件不是合法 JSON: " + e.getMessage());
        }
        validateNode(root, 1, new int[]{0});
    }

    private void validateNode(JsonNode node, int depth, int[] counter) {
        if (depth > MAX_DEPTH) {
            throw new BizException("行权限条件树深度超过 " + MAX_DEPTH);
        }
        if (++counter[0] > MAX_NODES) {
            throw new BizException("行权限条件节点数超过 " + MAX_NODES);
        }
        String type = node.path("type").asText("condition");
        if ("group".equals(type)) {
            JsonNode children = node.path("children");
            if (!children.isArray() || children.isEmpty()) {
                throw new BizException("条件组至少包含一个子条件");
            }
            String logic = node.path("logic").asText("AND");
            if (!"AND".equalsIgnoreCase(logic) && !"OR".equalsIgnoreCase(logic)) {
                throw new BizException("条件组 logic 仅支持 AND/OR");
            }
            for (JsonNode child : children) {
                validateNode(child, depth + 1, counter);
            }
            return;
        }
        if (!"condition".equals(type)) {
            throw new BizException("行权限条件类型非法: " + type);
        }
        String field = node.path("field").asText("");
        if (!SqlLiterals.isIdentifier(field)) {
            throw new BizException("行权限字段名非法: " + field);
        }
        String op = node.path("op").asText("").trim().toUpperCase();
        if (!ALLOWED_OPS.contains(op)) {
            throw new BizException("行权限操作符非法: " + op);
        }
        switch (op) {
            case "IS NULL", "IS NOT NULL" -> {
                return;
            }
            case "IN", "NOT IN" -> {
                JsonNode value = node.path("value");
                if (!value.isArray() || value.isEmpty()) {
                    throw new BizException("IN/NOT IN 条件必须提供非空值数组: " + field);
                }
                value.forEach(v -> {
                    if (v.isNull() || v.asText().isBlank()) {
                        throw new BizException("IN/NOT IN 条件值不能为空: " + field);
                    }
                });
            }
            case "IN_QUERY", "NOT_IN_QUERY" -> {
                JsonNode value = node.path("value");
                String sql = value.isTextual() ? value.asText().trim() : "";
                if (!sql.toUpperCase().startsWith("SELECT")) {
                    throw new BizException("IN_QUERY/NOT_IN_QUERY 条件值必须是 SELECT 子查询: " + field);
                }
            }
            default -> {
                JsonNode value = node.path("value");
                if (value.isNull() || value.asText().isBlank()) {
                    throw new BizException("条件值不能为空: " + field);
                }
            }
        }
    }
}
