package com.iqp.chat.support;

import lombok.Builder;
import lombok.Data;

/**
 * 全链路追踪上下文：一次用户提问对应一个 traceId，贯穿 LLM-1 → 路由 → 执行 → LLM-2。
 */
@Data
@Builder
public class TraceContext {

    private String traceId;

    private Long messageId;

    private Long conversationId;

    private Long userId;

    /** 语义层查询计划 JSON，写入 query_log.plan_json */
    private String planJson;
}
