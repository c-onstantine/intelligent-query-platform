package com.iqp.chat.service;

import com.iqp.llm.service.LlmClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import com.iqp.chat.entity.LlmCallLogEntity;
import com.iqp.chat.mapper.LlmCallLogMapper;
/**
 * LLM 调用埋点服务：任何失败不阻断主链路（catch-all + warn 日志）。
 * input_text 存储策略：system 摘要（前 200 字）+ 分隔线 + 完整 user prompt。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmCallLogService {

    private static final int SYSTEM_SUMMARY_LEN = 200;

    private final LlmCallLogMapper llmCallLogMapper;

    public void log(String traceId, Long messageId, Long conversationId, Long userId, String step,
                    String systemPrompt, String userPrompt, LlmClient.ChatResult result,
                    long elapsedMs, String status, String errorMsg) {
        try {
            LlmCallLogEntity entity = new LlmCallLogEntity();
            entity.setTraceId(traceId);
            entity.setMessageId(messageId);
            entity.setConversationId(conversationId);
            entity.setUserId(userId);
            entity.setStep(step);
            entity.setInputText(composeInput(systemPrompt, userPrompt));
            entity.setOutputText(result == null ? null : truncate(result.getContent()));
            entity.setInputTokens(result == null ? null : result.getInputTokens());
            entity.setOutputTokens(result == null ? null : result.getOutputTokens());
            entity.setElapsedMs(elapsedMs);
            entity.setStatus(status);
            entity.setErrorMsg(truncate(errorMsg));
            llmCallLogMapper.insert(entity);
        } catch (Exception e) {
            log.warn("LLM 调用日志写入失败（不阻断主链路）: step={}, traceId={}, error={}", step, traceId, e.getMessage());
        }
    }

    public void success(String traceId, Long messageId, Long conversationId, Long userId, String step,
                        String systemPrompt, String userPrompt, LlmClient.ChatResult result, long elapsedMs) {
        log(traceId, messageId, conversationId, userId, step, systemPrompt, userPrompt,
                result, elapsedMs, "SUCCESS", null);
    }

    public void failure(String traceId, Long messageId, Long conversationId, Long userId, String step,
                        String systemPrompt, String userPrompt, long elapsedMs, String errorMsg) {
        log(traceId, messageId, conversationId, userId, step, systemPrompt, userPrompt,
                null, elapsedMs, "ERROR", errorMsg);
    }

    private String composeInput(String systemPrompt, String userPrompt) {
        String sys = systemPrompt == null ? "" : systemPrompt;
        if (sys.length() > SYSTEM_SUMMARY_LEN) {
            sys = sys.substring(0, SYSTEM_SUMMARY_LEN) + "…";
        }
        return sys + "\n---USER---\n" + (userPrompt == null ? "" : userPrompt);
    }

    private String truncate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() > 16_000 ? text.substring(0, 16_000) + "…(截断)" : text;
    }
}
