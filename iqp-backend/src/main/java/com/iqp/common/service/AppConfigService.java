package com.iqp.common.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.iqp.common.entity.AppConfigEntity;
import com.iqp.common.mapper.AppConfigMapper;
/**
 * 系统配置读取服务：app_config 表优先，miss 时返回调用方默认值。
 * 进程内缓存 60s，更新配置后主动失效。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AppConfigService {

    private static final long CACHE_TTL_MS = 60_000L;

    private final AppConfigMapper appConfigMapper;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    public String get(String key, String defaultValue) {
        CacheEntry entry = cache.get(key);
        if (entry != null && System.currentTimeMillis() - entry.loadedAt < CACHE_TTL_MS) {
            return entry.value != null ? entry.value : defaultValue;
        }
        String value = null;
        try {
            AppConfigEntity entity = appConfigMapper.selectById(key);
            if (entity != null && entity.getConfigValue() != null && !entity.getConfigValue().isBlank()) {
                value = entity.getConfigValue().trim();
            }
        } catch (Exception e) {
            log.warn("读取系统配置失败（用默认值兜底）: key={}, error={}", key, e.getMessage());
        }
        cache.put(key, new CacheEntry(System.currentTimeMillis(), value));
        return value != null ? value : defaultValue;
    }

    public int getInt(String key, int defaultValue) {
        try {
            return Integer.parseInt(get(key, String.valueOf(defaultValue)));
        } catch (NumberFormatException e) {
            log.warn("系统配置非法整数，使用默认值: key={}, default={}", key, defaultValue);
            return defaultValue;
        }
    }

    public boolean getBool(String key, boolean defaultValue) {
        String raw = get(key, String.valueOf(defaultValue));
        return "true".equalsIgnoreCase(raw) || "1".equals(raw) || "yes".equalsIgnoreCase(raw);
    }

    public double getDouble(String key, double defaultValue) {
        try {
            return Double.parseDouble(get(key, String.valueOf(defaultValue)));
        } catch (NumberFormatException e) {
            log.warn("系统配置非法浮点数，使用默认值: key={}, default={}", key, defaultValue);
            return defaultValue;
        }
    }

    public List<AppConfigEntity> listAll() {
        return appConfigMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<AppConfigEntity>()
                        .orderByAsc(AppConfigEntity::getConfigKey));
    }

    public void update(String key, String value) {
        AppConfigEntity entity = appConfigMapper.selectById(key);
        if (entity == null) {
            throw new IllegalArgumentException("配置项不存在: " + key);
        }
        entity.setConfigValue(value == null ? null : value.trim());
        entity.setUpdatedAt(LocalDateTime.now());
        appConfigMapper.updateById(entity);
        cache.remove(key);
    }

    private static final class CacheEntry {
        private final long loadedAt;
        private final String value;

        private CacheEntry(long loadedAt, String value) {
            this.loadedAt = loadedAt;
            this.value = value;
        }
    }
}
