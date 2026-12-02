package com.iqp.security.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 行级权限（树形条件）：filter_tree 为 JSON 树（group/condition 嵌套），编译为 SQL WHERE 注入查询。
 * user_id 与 role_id 二选一：user 规则优先于 role 规则（用户有 user 规则时忽略其角色规则）。
 */
@Data
@TableName("row_permission")
public class RowPermissionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long datasourceId;

    private Long roleId;

    private Long userId;

    private String ruleName;

    private String filterTree;

    private Integer enabled;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
