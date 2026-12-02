package com.iqp.user.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.security.service.AdminGuardService;
import com.iqp.security.service.AuthorizationService;
import com.iqp.user.entity.SysUser;
import com.iqp.user.mapper.SysUserMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.iqp.security.support.CurrentUser;
/**
 * 用户管理：admin 创建用户（默认普通角色）、启停、重置密码、分配角色。
 * 防锁死：不能禁用/修改自己，变更后系统恒有启用 ADMIN。
 */
@PreAuthorize("@authz.hasPermission('system:user')")
@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
@Validated
public class UserAdminController {

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;
    private final AdminGuardService adminGuardService;
    private final AuthorizationService authorizationService;
    private final com.iqp.security.service.AuditLogService auditLogService;

    @Data
    public static class UserRow {
        private Long id;
        private String username;
        private String nickname;
        private String email;
        private String department;
        private Integer status;
        private LocalDateTime createdAt;
        private List<String> roles = new ArrayList<>();
    }

    @GetMapping
    public R<Map<String, Object>> list(@RequestParam(required = false) String keyword,
                                       @RequestParam(defaultValue = "1") int page,
                                       @RequestParam(defaultValue = "20") int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        int safePage = Math.max(page, 1);
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(SysUser::getUsername, kw).or().like(SysUser::getNickname, kw));
        }
        Long total = userMapper.selectCount(wrapper);
        wrapper.orderByAsc(SysUser::getId)
                .last("LIMIT " + safeSize + " OFFSET " + ((long) (safePage - 1) * safeSize));
        List<SysUser> users = userMapper.selectList(wrapper);
        List<Long> userIds = users.stream().map(SysUser::getId).toList();
        Map<Long, List<String>> roleMap = new HashMap<>();
        if (!userIds.isEmpty()) {
            String placeholders = String.join(",", java.util.Collections.nCopies(userIds.size(), "?"));
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT ur.user_id, r.role_code FROM sys_user_role ur "
                            + "JOIN sys_role r ON ur.role_id = r.id AND r.deleted = 0 "
                            + "WHERE ur.user_id IN (" + placeholders + ")",
                    userIds.toArray());
            rows.forEach(row -> {
                Long uid = ((Number) row.get("user_id")).longValue();
                roleMap.computeIfAbsent(uid, k -> new ArrayList<>()).add((String) row.get("role_code"));
            });
        }
        List<UserRow> records = users.stream().map(u -> {
            UserRow row = new UserRow();
            row.setId(u.getId());
            row.setUsername(u.getUsername());
            row.setNickname(u.getNickname());
            row.setEmail(u.getEmail());
            row.setDepartment(u.getDepartment());
            row.setStatus(u.getStatus());
            row.setCreatedAt(u.getCreatedAt());
            row.setRoles(roleMap.getOrDefault(u.getId(), new ArrayList<>()));
            return row;
        }).toList();
        return R.ok(Map.of("total", total == null ? 0 : total, "records", records));
    }

    @Data
    public static class CreateUserReq {
        @NotBlank(message = "用户名不能为空")
        @jakarta.validation.constraints.Pattern(regexp = "^[a-zA-Z0-9_]{3,32}$",
                message = "用户名仅允许 3-32 位字母/数字/下划线")
        private String username;

        @NotBlank(message = "初始密码不能为空")
        @Size(min = 6, max = 64, message = "密码长度 6-64 位")
        private String password;

        @NotBlank(message = "昵称不能为空")
        private String nickname;

        private String email;

        private String department;
    }

    @PostMapping
    @Transactional
    public R<SysUser> create(@RequestBody @Valid CreateUserReq req) {
        Long exists = userMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, req.getUsername()));
        if (exists != null && exists > 0) {
            throw new BizException("用户名已存在: " + req.getUsername());
        }
        SysUser user = new SysUser();
        user.setUsername(req.getUsername());
        user.setPassword(passwordEncoder.encode(req.getPassword()));
        user.setNickname(req.getNickname());
        user.setEmail(req.getEmail());
        user.setDepartment(req.getDepartment());
        user.setStatus(1);
        userMapper.insert(user);
        Long userRoleId = jdbcTemplate.queryForObject(
                "SELECT id FROM sys_role WHERE role_code = 'USER' AND deleted = 0", Long.class);
        if (userRoleId == null) {
            throw new BizException("预置角色 USER 缺失，请检查数据库迁移");
        }
        jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                user.getId(), userRoleId);
        authorizationService.evictAll();
        return R.ok(user);
    }

    @Data
    public static class UpdateUserReq {
        @NotBlank(message = "昵称不能为空")
        private String nickname;

        private String email;

        private String department;
    }

    @PutMapping("/{id}")
    @Transactional
    public R<SysUser> update(@PathVariable Long id, @RequestBody @Valid UpdateUserReq req) {
        SysUser user = require(id);
        user.setNickname(req.getNickname());
        user.setEmail(req.getEmail());
        user.setDepartment(req.getDepartment());
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        return R.ok(user);
    }

    @PutMapping("/{id}/status")
    @Transactional
    public R<Void> updateStatus(@PathVariable Long id, @RequestParam Integer status) {
        if (status == null || (status != 0 && status != 1)) {
            throw new BizException("status 仅支持 0/1");
        }
        Long current = com.iqp.security.support.CurrentUser.require();
        if (current.equals(id)) {
            throw new BizException("不能禁用自己");
        }
        SysUser user = require(id);
        user.setStatus(status);
        bumpTokenVersion(user);
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        adminGuardService.ensureAdminExists();
        authorizationService.evictAll();
        return R.ok();
    }

    @PutMapping("/{id}/password")
    @Transactional
    public R<Void> resetPassword(@PathVariable Long id, @RequestBody @Valid PasswordReq req) {
        SysUser user = require(id);
        user.setPassword(passwordEncoder.encode(req.getPassword()));
        bumpTokenVersion(user);
        auditLogService.record(CurrentUser.require(), "USER_PASSWORD_RESET", String.valueOf(id), null, null);
        user.setUpdatedAt(LocalDateTime.now());
        userMapper.updateById(user);
        return R.ok();
    }

    @Data
    public static class PasswordReq {
        @NotBlank(message = "密码不能为空")
        @Size(min = 6, max = 64, message = "密码长度 6-64 位")
        private String password;
    }

    @PutMapping("/{id}/roles")
    @Transactional
    public R<Void> assignRoles(@PathVariable Long id, @RequestBody @Valid RolesReq req) {
        Long current = com.iqp.security.support.CurrentUser.require();
        if (current.equals(id)) {
            throw new BizException("不能修改自己的角色");
        }
        require(id);
        if (req.getRoleIds() == null) {
            throw new BizException("roleIds 不能为空");
        }
        for (Long roleId : req.getRoleIds()) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM sys_role WHERE id = ? AND deleted = 0", Integer.class, roleId);
            if (count == null || count == 0) {
                throw new BizException(404, "角色不存在: " + roleId);
            }
        }
        jdbcTemplate.update("DELETE FROM sys_user_role WHERE user_id = ?", id);
        for (Long roleId : req.getRoleIds()) {
            jdbcTemplate.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                    id, roleId);
        }
        adminGuardService.ensureAdminExists();
        authorizationService.evictAll();
        return R.ok();
    }

    @Data
    public static class RolesReq {
        private List<Long> roleIds;
    }

    private static void bumpTokenVersion(SysUser user) {
        user.setTokenVersion((user.getTokenVersion() == null ? 0 : user.getTokenVersion()) + 1);
    }

    private SysUser require(Long id) {
        SysUser user = userMapper.selectById(id);
        if (user == null) {
            throw new BizException(404, "用户不存在");
        }
        return user;
    }
}
