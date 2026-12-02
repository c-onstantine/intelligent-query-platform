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

    /** 鍏ㄩ摼璺拷韪?ID锛堜竴娆℃彁闂疮绌?LLM-1 鈫?鎵ц 鈫?LLM-2锛?*/
    private String traceId;

    /** USER / ASSISTANT */
    private String role;

    /** 鏈潯娑堟伅瀹為檯浣跨敤鐨勬暟鎹簮锛堣嚜鍔ㄨ矾鐢辨椂鐢?LLM-1 閫夊畾锛?*/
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
    private String planJson;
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
