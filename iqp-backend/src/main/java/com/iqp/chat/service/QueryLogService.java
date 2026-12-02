package com.iqp.chat.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import com.iqp.chat.entity.QueryLogEntity;
import com.iqp.chat.mapper.QueryLogMapper;
/**
 * 查询执行日志（query_log 表）：记录每次对目标库的 SQL 执行。
 * 写入失败不阻断主链路。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QueryLogService {

    private final QueryLogMapper queryLogMapper;

    public void record(String traceId, Long userId, Long conversationId, Long messageId,
                       Long datasourceId, String routeChannel, String sqlText,
                       Long rowCount, Long elapsedMs, String status, String errorMsg) {
        record(traceId, userId, conversationId, messageId, datasourceId, routeChannel, sqlText,
                rowCount, elapsedMs, status, errorMsg, null);
    }

    public void record(String traceId, Long userId, Long conversationId, Long messageId,
                       Long datasourceId, String routeChannel, String sqlText,
                       Long rowCount, Long elapsedMs, String status, String errorMsg, String planJson) {
        try {
            QueryLogEntity entity = new QueryLogEntity();
            entity.setTraceId(traceId);
            entity.setUserId(userId);
            entity.setConversationId(conversationId);
            entity.setMessageId(messageId);
            entity.setDatasourceId(datasourceId);
            entity.setRouteChannel(routeChannel);
            entity.setSqlText(sqlText);
            entity.setRowCount(rowCount);
            entity.setElapsedMs(elapsedMs);
            entity.setStatus(status);
            entity.setErrorMsg(errorMsg);
            entity.setPlanJson(planJson);
            queryLogMapper.insert(entity);
        } catch (Exception e) {
            log.warn("查询日志写入失败（不阻断主链路）: traceId={}, error={}", traceId, e.getMessage());
        }
    }
}
