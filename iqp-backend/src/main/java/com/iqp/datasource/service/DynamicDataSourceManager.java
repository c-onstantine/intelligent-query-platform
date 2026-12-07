package com.iqp.datasource.service;

import com.iqp.common.service.AppConfigService;
import com.iqp.common.service.CryptoService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.iqp.datasource.entity.DataSourceEntity;
import com.iqp.datasource.mapper.DataSourceMapper;

/**
 * 动态数据源连接池管理（HikariCP，按数据源隔离）。
 * 只读保护 + 池数量上限 + 引用计数延迟关闭，避免查询过程中被关闭。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DynamicDataSourceManager {

    private final DataSourceMapper dataSourceMapper;
    private final CryptoService cryptoService;
    private final AppConfigService appConfigService;

    private static final class PoolRef {
        final HikariDataSource pool;
        final AtomicInteger refs = new AtomicInteger();
        volatile boolean closing;
        volatile long lastAccess = System.currentTimeMillis();

        PoolRef(HikariDataSource pool) {
            this.pool = pool;
        }

        void touch() {
            lastAccess = System.currentTimeMillis();
        }
    }

    private final Map<Long, PoolRef> pools = new ConcurrentHashMap<>();

    public HikariDataSource get(Long datasourceId) {
        PoolRef ref = pools.computeIfAbsent(datasourceId, this::create);
        ref.touch();
        return ref.pool;
    }

    /** 查询期间持有引用，close 时延迟到引用归零再真正关闭。 */
    public HikariDataSource lease(Long datasourceId) {
        PoolRef ref = pools.computeIfAbsent(datasourceId, this::create);
        ref.refs.incrementAndGet();
        ref.touch();
        return ref.pool;
    }

    public void release(Long datasourceId) {
        PoolRef ref = pools.get(datasourceId);
        if (ref == null) {
            return;
        }
        int remaining = ref.refs.decrementAndGet();
        if (ref.closing && remaining <= 0) {
            closePool(datasourceId, ref);
        }
    }

    public void close(Long datasourceId) {
        PoolRef ref = pools.remove(datasourceId);
        if (ref == null) {
            return;
        }
        if (ref.refs.get() > 0) {
            ref.closing = true;
            log.info("数据源连接池标记关闭，等待在途查询结束: {}", datasourceId);
        } else {
            closePool(datasourceId, ref);
        }
    }

    public void closeAll() {
        pools.keySet().forEach(this::close);
    }

    private void closePool(Long datasourceId, PoolRef ref) {
        try {
            ref.pool.close();
            log.info("数据源连接池已关闭: {}", datasourceId);
        } catch (Exception e) {
            log.warn("关闭数据源连接池失败: {}, error={}", datasourceId, e.getMessage());
        }
    }

    private PoolRef create(Long datasourceId) {
        evictIfNeeded();
        DataSourceEntity ds = dataSourceMapper.selectById(datasourceId);
        if (ds == null) {
            throw new IllegalArgumentException("数据源不存在: " + datasourceId);
        }
        if (ds.getStatus() != 1) {
            throw new IllegalStateException("数据源已停用: " + ds.getName());
        }
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(buildJdbcUrl(ds.getDbType(), ds.getHost(), ds.getPort(), ds.getDatabaseName(), ds.getJdbcParams()));
        config.setUsername(ds.getUsername());
        config.setPassword(cryptoService.decrypt(ds.getPassword()));
        int perPoolCap = Math.max(1, appConfigService.getInt("pool.maxPerDatasource", 20));
        int configured = ds.getPoolMaxSize() == null ? 10 : ds.getPoolMaxSize();
        config.setMaximumPoolSize(Math.min(perPoolCap, Math.max(1, configured)));
        config.setMinimumIdle(1);
        config.setReadOnly(true);
        config.setConnectionTimeout(10_000);
        config.setIdleTimeout(300_000);
        config.setMaxLifetime(1_800_000);
        config.setPoolName("iqp-ds-" + datasourceId);
        config.addDataSourceProperty("connectTimeout", "10");
        return new PoolRef(new HikariDataSource(config));
    }

    /** 全局池数量上限：优先淘汰最久未使用且无在途查询的池。 */
    private void evictIfNeeded() {
        int maxTotal = Math.max(1, appConfigService.getInt("pool.maxTotalPools", 20));
        if (pools.size() < maxTotal) {
            return;
        }
        pools.entrySet().stream()
                .filter(e -> e.getValue().refs.get() == 0)
                .min(Comparator.comparingLong(e -> e.getValue().lastAccess))
                .ifPresent(e -> close(e.getKey()));
        if (pools.size() >= maxTotal) {
            throw new IllegalStateException("连接池数量已达上限 " + maxTotal + "，请关闭闲置数据源或调大 pool.maxTotalPools");
        }
    }

    public static String buildJdbcUrl(String dbType, String host, Integer port, String databaseName, String jdbcParams) {
        String base = com.iqp.common.db.DialectHints.jdbcProtocol(dbType)
                + host + ":" + port + "/" + databaseName;
        if (jdbcParams != null && !jdbcParams.isBlank()) {
            String params = jdbcParams.startsWith("?") ? jdbcParams.substring(1) : jdbcParams;
            base += "?" + params;
        }
        return base;
    }
}
