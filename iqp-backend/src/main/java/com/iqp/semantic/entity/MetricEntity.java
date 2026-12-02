package com.iqp.semantic.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 统一指标（取代原子/派生/复合三层固化存储）。
 * 时间/过滤/分组/同环比为查询时参数，不进指标定义。
 */
@Data
@TableName("metric")
public class MetricEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 指标名（全局唯一） */
    private String name;

    private String label;

    private String description;

    /** SIMPLE / RATIO / DERIVED */
    private String metricType;

    /** SIMPLE/RATIO：所属模型 */
    private Long modelId;

    /** SIMPLE：引用度量名 */
    private String measureName;

    /** RATIO：分子度量名 */
    private String numeratorMeasure;

    /** RATIO：分母度量名（新版语义：引用指标名；旧版兼容：模型内度量名） */
    private String denominatorMeasure;

    /** RATIO：分子口径筛选器（JSON 数组，作用于分子指标底层度量） */
    private String numeratorFilters;

    /** RATIO：分母口径筛选器（JSON 数组，作用于分母指标底层度量） */
    private String denominatorFilters;

    /** DERIVED：表达式（引用其它指标名 + 四则运算） */
    private String expression;

    /** 指标级筛选器（口径固化，JSON 数组: [{"dim":"status","op":"=","value":"refunded"}]） */
    private String metricFilters;

    /** DERIVED：引用指标名列表（逗号分隔，保存时校验无环） */
    private String refMetricNames;

    private String owner;

    private String tags;

    private Integer enabled;

    private Integer version;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
