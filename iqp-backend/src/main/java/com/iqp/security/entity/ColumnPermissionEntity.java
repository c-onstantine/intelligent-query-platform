package com.iqp.security.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 列级权限：action = MASK（脱敏，保留首尾各1字符）/ DENY（隐藏，schema 注入与结果集均剔除）。
 */
@Data
@TableName("column_permission")
public class ColumnPermissionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long datasourceId;

    private String tableName;

    private String columnName;

    private Long roleId;

    private Long userId;

    private String action;

    private Integer enabled;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
