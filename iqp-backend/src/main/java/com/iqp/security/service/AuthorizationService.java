package com.iqp.security.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.iqp.security.support.CurrentUser;
/**
 * 功能权限判断（RBAC）：@PreAuthorize("@authz.hasPermission('data:datasource')")。
 * ADMIN 直通；其余查 角色->菜单 的 permission_key 集合，进程内 60s 缓存，授权数据变更时全量失效。
 */
@Slf4j
@Component("authz")
@RequiredArgsConstructor
public class AuthorizationService {

    private static final long CACHE_TTL_MS = 60_000L;

    private final JdbcTemplate jdbcTemplate;
    private final Map<Long, CacheEntry> cache = new ConcurrentHashMap<>();

    public boolean hasPermission(String permissionKey) {
        if (isCurrentAdmin()) {
            return true;
        }
        Long userId = CurrentUser.get();
        if (userId == null) {
            return false;
        }
        return permissionSet(userId).contains(permissionKey);
    }

    public boolean isCurrentAdmin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    /** 当前用户权限键集合（非 ADMIN） */
    public Set<String> permissionSet(Long userId) {
        CacheEntry entry = cache.get(userId);
        long now = System.currentTimeMillis();
        if (entry != null && now - entry.loadedAt < CACHE_TTL_MS) {
            return entry.permissions;
        }
        Set<String> permissions = new HashSet<>(jdbcTemplate.queryForList(
                "SELECT DISTINCT m.permission_key FROM sys_role_menu rm "
                        + "JOIN sys_menu m ON rm.menu_id = m.id AND m.deleted = 0 "
                        + "JOIN sys_role r ON rm.role_id = r.id AND r.deleted = 0 "
                        + "WHERE rm.role_id IN (SELECT role_id FROM sys_user_role WHERE user_id = ?) "
                        + "AND m.permission_key IS NOT NULL",
                String.class, userId));
        cache.put(userId, new CacheEntry(now, permissions));
        return permissions;
    }

    /** 授权数据（用户角色/角色菜单/角色删除/用户禁用）变更后调用：全量失效，单体部署无跨实例问题 */
    public void evictAll() {
        cache.clear();
    }

    private static final class CacheEntry {
        private final long loadedAt;
        private final Set<String> permissions;

        private CacheEntry(long loadedAt, Set<String> permissions) {
            this.loadedAt = loadedAt;
            this.permissions = permissions;
        }
    }
}
