package com.iqp.common.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("app_config")
public class AppConfigEntity {

    @TableId
    private String configKey;

    private String configValue;

    private String description;

    private LocalDateTime updatedAt;
}
