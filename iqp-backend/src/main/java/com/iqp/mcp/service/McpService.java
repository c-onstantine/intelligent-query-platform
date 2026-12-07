package com.iqp.mcp.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iqp.chat.service.ChatService;
import com.iqp.chat.service.LlmCallLogService;
import com.iqp.common.exception.BizException;
import com.iqp.datasource.mapper.DataSourceMapper;
import com.iqp.semantic.entity.MetricEntity;
import com.iqp.semantic.entity.SemanticModelEntity;
import com.iqp.semantic.mapper.MetricMapper;
import com.iqp.semantic.mapper.SemanticModelMapper;
import com.iqp.security.service.PermissionService;
import com.iqp.security.support.CurrentUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;

import com.iqp.security.filter.ApiKeyFilter;
/**
 * MCP 协议子集自实现（JSON-RPC 2.0 over HTTP POST）：
 * initialize / tools/list / tools/call（iqp_query、iqp_list_metrics）。
 * 认证由 ApiKeyFilter 完成（X-API-Key），以 Key 绑定用户身份执行。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class McpService {

    private static final String PROTOCOL_VERSION = "2024-11-05";
    private static final int MARKDOWN_MAX_ROWS = 50;

    private final ChatService chatService;
    private final MetricMapper metricMapper;
    private final SemanticModelMapper modelMapper;
    private final DataSourceMapper dataSourceMapper;
    private final PermissionService permissionService;
    private final LlmCallLogService llmCallLogService;

    public Map<String, Object> handle(Map<String, Object> request) {
        if (request == null) {
            return error(null, -32600, "Invalid Request");
        }
        Object id = request.get("id");
        String method = (String) request.get("method");
        if (method == null || method.isBlank()) {
            return error(id, -32600, "Invalid Request: missing method");
        }
        try {
            return switch (method) {
                case "initialize" -> result(id, initialize());
                case "tools/list" -> result(id, toolsList());
                case "tools/call" -> result(id, toolsCall(asMap(request.get("params"))));
                default -> error(id, -32601, "Method not found: " + method);
            };
        } catch (BizException e) {
            return error(id, e.getCode(), e.getMessage());
        } catch (Exception e) {
            log.warn("MCP 调用异常: method={}, error={}", method, e.getMessage());
            return error(id, -32603, "Internal error: " + e.getMessage());
        }
    }

    private Map<String, Object> initialize() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("protocolVersion", PROTOCOL_VERSION);
        out.put("capabilities", Map.of("tools", Map.of()));
        out.put("serverInfo", Map.of("name", "iqp-mcp", "version", "1.0.0"));
        return out;
    }

    private Map<String, Object> toolsList() {
        Map<String, Object> iqpQuery = new LinkedHashMap<>();
        iqpQuery.put("name", "iqp_query");
        iqpQuery.put("description", "向智能问数平台提问，返回数据结论与结果表格（支持自然语言，自动路由数据源与语义指标/NL2SQL 双通道）");
        iqpQuery.put("inputSchema", Map.of(
                "type", "object",
                "properties", Map.of("question", Map.of(
                        "type", "string",
                        "description", "数据问题，如：近30天各区域销售额")),
                "required", List.of("question")));

        Map<String, Object> iqpListMetrics = new LinkedHashMap<>();
        iqpListMetrics.put("name", "iqp_list_metrics");
        iqpListMetrics.put("description", "列出问数平台已启用的指标目录（名称/口径说明）");
        iqpListMetrics.put("inputSchema", Map.of("type", "object", "properties", Map.of()));

        return Map.of("tools", List.of(iqpQuery, iqpListMetrics));
    }

    private Map<String, Object> toolsCall(Map<String, Object> params) {
        String name = (String) params.get("name");
        Map<String, Object> arguments = asMap(params.get("arguments"));
        if ("iqp_query".equals(name)) {
            return contentOf(callQuery(arguments));
        }
        if ("iqp_list_metrics".equals(name)) {
            return contentOf(listMetrics());
        }
        throw new BizException("未知工具: " + name);
    }

    /** 走 ChatService 完整链路（自动路由选数据源），MCP 入口埋点 step=MCP_QUERY */
    private String callQuery(Map<String, Object> arguments) {
        String question = (String) arguments.get("question");
        if (question == null || question.isBlank()) {
            throw new BizException("iqp_query 需要 question 参数");
        }
        Long userId = CurrentUser.require();
        String traceId = UUID.randomUUID().toString().replace("-", "");
        long start = System.currentTimeMillis();
        try {
            ChatService.AskResult r = chatService.ask(null, null, question.trim());
            String content = renderQueryResult(r);
            llmCallLogService.log(traceId, r.getUserMessageId(), r.getConversationId(), userId,
                    "MCP_QUERY", null, question, null,
                    System.currentTimeMillis() - start, "SUCCESS", null);
            return content;
        } catch (RuntimeException e) {
            llmCallLogService.log(traceId, null, null, userId,
                    "MCP_QUERY", null, question, null,
                    System.currentTimeMillis() - start, "ERROR", e.getMessage());
            throw e;
        }
    }

    /** 结论 + markdown 表格（前 50 行） */
    private String renderQueryResult(ChatService.AskResult r) {
        StringBuilder sb = new StringBuilder();
        if (r.getSummary() != null) {
            sb.append(r.getSummary()).append("\n\n");
        }
        if (r.getClarification() != null) {
            sb.append(r.getClarification());
            if (!r.getClarificationOptions().isEmpty()) {
                sb.append("\n可选：").append(String.join(" / ", r.getClarificationOptions()));
            }
            return sb.toString();
        }
        List<String> columns = r.getResultColumns();
        if (columns == null || columns.isEmpty()) {
            return sb.append("（无数据）").toString();
        }
        StringJoiner header = new StringJoiner(" | ");
        columns.forEach(header::add);
        sb.append("| ").append(header).append(" |\n");
        StringJoiner sep = new StringJoiner("-", "|", "|");
        for (int i = 0; i < columns.size(); i++) {
            sep.add("-");
        }
        sb.append(sep).append(" |\n");
        List<Map<String, Object>> rows = r.getResultRows() == null ? List.of() : r.getResultRows();
        for (Map<String, Object> row : rows.subList(0, Math.min(rows.size(), MARKDOWN_MAX_ROWS))) {
            StringJoiner line = new StringJoiner(" | ");
            for (String c : columns) {
                Object v = row.get(c);
                line.add(v == null ? "" : String.valueOf(v));
            }
            sb.append("| ").append(line).append(" |\n");
        }
        if (rows.size() > MARKDOWN_MAX_ROWS) {
            sb.append("\n（仅展示前 ").append(MARKDOWN_MAX_ROWS).append(" 行，共 ").append(rows.size()).append(" 行）");
        }
        return sb.toString();
    }

    /** 指标目录：按 API Key 绑定用户可见数据源过滤（优先用指标已存的归属，老数据走模型 → 数据源） */
    private String listMetrics() {
        List<MetricEntity> metrics = metricMapper.selectList(new LambdaQueryWrapper<MetricEntity>()
                .eq(MetricEntity::getEnabled, 1)
                .orderByAsc(MetricEntity::getName));
        java.util.Set<Long> visible = permissionService.visibleDatasourceIds(CurrentUser.get());
        java.util.Set<Long> metricModelIds = metrics.stream()
                .map(MetricEntity::getModelId).filter(java.util.Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        java.util.Map<Long, Long> modelDs = new java.util.HashMap<>();
        if (!metricModelIds.isEmpty()) {
            for (SemanticModelEntity model : modelMapper.selectBatchIds(metricModelIds)) {
                modelDs.put(model.getId(), model.getDatasourceId());
            }
        }
        java.util.Map<Long, String> dsNames = new java.util.HashMap<>();
        for (com.iqp.datasource.entity.DataSourceEntity ds : dataSourceMapper.selectList(null)) {
            dsNames.put(ds.getId(), ds.getName());
        }
        metrics = metrics.stream()
                .filter(m -> {
                    Long dsId = m.getDatasourceId() != null ? m.getDatasourceId() : modelDs.get(m.getModelId());
                    return dsId != null && (visible == null || visible.contains(dsId));
                })
                .toList();
        if (metrics.isEmpty()) {
            return "（暂无可见的启用指标）";
        }
        long duplicateNames = metrics.stream().map(MetricEntity::getName).distinct().count();
        boolean hasDuplicateName = duplicateNames < metrics.size();
        StringBuilder sb = new StringBuilder("指标目录：\n");
        for (MetricEntity m : metrics) {
            sb.append("- ").append(m.getName()).append("（").append(m.getLabel()).append("）");
            if (hasDuplicateName && dsNames.containsKey(m.getDatasourceId())) {
                sb.append("［数据源：").append(dsNames.get(m.getDatasourceId())).append("］");
            }
            if (m.getDescription() != null && !m.getDescription().isBlank()) {
                sb.append("：").append(m.getDescription());
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static Map<String, Object> contentOf(String text) {
        Map<String, Object> content = new HashMap<>();
        content.put("type", "text");
        content.put("text", text);
        return Map.of("content", List.of(content));
    }

    private static Map<String, Object> result(Object id, Object result) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jsonrpc", "2.0");
        out.put("id", id);
        out.put("result", result);
        return out;
    }

    private static Map<String, Object> error(Object id, int code, String message) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jsonrpc", "2.0");
        out.put("id", id);
        out.put("error", Map.of("code", code, "message", message == null ? "" : message));
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : new HashMap<>();
    }
}
