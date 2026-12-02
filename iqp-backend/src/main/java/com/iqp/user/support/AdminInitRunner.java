package com.iqp.user.support;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.user.entity.SysUser;
import com.iqp.user.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * 首次启动初始化 admin 账号及 ADMIN 角色（需环境变量 IQP_ADMIN_PASSWORD）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminInitRunner implements ApplicationRunner {

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbc;

    @Value("${IQP_ADMIN_PASSWORD:}")
    private String adminPassword;

    @Override
    public void run(org.springframework.boot.ApplicationArguments args) {
        Long count = userMapper.selectCount(new LambdaQueryWrapper<>());
        if (count != null && count > 0) {
            return;
        }
        if (adminPassword == null || adminPassword.isBlank()) {
            log.warn("用户表为空且未配置 IQP_ADMIN_PASSWORD，跳过 admin 初始化");
            return;
        }
        // 1. 插入 admin 用户
        SysUser admin = new SysUser();
        admin.setUsername("admin");
        admin.setPassword(passwordEncoder.encode(adminPassword));
        admin.setNickname("管理员");
        admin.setStatus(1);
        userMapper.insert(admin);
        // 2. 插入 ADMIN 角色（若不存在）
        Integer roleCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sys_role WHERE role_code = 'ADMIN' AND deleted = 0",
                Integer.class);
        Long roleId;
        if (roleCount != null && roleCount > 0) {
            roleId = jdbc.queryForObject(
                    "SELECT id FROM sys_role WHERE role_code = 'ADMIN' AND deleted = 0",
                    Long.class);
        } else {
            jdbc.update("INSERT INTO sys_role (role_code, role_name, deleted, created_at) VALUES ('ADMIN', '管理员', 0, NOW())");
            roleId = jdbc.queryForObject("SELECT id FROM sys_role WHERE role_code = 'ADMIN' AND deleted = 0", Long.class);
        }
        // 3. 关联 admin 用户与 ADMIN 角色
        jdbc.update(
                "INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                admin.getId(), roleId);
        log.info("admin 账号初始化完成（userId={}, roleId={}）", admin.getId(), roleId);
    }
}
