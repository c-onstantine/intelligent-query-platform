package com.iqp.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * LLM 调用日志：全链路可观测（每次 LLM 调用的输入/输出/tokens/耗时/错误）。
 * step: INTENT / NL2SQL / SUMMARY / FORECAST / RECOMMEND / MCP_QUERY
 */
@Data
@TableName("llm_call_log")
public class LlmCallLogEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String traceId;

    private Long messageId;

    private Long conversationId;

    private Long userId;

    private String step;

    private String model;

    private String inputText;

    private String outputText;

    private Integer inputTokens;

    private Integer outputTokens;

    private Long elapsedMs;

    private String status;

    private String errorMsg;

    private LocalDateTime createdAt;
}
