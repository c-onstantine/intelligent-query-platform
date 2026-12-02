package com.iqp.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iqp.common.config.IqpProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * 问数结果短期缓存（Redis）：相同用户+数据源+问题命中缓存，跳过全链路。
 * 写入失败不阻断主链路；缓存读取异常回退为未命中。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CacheService {

    private static final String KEY_PREFIX = "iqp:chat:cache:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final IqpProperties properties;

    public boolean enabled() {
        return properties.getCache().isEnabled();
    }

    /** 查缓存：命中返回 AskResult，未命中返回 null */
    public ChatService.AskResult get(Long userId, Long datasourceId, String question) {
        if (!enabled()) {
            return null;
        }
        try {
            String json = redisTemplate.opsForValue().get(buildKey(userId, datasourceId, question));
            if (json == null || json.isBlank()) {
                return null;
            }
            Map<?, ?> node = objectMapper.readValue(json, Map.class);
            ChatService.AskResult result = objectMapper.convertValue(node, ChatService.AskResult.class);
            log.debug("问数缓存命中: user={}, ds={}, question={}", userId, datasourceId, question);
            return result;
        } catch (Exception e) {
            log.warn("缓存读取失败（回退未命中）: {}", e.getMessage());
            return null;
        }
    }

    /** 写缓存（失败不阻断） */
    public void put(Long userId, Long datasourceId, String question, ChatService.AskResult result) {
        if (!enabled() || result == null) {
            return;
        }
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("conversationId", result.getConversationId());
            payload.put("userMessageId", result.getUserMessageId());
            payload.put("assistantMessageId", result.getAssistantMessageId());
            payload.put("traceId", result.getTraceId());
            payload.put("rewrittenQuestion", result.getRewrittenQuestion());
            payload.put("intent", result.getIntent());
            payload.put("routeChannel", result.getRouteChannel());
            payload.put("datasourceId", result.getDatasourceId());
            payload.put("sqlText", result.getSqlText());
            payload.put("resultColumns", result.getResultColumns());
            payload.put("resultRows", result.getResultRows());
            payload.put("rowCount", result.getRowCount());
            payload.put("summary", result.getSummary());
            payload.put("chart", result.getChart());
            payload.put("suggestions", result.getSuggestions());
            payload.put("clarification", result.getClarification());
            payload.put("clarificationOptions", result.getClarificationOptions());
            payload.put("elapsedMs", result.getElapsedMs());
            payload.put("matchedMetricId", result.getMatchedMetricId());
            payload.put("matchedMetricName", result.getMatchedMetricName());
            payload.put("queryDimensions", result.getQueryDimensions());
            payload.put("queryFilters", result.getQueryFilters());
            payload.put("comparison", result.getComparison());
            payload.put("predictionHorizonDays", result.getPredictionHorizonDays());
            String json = objectMapper.writeValueAsString(payload);
            redisTemplate.opsForValue().set(buildKey(userId, datasourceId, question), json,
                    Duration.ofMinutes(properties.getCache().getTtlMinutes()));
        } catch (Exception e) {
            log.warn("缓存写入失败（不阻断）: {}", e.getMessage());
        }
    }

    private String buildKey(Long userId, Long datasourceId, String question) {
        return KEY_PREFIX + userId + ":" + (datasourceId == null ? "auto" : datasourceId)
                + ":" + Integer.toHexString(question.hashCode());
    }
}
