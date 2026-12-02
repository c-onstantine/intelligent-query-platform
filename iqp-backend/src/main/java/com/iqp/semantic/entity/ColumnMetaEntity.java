package com.iqp.semantic.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("column_meta")
public class ColumnMetaEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long tableMetaId;

    private String columnName;

    private String businessName;

    private String dataType;

    private String description;

    /** DIMENSION / MEASURE / TIME / ID */
    private String roleType;

    private Integer isPrimaryKey;

    /** JSON: [{"value":"1","label":"待支付"}] */
    private String enumDict;

    private Integer isTimeField;

    private String timeFormat;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
