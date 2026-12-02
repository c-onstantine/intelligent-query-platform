package com.iqp.user.controller;

import com.iqp.common.api.R;
import com.iqp.security.service.AuthorizationService;
import com.iqp.security.service.JwtService;
import com.iqp.security.support.CurrentUser;
import com.iqp.security.service.MenuService;
import com.iqp.user.entity.SysUser;
import com.iqp.user.mapper.SysUserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.exception.BizException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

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

    @Data
    public static class LoginReq {
        @NotBlank(message = "用户名不能为空")
        private String username;
        @NotBlank(message = "密码不能为空")
        private String password;
    }

    @PostMapping("/login")
    public R<Map<String, Object>> login(@RequestBody @Valid LoginReq req) {
        SysUser user = userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, req.getUsername()));
        if (user == null || !passwordEncoder.matches(req.getPassword(), user.getPassword())) {
            throw new BizException(401, "用户名或密码错误");
        }
        if (user.getStatus() != 1) {
            throw new BizException(403, "账号已被禁用");
        }
        Map<String, Object> result = new HashMap<>();
        result.put("token", jwtService.generate(user.getId(), user.getUsername()));
        result.put("nickname", user.getNickname());
        result.put("roles", userMapper.findRoleCodes(user.getId()));
        return R.ok(result);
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
}
