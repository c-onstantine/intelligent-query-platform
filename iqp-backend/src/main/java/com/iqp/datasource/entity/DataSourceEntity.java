package com.iqp.datasource.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("datasource")
public class DataSourceEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    /** POSTGRES / MYSQL */
    private String dbType;

    private String host;

    private Integer port;

    private String databaseName;

    private String username;

    /** AES-GCM 加密存储 */
    private String password;

    private String jdbcParams;

    private Integer poolMaxSize;

    private Integer status;

    /** NULL = 全工作空间共享 */
    private Long workspaceId;

    private LocalDateTime lastSyncAt;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    private Long createdBy;
}
