package com.iqp.security.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 数据源访问控制绑定：user_id / role_id 二选一。
 * 访问控制开启后，普通用户可见数据源 = 绑定白名单 ∩ 同工作空间。
 */
@Data
@TableName("data_permission_binding")
public class DataPermissionBindingEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;

    private Long roleId;

    private Long datasourceId;

    private LocalDateTime createdAt;
}
