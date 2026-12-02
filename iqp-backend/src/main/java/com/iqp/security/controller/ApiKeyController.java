package com.iqp.security.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import com.iqp.security.entity.ApiKeyEntity;
import com.iqp.security.filter.ApiKeyFilter;
import com.iqp.security.mapper.ApiKeyMapper;
import com.iqp.security.service.AuthorizationService;
import com.iqp.user.entity.SysUser;
import com.iqp.user.mapper.SysUserMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * MCP API Key 管理：明文仅创建时返回一次，列表只暴露前缀与状态。
 */
@PreAuthorize("@authz.hasPermission('system:mcp')")
@RestController
@RequestMapping("/api/v1/api-keys")
@RequiredArgsConstructor
@Validated
public class ApiKeyController {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int KEY_RANDOM_BYTES = 16;

    private final ApiKeyMapper apiKeyMapper;
    private final SysUserMapper userMapper;
    private final AuthorizationService authorizationService;

    @GetMapping
    public R<List<Map<String, Object>>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ApiKeyEntity entity : apiKeyMapper.selectList(new LambdaQueryWrapper<ApiKeyEntity>()
                .orderByDesc(ApiKeyEntity::getId))) {
            out.add(toView(entity));
        }
        return R.ok(out);
    }

    @Data
    public static class CreateReq {
        @NotBlank(message = "名称不能为空")
        private String name;

        @NotNull(message = "绑定用户不能为空")
        private Long userId;

        /** 为空表示永久有效 */
        private LocalDateTime expiresAt;
    }

    @PostMapping
    @Transactional
    public R<Map<String, Object>> create(@RequestBody @Valid CreateReq req) {
        SysUser user = userMapper.selectById(req.getUserId());
        if (user == null || (user.getStatus() != null && user.getStatus() != 1)) {
            throw new BizException(404, "绑定用户不存在或已禁用");
        }
        boolean targetAdmin = userMapper.findRoleCodes(req.getUserId()).stream()
                .anyMatch("ADMIN"::equalsIgnoreCase);
        if (targetAdmin && !authorizationService.isCurrentAdmin()) {
            throw new BizException(403, "只有管理员可以创建绑定管理员账号的 API Key");
        }
        if (req.getExpiresAt() != null && req.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new BizException("过期时间必须晚于当前时间");
        }
        byte[] random = new byte[KEY_RANDOM_BYTES];
        RANDOM.nextBytes(random);
        String plainKey = "iqp-" + HexFormat.of().formatHex(random);
        ApiKeyEntity entity = new ApiKeyEntity();
        entity.setName(req.getName().trim());
        entity.setUserId(req.getUserId());
        entity.setKeyPrefix(plainKey.substring(0, 8));
        entity.setKeyHash(ApiKeyFilter.sha256(plainKey));
        entity.setStatus(1);
        entity.setExpiresAt(req.getExpiresAt());
        apiKeyMapper.insert(entity);
        Map<String, Object> out = toView(entity);
        out.put("apiKey", plainKey);
        return R.ok(out);
    }

    @PostMapping("/{id}/revoke")
    @Transactional
    public R<Map<String, Object>> revoke(@PathVariable Long id) {
        ApiKeyEntity entity = require(id);
        entity.setStatus(0);
        apiKeyMapper.updateById(entity);
        return R.ok(toView(entity));
    }

    @DeleteMapping("/{id}")
    @Transactional
    public R<Void> delete(@PathVariable Long id) {
        require(id);
        apiKeyMapper.deleteById(id);
        return R.ok();
    }

    private ApiKeyEntity require(Long id) {
        ApiKeyEntity entity = apiKeyMapper.selectById(id);
        if (entity == null) {
            throw new BizException(404, "API Key 不存在");
        }
        return entity;
    }

    private static Map<String, Object> toView(ApiKeyEntity entity) {
        Map<String, Object> out = new HashMap<>();
        out.put("id", entity.getId());
        out.put("name", entity.getName());
        out.put("userId", entity.getUserId());
        out.put("keyPrefix", entity.getKeyPrefix());
        out.put("status", entity.getStatus());
        out.put("expiresAt", entity.getExpiresAt());
        out.put("lastUsedAt", entity.getLastUsedAt());
        out.put("createdAt", entity.getCreatedAt());
        out.put("expired", entity.getExpiresAt() != null
                && entity.getExpiresAt().isBefore(LocalDateTime.now()));
        return out;
    }
}
