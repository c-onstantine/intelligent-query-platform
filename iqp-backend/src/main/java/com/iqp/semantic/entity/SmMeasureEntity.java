package com.iqp.semantic.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 模型度量：取代原子指标，聚合定义在模型上 */
@Data
@TableName("sm_measure")
public class SmMeasureEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long modelId;

    /** 度量名（模型内唯一） */
    private String name;

    private String label;

    private String description;

    /** SUM / COUNT / COUNT_DISTINCT / AVG / MAX / MIN / NONE */
    private String agg;

    private String columnName;

    private String unit;

    /** 不可加度量（如余额），字段预留，引擎暂不实现特殊逻辑 */
    private Integer nonAdditive;

    private String nonAdditiveDimension;

    /** LAST / FIRST */
    private String nonAdditiveMode;

    private LocalDateTime createdAt;
}
