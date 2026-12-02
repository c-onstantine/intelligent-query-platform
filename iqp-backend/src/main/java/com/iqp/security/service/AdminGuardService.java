package com.iqp.security.service;

import com.iqp.common.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** 防锁死校验：系统必须恒有至少一个启用的 ADMIN 用户 */
@Service
@RequiredArgsConstructor
public class AdminGuardService {

    private final JdbcTemplate jdbcTemplate;

    public void ensureAdminExists() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sys_user u "
                        + "JOIN sys_user_role ur ON ur.user_id = u.id "
                        + "JOIN sys_role r ON ur.role_id = r.id AND r.deleted = 0 "
                        + "WHERE r.role_code = 'ADMIN' AND u.status = 1 AND u.deleted = 0",
                Integer.class);
        if (count == null || count == 0) {
            throw new BizException("系统必须至少保留一个启用的 ADMIN 用户");
        }
    }
}
