package com.iqp.llm.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iqp.common.config.IqpProperties;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 自研 OpenAI 协议 LLM 客户端。
 * base-url / api-key / model 全部配置化（application.yml iqp.llm.*），
 * 可对接任意 OpenAI 兼容服务（GLM/DeepSeek/Qwen/vLLM 等）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmClient {

    private final IqpProperties properties;
    private final ObjectMapper objectMapper;

    private RestClient buildClient(IqpProperties.Llm cfg) {
        int timeoutMs = Math.max(1, cfg.getTimeoutSeconds()) * 1000;
        org.springframework.http.client.SimpleClientHttpRequestFactory factory =
                new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeoutMs);
        factory.setReadTimeout(timeoutMs);
        return RestClient.builder()
                .baseUrl(cfg.getBaseUrl())
                .requestFactory(factory)
                .defaultHeader("Authorization", "Bearer " + cfg.getApiKey())
                .defaultHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    private IqpProperties.Llm llmCfg() {
        return properties.getLlm();
    }

    @Data
    public static class Msg {
        private String role;
        private String content;

        public static Msg system(String content) {
            Msg m = new Msg();
            m.role = "system";
            m.content = content;
            return m;
        }

        public static Msg user(String content) {
            Msg m = new Msg();
            m.role = "user";
            m.content = content;
            return m;
        }

        public static Msg assistant(String content) {
            Msg m = new Msg();
            m.role = "assistant";
            m.content = content;
            return m;
        }
    }

    @Data
    public static class ChatResult {
        private String content;
        private int inputTokens;
        private int outputTokens;
    }

    /**
     * 非流式对话。systemPrompt 为空时仅发送 userPrompt。
     */
    public ChatResult chat(String systemPrompt, String userPrompt) {
        List<Msg> messages = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            messages.add(Msg.system(systemPrompt));
        }
        messages.add(Msg.user(userPrompt));
        return chat(messages);
    }

    public ChatResult chat(List<Msg> messages) {
        IqpProperties.Llm cfg = llmCfg();
        Map<String, Object> body = new HashMap<>();
        body.put("model", cfg.getModel());
        body.put("temperature", cfg.getTemperature());
        body.put("messages", messages);
        return doChat(buildClient(cfg), body, cfg);
    }

    private ChatResult doChat(RestClient client, Map<String, Object> body, IqpProperties.Llm cfg) {
        int retry = 0;
        RuntimeException last = null;
        while (retry <= cfg.getMaxRetry()) {
            try {
                String raw = client.post()
                        .uri(cfg.getBaseUrl().replaceAll("/+$", "") + "/chat/completions")
                        .body(body)
                        .retrieve()
                        .body(String.class);
                JsonNode root = objectMapper.readTree(raw);
                ChatResult result = new ChatResult();
                result.setContent(root.path("choices").path(0).path("message").path("content").asText());
                result.setInputTokens(root.path("usage").path("prompt_tokens").asInt());
                result.setOutputTokens(root.path("usage").path("completion_tokens").asInt());
                return result;
            } catch (org.springframework.web.client.RestClientResponseException e) {
                if (e.getStatusCode().is4xxClientError()) {
                    throw new IllegalStateException("LLM 请求被拒绝(" + e.getStatusCode().value()
                            + ")，不重试: " + e.getResponseBodyAsString(), e);
                }
                last = e;
                retry++;
                log.warn("LLM 调用失败, 重试 {}/{}: {}", retry, cfg.getMaxRetry(), e.getMessage());
            } catch (RuntimeException e) {
                last = e;
                retry++;
                log.warn("LLM 调用失败, 重试 {}/{}: {}", retry, cfg.getMaxRetry(), e.getMessage());
            } catch (Exception e) {
                throw new IllegalStateException("LLM 调用异常: " + e.getMessage(), e);
            }
        }
        throw last != null ? last : new IllegalStateException("LLM 调用失败");
    }

    /**
     * 文本向量化（OpenAI embeddings 协议）。
     */
    public float[] embedding(String text) {
        IqpProperties.Llm cfg = properties.getEmbedding();
        if (cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) {
            cfg = llmCfg();
        }
        Map<String, Object> body = new HashMap<>();
        body.put("model", cfg.getModel());
        body.put("input", text);
        try {
            String raw = buildClient(cfg).post()
                    .uri(cfg.getBaseUrl().replaceAll("/+$", "") + "/embeddings")
                    .body(body)
                    .retrieve()
                    .body(String.class);
            JsonNode arr = objectMapper.readTree(raw).path("data").path(0).path("embedding");
            float[] vector = new float[arr.size()];
            for (int i = 0; i < arr.size(); i++) {
                vector[i] = (float) arr.get(i).asDouble();
            }
            return vector;
        } catch (Exception e) {
            throw new IllegalStateException("embedding 调用异常: " + e.getMessage(), e);
        }
    }

    public Duration chatTimeout() {
        return Duration.ofSeconds(llmCfg().getTimeoutSeconds());
    }
}
