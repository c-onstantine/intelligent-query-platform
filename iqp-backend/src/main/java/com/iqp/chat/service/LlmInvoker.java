package com.iqp.chat.service;

import com.iqp.llm.service.LlmClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import com.iqp.chat.support.TraceContext;
/**
 * LLM 调用统一入口：对话调用 + 埋点（成功/失败都记录，埋点异常不阻断主链路）。
 * 所有 LLM 步骤（INTENT / NL2SQL / SUMMARY / FORECAST）必须经此调用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmInvoker {

    private final LlmClient llmClient;
    private final LlmCallLogService llmCallLogService;

    public LlmClient.ChatResult call(TraceContext ctx, String step, String systemPrompt, String userPrompt) {
        long start = System.currentTimeMillis();
        LlmClient.ChatResult result = null;
        String error = null;
        try {
            result = llmClient.chat(systemPrompt, userPrompt);
            return result;
        } catch (RuntimeException e) {
            error = e.getMessage();
            throw e;
        } finally {
            record(ctx, step, systemPrompt, userPrompt, result, System.currentTimeMillis() - start, error);
        }
    }

    private static String sanitize(String prompt) {
        if (prompt == null) {
            return null;
        }
        String masked = prompt
                .replaceAll("(?i)(api[_-]?key|password|passwd|secret|token)\\s*[:=]\\s*[^\\s,;\\\"']+",
                        "$1=***")
                .replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "***@***");
        return masked.length() <= 8192 ? masked : masked.substring(0, 8192) + "\n...[truncated]";
    }

    private void record(TraceContext ctx, String step, String systemPrompt, String userPrompt,
                        LlmClient.ChatResult result, long elapsedMs, String error) {
        try {
            if (error == null) {
                llmCallLogService.success(ctx.getTraceId(), ctx.getMessageId(), ctx.getConversationId(),
                        ctx.getUserId(), step, sanitize(systemPrompt), sanitize(userPrompt), result, elapsedMs);
            } else {
                llmCallLogService.failure(ctx.getTraceId(), ctx.getMessageId(), ctx.getConversationId(),
                        ctx.getUserId(), step, sanitize(systemPrompt), sanitize(userPrompt), elapsedMs, error);
            }
        } catch (Exception e) {
            log.warn("埋点失败（不阻断主链路）: step={}, error={}", step, e.getMessage());
        }
    }
}