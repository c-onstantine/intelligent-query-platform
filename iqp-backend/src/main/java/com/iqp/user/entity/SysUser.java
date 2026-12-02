package com.iqp.user.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("sys_user")
public class SysUser {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String username;

    @com.fasterxml.jackson.annotation.JsonIgnore
    private String password;

    private String nickname;

    private String email;

    private Integer status;

    /** filter_tree 系统变量 ${user.department} 数据基础 */
    private String department;
    private Integer failedAttempts;
    private java.time.LocalDateTime lockedUntil;
    private Integer tokenVersion;
    private java.time.LocalDateTime lastLoginAt;
    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
