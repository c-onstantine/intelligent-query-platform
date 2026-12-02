package com.iqp.semantic.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 模型维度：分组/过滤字段 */
@Data
@TableName("sm_dimension")
public class SmDimensionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long modelId;

    /** 维度名（模型内唯一） */
    private String name;

    private String label;

    private String columnName;

    /** CATEGORICAL / TIME */
    private String dimType;

    private String enumDict;

    private LocalDateTime createdAt;
}
