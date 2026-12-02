package com.iqp.feedback.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("feedback")
public class FeedbackEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long messageId;

    private Long userId;

    /** 1 赞 / -1 踩 */
    private Integer rating;

    private String reason;

    private String comment;

    private LocalDateTime createdAt;
}
