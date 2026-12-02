package com.iqp.chat.support;

import com.iqp.common.config.IqpProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * 用户级并发限流：同一用户同时执行的问数链路不超过 iqp.sql.max-user-concurrent。
 * 进程内 Semaphore（单体部署），acquire 失败抛业务异常。
 */
@Component
@RequiredArgsConstructor
public class ConcurrencyLimiter {

    private final IqpProperties properties;
    private final ConcurrentHashMap<Long, Semaphore> userPermits = new ConcurrentHashMap<>();

    public boolean tryAcquire(Long userId) {
        int max = properties.getSql().getMaxUserConcurrent();
        if (max <= 0) {
            return true;
        }
        Semaphore permit = userPermits.computeIfAbsent(userId, k -> new Semaphore(max, true));
        return permit.tryAcquire();
    }

    public void release(Long userId) {
        int max = properties.getSql().getMaxUserConcurrent();
        if (max <= 0) {
            return;
        }
        Semaphore permit = userPermits.get(userId);
        if (permit != null) {
            permit.release();
        }
    }
}
