package com.iqp.security.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 安全审计日志：登录、用户与权限变更。写入失败不阻断业务。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditLogService {

    private final JdbcTemplate jdbcTemplate;

    public void record(Long userId, String action, String resource, String detail, String ip) {
        try {
            jdbcTemplate.update("INSERT INTO audit_log (user_id, action, resource, detail, ip) VALUES (?, ?, ?, ?, ?)",
                    userId, action, resource, detail == null ? null : truncate(detail, 4000), ip);
        } catch (Exception e) {
            log.warn("审计日志写入失败: action={}, error={}", action, e.getMessage());
        }
    }

    private static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }
}
