package com.iqp.feedback.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("evaluation_case")
public class EvaluationCaseEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String question;

    private String expectedSql;

    private String actualSql;

    private Long sourceMessageId;

    /** PENDING / ANNOTATED / RESOLVED */
    private String status;

    private Long datasourceId;

    /** BAD_CASE / GOLDEN */
    private String caseType;

    private Long annotatedBy;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
