package com.iqp.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("message")
public class MessageEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long conversationId;

    /** 全链路追踪 ID（一次提问贯穿 LLM-1 → 执行 → LLM-2） */
    private String traceId;

    /** USER / ASSISTANT */
    private String role;

    /** 本条消息实际使用的数据源（自动路由时由 LLM-1 选定） */
    private Long datasourceId;

    private String question;

    private String rewrittenQuestion;

    private String intent;

    private String routeChannel;

    private Long matchedMetricId;

    private String sqlText;

    private String sqlParams;

    private String resultColumns;

    private String resultRows;

    private Long rowCount;

    private Boolean truncated;

    private String summary;

    private String chartConfig;

    private String suggestions;

    private String clarifyOptions;

    private String clarifyAnswer;

    private String errorMsg;

    private Integer llmInputTokens;

    private Integer llmOutputTokens;

    private Long elapsedMs;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;
}
