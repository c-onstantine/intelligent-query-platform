package com.iqp.chat.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iqp.common.config.IqpProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashMap;
import java.util.HexFormat;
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
        return get(userId, datasourceId, question, "");
    }

    /** contextSalt：上一轮用户问题，避免“那上个月呢”这类追问跨会话命中旧结果 */
    public ChatService.AskResult get(Long userId, Long datasourceId, String question, String contextSalt) {
        if (!enabled()) {
            return null;
        }
        try {
            String json = redisTemplate.opsForValue().get(buildKey(userId, datasourceId, question, contextSalt));
            if (json == null || json.isBlank()) {
                return null;
            }
            Map<?, ?> node = objectMapper.readValue(json, Map.class);
            ChatService.AskResult result = objectMapper.convertValue(node, ChatService.AskResult.class);
            result.setConversationId(null);
            result.setUserMessageId(null);
            result.setAssistantMessageId(null);
            result.setTraceId(null);
            result.setElapsedMs(0);
            log.debug("问数缓存命中: user={}, ds={}, question={}", userId, datasourceId, question);
            return result;
        } catch (Exception e) {
            log.warn("缓存读取失败（回退未命中）: {}", e.getMessage());
            return null;
        }
    }

    /** 写缓存（失败不阻断） */
    public void put(Long userId, Long datasourceId, String question, ChatService.AskResult result) {
        put(userId, datasourceId, question, "", result);
    }

    public void put(Long userId, Long datasourceId, String question, String contextSalt, ChatService.AskResult result) {
        if (!enabled() || result == null) {
            return;
        }
        try {
            Map<String, Object> payload = new HashMap<>();
            payload.put("rewrittenQuestion", result.getRewrittenQuestion());
            payload.put("intent", result.getIntent());
            payload.put("routeChannel", result.getRouteChannel());
            payload.put("datasourceId", result.getDatasourceId());
            payload.put("sqlText", result.getSqlText());
            payload.put("sqlParams", result.getSqlParams());
            payload.put("resultColumns", result.getResultColumns());
            payload.put("resultRows", result.getResultRows());
            payload.put("rowCount", result.getRowCount());
            payload.put("truncated", result.isTruncated());
            payload.put("summary", result.getSummary());
            payload.put("chart", result.getChart());
            payload.put("suggestions", result.getSuggestions());
            payload.put("clarification", result.getClarification());
            payload.put("clarificationOptions", result.getClarificationOptions());
            payload.put("matchedMetricId", result.getMatchedMetricId());
            payload.put("matchedMetricName", result.getMatchedMetricName());
            payload.put("queryDimensions", result.getQueryDimensions());
            payload.put("queryFilters", result.getQueryFilters());
            payload.put("comparison", result.getComparison());
            payload.put("predictionHorizonDays", result.getPredictionHorizonDays());
            String json = objectMapper.writeValueAsString(payload);
            redisTemplate.opsForValue().set(buildKey(userId, datasourceId, question, contextSalt), json,
                    Duration.ofMinutes(properties.getCache().getTtlMinutes()));
        } catch (Exception e) {
            log.warn("缓存写入失败（不阻断）: {}", e.getMessage());
        }
    }

    private String buildKey(Long userId, Long datasourceId, String question, String contextSalt) {
        return KEY_PREFIX + version() + ":" + userId + ":" + (datasourceId == null ? "auto" : datasourceId)
                + ":" + sha256(contextSalt == null ? "" : contextSalt) + ":" + sha256(question);
    }

    private String version() {
        try {
            String value = redisTemplate.opsForValue().get(KEY_PREFIX + "ver");
            return value == null ? "0" : value;
        } catch (Exception e) {
            return "0";
        }
    }

    /** 指标等语义变更后递增，使既有缓存整体失效（权限变更暂依赖 5 分钟 TTL） */
    public void bumpVersion() {
        try {
            redisTemplate.opsForValue().increment(KEY_PREFIX + "ver");
        } catch (Exception e) {
            log.warn("缓存版本自增失败: {}", e.getMessage());
        }
    }

    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
