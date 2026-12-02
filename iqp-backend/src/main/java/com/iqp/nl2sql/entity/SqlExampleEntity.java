package com.iqp.nl2sql.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * NL2SQL few-shot 示例（对标 SQLBot data_training）：
 * question 向量化（embedding ref_type=FEWSHOT），字面 + 向量双路召回注入 prompt。
 * source: MANUAL（人工录入）/ FROM_EVALUATION（GOLDEN 评测案例转入）。
 */
@Data
@TableName("sql_example")
public class SqlExampleEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long datasourceId;

    private String title;

    private String question;

    private String sqlText;

    private String status;

    private Integer priority;

    private String source;

    private Long refCaseId;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
