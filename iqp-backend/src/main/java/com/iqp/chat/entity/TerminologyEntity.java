package com.iqp.chat.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 业务术语：主术语 + 同义词 + 口径说明（注入 LLM prompt 解释口径，同义词扩展召回）。
 * datasource_id 为 NULL 表示全局生效（所有数据源）。
 */
@Data
@TableName("terminology")
public class TerminologyEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long datasourceId;

    private String mainWord;

    private String synonyms;

    private String description;

    private Integer enabled;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
