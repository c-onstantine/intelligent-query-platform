package com.iqp.feedback.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("evaluation_run")
public class EvaluationRunEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runBy;

    private Integer total;

    private Integer passed;

    private Integer failed;

    private Double accuracy;

    private String details;

    private LocalDateTime createdAt;
}
