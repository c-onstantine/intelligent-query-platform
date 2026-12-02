package com.iqp.security.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.iqp.security.service.AuthorizationService;
import com.iqp.security.service.MenuService;
import com.iqp.security.entity.SysMenuEntity;
import com.iqp.security.mapper.SysMenuMapper;
import com.iqp.security.entity.SysRoleEntity;
import com.iqp.security.mapper.SysRoleMapper;
import com.iqp.security.mapper.SysRoleMenuMapper;
/**
 * 角色管理：预置角色（ADMIN/USER/DATA_ENGINEER/OPS）不可删、ADMIN 菜单不可编辑；
 * 自定义角色 role_code 服务端生成（CUSTOM_ 前缀），关联用户或绑定权限时不可删。
 */
@org.springframework.security.access.prepost.PreAuthorize("@authz.hasPermission('system:role')")
@RestController
@RequestMapping("/api/v1/roles")
@RequiredArgsConstructor
@Validated
public class RoleController {

    private static final Set<String> PRESET_ROLES = Set.of("ADMIN", "USER", "DATA_ENGINEER", "OPS");
    private static final String ADMIN_ROLE = "ADMIN";

    private final SysRoleMapper sysRoleMapper;
    private final SysRoleMenuMapper sysRoleMenuMapper;
    private final SysMenuMapper sysMenuMapper;
    private final JdbcTemplate jdbcTemplate;
    private final AuthorizationService authorizationService;
    private final MenuService menuService;

    @Data
    public static class RoleRow {
        private Long id;
        private String roleCode;
        private String roleName;
        private Boolean preset;
        private Long userCount;
    }

    @GetMapping
    public R<List<RoleRow>> list() {
        List<SysRoleEntity> roles = sysRoleMapper.selectList(
                new LambdaQueryWrapper<SysRoleEntity>().orderByAsc(SysRoleEntity::getId));
        Map<Long, Long> userCounts = new HashMap<>();
        jdbcTemplate.queryForList(
                        "SELECT role_id, COUNT(DISTINCT user_id) AS cnt FROM sys_user_role GROUP BY role_id")
                .forEach(row -> userCounts.put(((Number) row.get("role_id")).longValue(),
                        ((Number) row.get("cnt")).longValue()));
        List<RoleRow> result = roles.stream().map(r -> {
            RoleRow row = new RoleRow();
            row.setId(r.getId());
            row.setRoleCode(r.getRoleCode());
            row.setRoleName(r.getRoleName());
            row.setPreset(PRESET_ROLES.contains(r.getRoleCode()));
            row.setUserCount(userCounts.getOrDefault(r.getId(), 0L));
            return row;
        }).toList();
        return R.ok(result);
    }

    @Data
    public static class CreateRoleReq {
        @NotBlank(message = "角色名不能为空")
        @Size(max = 64, message = "角色名最长 64 字符")
        private String roleName;
    }

    @PostMapping
    @Transactional
    public R<SysRoleEntity> create(@RequestBody @Valid CreateRoleReq req) {
        Long exists = sysRoleMapper.selectCount(new LambdaQueryWrapper<SysRoleEntity>()
                .eq(SysRoleEntity::getRoleName, req.getRoleName()));
        if (exists != null && exists > 0) {
            throw new BizException("角色名已存在: " + req.getRoleName());
        }
        SysRoleEntity entity = new SysRoleEntity();
        entity.setRoleCode("CUSTOM_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase());
        entity.setRoleName(req.getRoleName());
        sysRoleMapper.insert(entity);
        return R.ok(entity);
    }

    @PutMapping("/{id}")
    @Transactional
    public R<SysRoleEntity> update(@PathVariable Long id, @RequestBody @Valid CreateRoleReq req) {
        SysRoleEntity entity = require(id);
        if (ADMIN_ROLE.equals(entity.getRoleCode())) {
            throw new BizException("内置角色 ADMIN 不可编辑");
        }
        Long exists = sysRoleMapper.selectCount(new LambdaQueryWrapper<SysRoleEntity>()
                .eq(SysRoleEntity::getRoleName, req.getRoleName())
                .ne(SysRoleEntity::getId, id));
        if (exists != null && exists > 0) {
            throw new BizException("角色名已存在: " + req.getRoleName());
        }
        entity.setRoleName(req.getRoleName());
        sysRoleMapper.updateById(entity);
        return R.ok(entity);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public R<Void> delete(@PathVariable Long id) {
        SysRoleEntity entity = require(id);
        if (PRESET_ROLES.contains(entity.getRoleCode())) {
            throw new BizException("预置角色不可删除: " + entity.getRoleCode());
        }
        Integer bound = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_user_role WHERE role_id = ?", Integer.class, id);
        if (bound != null && bound > 0) {
            throw new BizException("角色已关联用户，请先解除关联");
        }
        Integer permBound = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM row_permission WHERE role_id = ? AND deleted = 0", Integer.class, id);
        Integer permBound2 = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM column_permission WHERE role_id = ? AND deleted = 0", Integer.class, id);
        Integer permBound3 = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM data_permission_binding WHERE role_id = ?", Integer.class, id);
        if ((permBound != null && permBound > 0) || (permBound2 != null && permBound2 > 0)
                || (permBound3 != null && permBound3 > 0)) {
            throw new BizException("角色已被数据权限规则引用，请先清理引用");
        }
        sysRoleMenuMapper.deleteByRoleId(id);
        sysRoleMapper.deleteById(id);
        authorizationService.evictAll();
        return R.ok();
    }

    @GetMapping("/{id}/menus")
    public R<List<Long>> roleMenus(@PathVariable Long id) {
        require(id);
        return R.ok(sysRoleMenuMapper.findMenuIds(id));
    }

    @Data
    public static class RoleMenusReq {
        private List<Long> menuIds;
    }

    /** 覆盖式保存角色菜单勾选（ADMIN 直通全量菜单，不落表） */
    @PutMapping("/{id}/menus")
    @Transactional
    public R<Void> updateRoleMenus(@PathVariable Long id, @RequestBody @Valid RoleMenusReq req) {
        SysRoleEntity entity = require(id);
        if (ADMIN_ROLE.equals(entity.getRoleCode())) {
            throw new BizException("内置角色 ADMIN 恒拥有全部权限，无需配置");
        }
        if (req.getMenuIds() == null) {
            req.setMenuIds(List.of());
        }
        Set<Long> validMenuIds = new HashSet<>(sysMenuMapper.selectList(new LambdaQueryWrapper<>())
                .stream().map(SysMenuEntity::getId).toList());
        for (Long menuId : req.getMenuIds()) {
            if (!validMenuIds.contains(menuId)) {
                throw new BizException(404, "菜单不存在: " + menuId);
            }
        }
        sysRoleMenuMapper.deleteByRoleId(id);
        for (Long menuId : new HashSet<>(req.getMenuIds())) {
            sysRoleMenuMapper.insert(id, menuId);
        }
        authorizationService.evictAll();
        return R.ok();
    }

    /** 全量菜单树（角色编辑的勾选树数据源） */
    @GetMapping("/menu-tree")
    public R<List<MenuService.MenuNode>> menuTree() {
        return R.ok(menuService.fullMenuTree());
    }

    private SysRoleEntity require(Long id) {
        SysRoleEntity entity = sysRoleMapper.selectById(id);
        if (entity == null) {
            throw new BizException(404, "角色不存在");
        }
        return entity;
    }
}
