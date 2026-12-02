package com.iqp.share.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 免登录分享链接：读取时以创建人身份重跑消息 SQL（权限快照），不存明文结果。
 */
@Data
@TableName("share_link")
public class ShareLinkEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String token;

    private Long messageId;

    private Long userId;

    private LocalDateTime expiresAt;

    private Long viewCount;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;
}
