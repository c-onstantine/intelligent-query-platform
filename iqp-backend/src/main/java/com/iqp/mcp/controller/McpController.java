package com.iqp.mcp.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import com.iqp.mcp.service.McpService;
import com.iqp.security.filter.ApiKeyFilter;
/**
 * MCP 端点：POST /api/v1/mcp（JSON-RPC 2.0）。
 * 认证：X-API-Key（ApiKeyFilter），通过后以 Key 绑定用户身份执行。
 */
@RestController
@RequestMapping("/api/v1/mcp")
@RequiredArgsConstructor
public class McpController {

    private final McpService mcpService;

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> handle(@RequestBody Map<String, Object> request) {
        return mcpService.handle(request);
    }
}
