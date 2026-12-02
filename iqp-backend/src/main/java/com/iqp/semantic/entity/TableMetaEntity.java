package com.iqp.semantic.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("table_meta")
public class TableMetaEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long datasourceId;

    private String schemaName;

    private String tableName;

    private String businessName;

    private String description;

    private String topic;

    private String tags;

    private Integer chatEnabled;

    private Integer synced;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
