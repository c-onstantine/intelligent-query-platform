package com.iqp.insight.controller;

import com.iqp.common.api.R;
import com.iqp.insight.service.AttributionService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 指标波动归因入口：只做取数与分解，权限边界由数据源可见性 + SecurityQueryExecutor 保证。
 * 不额外挂 data:metric 功能权限，因为该能力同时服务于问数场景（问数本身即查询指标）。
 */
@RestController
@RequestMapping("/api/v1/insights")
@RequiredArgsConstructor
public class AttributionController {

    private final AttributionService attributionService;

    @PostMapping("/attribute")
    public R<Map<String, Object>> attribute(@RequestBody AttributionService.AttributeRequest request) {
        return R.ok(attributionService.attribute(request));
    }
}