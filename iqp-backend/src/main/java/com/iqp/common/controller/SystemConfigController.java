package com.iqp.common.controller;

import org.springframework.security.access.prepost.PreAuthorize;
import com.iqp.common.api.R;
import com.iqp.common.exception.BizException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.List;

import com.iqp.common.entity.AppConfigEntity;
import com.iqp.common.service.AppConfigService;
@PreAuthorize("@authz.hasPermission('system:config')")
@RestController
@RequestMapping("/api/v1/configs")
@RequiredArgsConstructor
@Validated
public class SystemConfigController {

    private final AppConfigService appConfigService;

    @GetMapping
    public R<List<AppConfigEntity>> list() {
        return R.ok(appConfigService.listAll());
    }

    @Data
    public static class ConfigUpdateReq {
        @NotBlank(message = "配置值不能为空")
        private String value;
    }

    @PutMapping("/{key}")
    public R<Void> update(@PathVariable String key, @RequestBody @Valid ConfigUpdateReq req) {
        try {
            appConfigService.update(key, req.getValue());
        } catch (IllegalArgumentException e) {
            throw new BizException(404, e.getMessage());
        }
        return R.ok();
    }
}
