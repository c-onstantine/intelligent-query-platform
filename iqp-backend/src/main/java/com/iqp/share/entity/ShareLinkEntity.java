package com.iqp.share.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 鍏嶇櫥褰曞垎浜摼鎺ワ細璇诲彇鏃朵互鍒涘缓浜鸿韩浠介噸璺戞秷鎭?SQL锛堟潈闄愬揩鐓э級锛屼笉瀛樻槑鏂囩粨鏋溿€?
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
    private LocalDateTime revokedAt;
    private Long viewCount;

    @TableLogic
    private Integer deleted;

    private LocalDateTime createdAt;
}
