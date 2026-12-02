package com.iqp.datasource.service;

import com.iqp.common.service.CryptoService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.iqp.common.db.DialectHints;
import com.iqp.datasource.entity.DataSourceEntity;
import com.iqp.datasource.mapper.DataSourceMapper;
/**
 * 动态数据源连接池管理（HikariCP，按数据源隔离）。
 * 只读保护：readOnly + connectTimeout + maxLifetime。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DynamicDataSourceManager {

    private final DataSourceMapper dataSourceMapper;
    private final CryptoService cryptoService;

    private final Map<Long, HikariDataSource> pools = new ConcurrentHashMap<>();

    public HikariDataSource get(Long datasourceId) {
        return pools.computeIfAbsent(datasourceId, this::create);
    }

    public void close(Long datasourceId) {
        HikariDataSource pool = pools.remove(datasourceId);
        if (pool != null) {
            pool.close();
            log.info("数据源连接池已关闭: {}", datasourceId);
        }
    }

    public void closeAll() {
        pools.forEach((id, pool) -> pool.close());
        pools.clear();
    }

    private HikariDataSource create(Long datasourceId) {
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
        config.setMaximumPoolSize(ds.getPoolMaxSize() != null ? ds.getPoolMaxSize() : 10);
        config.setMinimumIdle(1);
        config.setReadOnly(true);
        config.setConnectionTimeout(10_000);
        config.setMaxLifetime(1_800_000);
        config.setPoolName("iqp-ds-" + datasourceId);
        config.addDataSourceProperty("connectTimeout", "10");
        return new HikariDataSource(config);
    }

    public static String buildJdbcUrl(String dbType, String host, Integer port, String databaseName, String jdbcParams) {
        String base = com.iqp.common.db.DialectHints.jdbcProtocol(dbType)
                + host + ":" + port + "/" + databaseName;
        if (jdbcParams != null && !jdbcParams.isBlank()) {
            base += "?" + jdbcParams;
        }
        return base;
    }
}
