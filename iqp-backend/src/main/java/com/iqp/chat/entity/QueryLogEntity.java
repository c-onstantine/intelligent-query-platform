package com.iqp.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("query_log")
public class QueryLogEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String traceId;

    private Long userId;

    private Long conversationId;

    private Long messageId;

    private Long datasourceId;

    private String routeChannel;

    private String sqlText;

    private Long rowCount;

    private Long elapsedMs;

    private String status;

    private String errorMsg;

    private String planJson;

    private LocalDateTime createdAt;
}
