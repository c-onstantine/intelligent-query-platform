package com.iqp.chat.service;

import com.iqp.common.util.PgVectorLiteral;
import com.iqp.llm.service.LlmClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 向量化入库服务：表/字段/指标 embedding 维护（pgvector）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmbeddingService {

    private final LlmClient llmClient;
    private final JdbcTemplate jdbcTemplate;

    public void upsert(String refType, Long refId, Long datasourceId, String content) {
        if (content == null || content.isBlank()) {
            return;
        }
        float[] vector = llmClient.embedding(content);
        String vectorStr = PgVectorLiteral.of(vector);
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM embedding WHERE ref_type = ? AND ref_id = ?",
                Integer.class, refType, refId);
        if (count != null && count > 0) {
            jdbcTemplate.update(
                    "UPDATE embedding SET content = ?, embedding = ?::vector, datasource_id = ? WHERE ref_type = ? AND ref_id = ?",
                    content, vectorStr, datasourceId, refType, refId);
        } else {
            jdbcTemplate.update(
                    "INSERT INTO embedding (ref_type, ref_id, datasource_id, content, embedding) VALUES (?, ?, ?, ?, ?::vector)",
                    refType, refId, datasourceId, content, vectorStr);
        }
    }

    public void delete(String refType, Long refId) {
        jdbcTemplate.update("DELETE FROM embedding WHERE ref_type = ? AND ref_id = ?", refType, refId);
    }
}
