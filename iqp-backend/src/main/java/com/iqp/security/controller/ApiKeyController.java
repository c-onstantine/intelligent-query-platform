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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import com.iqp.security.entity.ApiKeyEntity;
import com.iqp.security.filter.ApiKeyFilter;
import com.iqp.security.mapper.ApiKeyMapper;
/**
 * MCP API Key 管理：明文仅创建时返回一次。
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

    @GetMapping
    public R<List<ApiKeyEntity>> list() {
        return R.ok(apiKeyMapper.selectList(new LambdaQueryWrapper<ApiKeyEntity>()
                .orderByDesc(ApiKeyEntity::getId)));
    }

    @Data
    public static class CreateReq {
        @NotBlank(message = "名称不能为空")
        private String name;

        @NotNull(message = "绑定用户不能为空")
        private Long userId;
    }

    /** 创建 Key：明文一次性返回，DB 只存 SHA-256 */
    @PostMapping
    @Transactional
    public R<Map<String, Object>> create(@RequestBody @Valid CreateReq req) {
        byte[] random = new byte[KEY_RANDOM_BYTES];
        RANDOM.nextBytes(random);
        String plainKey = "iqp-" + HexFormat.of().formatHex(random);
        ApiKeyEntity entity = new ApiKeyEntity();
        entity.setName(req.getName().trim());
        entity.setUserId(req.getUserId());
        entity.setKeyPrefix(plainKey.substring(0, 8));
        entity.setKeyHash(ApiKeyFilter.sha256(plainKey));
        entity.setStatus(1);
        apiKeyMapper.insert(entity);
        Map<String, Object> out = new HashMap<>();
        out.put("id", entity.getId());
        out.put("name", entity.getName());
        out.put("userId", entity.getUserId());
        out.put("keyPrefix", entity.getKeyPrefix());
        out.put("apiKey", plainKey);
        return R.ok(out);
    }

    @PostMapping("/{id}/revoke")
    @Transactional
    public R<ApiKeyEntity> revoke(@PathVariable Long id) {
        ApiKeyEntity entity = require(id);
        entity.setStatus(0);
        apiKeyMapper.updateById(entity);
        return R.ok(entity);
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
}
