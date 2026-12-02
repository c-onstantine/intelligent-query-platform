package com.iqp.user.controller;

import com.iqp.common.api.R;
import com.iqp.common.service.AppConfigService;
import com.iqp.security.service.AuditLogService;
import com.iqp.security.service.AuthorizationService;
import com.iqp.security.service.JwtService;
import com.iqp.security.support.CurrentUser;
import com.iqp.security.service.MenuService;
import com.iqp.user.entity.SysUser;
import com.iqp.user.mapper.SysUserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.exception.BizException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
@Validated
public class AuthController {

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final MenuService menuService;
    private final AuthorizationService authorizationService;
    private final AppConfigService appConfigService;
    private final AuditLogService auditLogService;

    @Data
    public static class LoginReq {
        @NotBlank(message = "用户名不能为空")
        private String username;
        @NotBlank(message = "密码不能为空")
        private String password;
    }

    @PostMapping("/login")
    public R<Map<String, Object>> login(@RequestBody @Valid LoginReq req, HttpServletRequest request) {
        String ip = clientIp(request);
        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, req.getUsername()));
        if (user == null) {
            auditLogService.record(null, "LOGIN_FAIL", req.getUsername(), "用户不存在", ip);
            throw new BizException(401, "用户名或密码错误");
        }
        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(LocalDateTime.now())) {
            auditLogService.record(user.getId(), "LOGIN_LOCKED", req.getUsername(), "账号锁定中", ip);
            throw new BizException(429, "登录尝试过多，请稍后再试");
        }
        if (!passwordEncoder.matches(req.getPassword(), user.getPassword())) {
            recordFailure(user);
            auditLogService.record(user.getId(), "LOGIN_FAIL", req.getUsername(), "密码错误", ip);
            throw new BizException(401, "用户名或密码错误");
        }
        if (user.getStatus() != 1) {
            auditLogService.record(user.getId(), "LOGIN_FAIL", req.getUsername(), "账号禁用", ip);
            throw new BizException(403, "账号已被禁用");
        }
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        user.setLastLoginAt(LocalDateTime.now());
        userMapper.updateById(user);
        auditLogService.record(user.getId(), "LOGIN_SUCCESS", req.getUsername(), null, ip);

        Map<String, Object> result = new HashMap<>();
        result.put("token", jwtService.generate(user.getId(), user.getUsername(),
                user.getTokenVersion() == null ? 0 : user.getTokenVersion()));
        result.put("nickname", user.getNickname());
        result.put("username", user.getUsername());
        result.put("roles", userMapper.findRoleCodes(user.getId()));
        return R.ok(result);
    }

    private void recordFailure(SysUser user) {
        int max = Math.max(1, appConfigService.getInt("security.login.maxAttempts", 5));
        int lockMinutes = Math.max(1, appConfigService.getInt("security.login.lockMinutes", 15));
        int attempts = (user.getFailedAttempts() == null ? 0 : user.getFailedAttempts()) + 1;
        user.setFailedAttempts(attempts);
        if (attempts >= max) {
            user.setLockedUntil(LocalDateTime.now().plusMinutes(lockMinutes));
        }
        userMapper.updateById(user);
    }

    @GetMapping("/me")
    public R<Map<String, Object>> me() {
        Long userId = CurrentUser.require();
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException(401, "用户不存在");
        }
        Map<String, Object> result = new HashMap<>();
        result.put("id", user.getId());
        result.put("username", user.getUsername());
        result.put("nickname", user.getNickname());
        result.put("roles", userMapper.findRoleCodes(userId));
        return R.ok(result);
    }

    /** 当前用户可见菜单树（前端顶栏/侧边栏动态渲染） */
    @GetMapping("/menus")
    public R<List<MenuService.MenuNode>> menus() {
        Long userId = CurrentUser.require();
        if (authorizationService.isCurrentAdmin()) {
            return R.ok(menuService.fullMenuTree());
        }
        return R.ok(menuService.currentUserMenuTree(userId));
    }

    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
