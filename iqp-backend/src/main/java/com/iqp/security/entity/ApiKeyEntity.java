package com.iqp.security.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

import com.iqp.security.service.SecurityQueryExecutor;
/**
 * MCP API Key：明文仅创建时返回一次，DB 只存 SHA-256；
 * user_id 绑定执行身份（MCP 查询按该用户权限走 SecurityQueryExecutor）。
 */
@Data
@TableName("api_key")
public class ApiKeyEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    private Long userId;

    private String keyPrefix;

    private String keyHash;

    private Integer status;

    private LocalDateTime lastUsedAt;

    private LocalDateTime expiresAt;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;
}
