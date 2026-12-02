package com.iqp.semantic.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 语义模型：一个业务表对应一个模型，承载维度/度量/实体定义 */
@Data
@TableName("semantic_model")
public class SemanticModelEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long datasourceId;

    private Long tableMetaId;

    /** 模型名（全局唯一，查询引用用） */
    private String name;

    private String label;

    private String description;

    /** 主实体列（join key，如 order_id） */
    private String primaryEntity;

    /** 默认时间维度名（time spine 缺省） */
    private String defaultTimeDim;

    private Integer enabled;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
