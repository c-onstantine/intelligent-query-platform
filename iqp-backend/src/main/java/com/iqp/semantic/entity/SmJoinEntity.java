package com.iqp.semantic.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** 模型关联：两个模型间的 join 边，查询引擎 BFS 构建多表 join 图 */
@Data
@TableName("sm_join")
public class SmJoinEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long leftModelId;

    private Long rightModelId;

    private String leftColumn;

    private String rightColumn;

    /** LEFT / INNER */
    private String joinType;

    /** MANY_TO_ONE / ONE_TO_MANY / ONE_TO_ONE（左模型 → 右模型） */
    private String relationship;

    private LocalDateTime createdAt;
}
