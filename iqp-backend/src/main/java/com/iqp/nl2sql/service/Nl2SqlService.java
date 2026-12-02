package com.iqp.nl2sql.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iqp.chat.support.EmbedRefType;
import com.iqp.chat.service.LlmInvoker;
import com.iqp.chat.service.TerminologyService;
import com.iqp.chat.support.TraceContext;
import com.iqp.common.service.AppConfigService;
import com.iqp.common.config.IqpProperties;
import com.iqp.common.exception.BizException;
import com.iqp.common.util.LlmOutputs;
import com.iqp.common.util.PgVectorLiteral;
import com.iqp.datasource.entity.DataSourceEntity;
import com.iqp.datasource.mapper.DataSourceMapper;
import com.iqp.llm.service.LlmClient;
import com.iqp.semantic.entity.ColumnMetaEntity;
import com.iqp.semantic.entity.SemanticModelEntity;
import com.iqp.semantic.entity.SmJoinEntity;
import com.iqp.semantic.entity.TableMetaEntity;
import com.iqp.semantic.mapper.ColumnMetaMapper;
import com.iqp.semantic.mapper.SemanticModelMapper;
import com.iqp.semantic.mapper.SmJoinMapper;
import com.iqp.semantic.mapper.TableMetaMapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.iqp.common.db.DialectHints;
import com.iqp.nl2sql.entity.SqlExampleEntity;
import com.iqp.nl2sql.mapper.SqlExampleMapper;
/**
 * 自由 NL2SQL 通道（每步埋点，traceId 贯穿）：
 * 术语同义词扩展 → pgvector 表召回 → Golden few-shot 注入 → Prompt 组装（术语口径块）
 * → LLM 生成 → AST 校验（表名白名单 + 只读）→ 自修复重试。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Nl2SqlService {

    private final TableMetaMapper tableMetaMapper;
    private final ColumnMetaMapper columnMetaMapper;
    private final SemanticModelMapper modelMapper;
    private final SmJoinMapper joinMapper;
    private final DataSourceMapper dataSourceMapper;
    private final SqlExampleMapper sqlExampleMapper;
    private final LlmClient llmClient;
    private final SqlSecurityGate securityGate;
    private final ObjectMapper objectMapper;
    private final IqpProperties properties;
    private final JdbcTemplate platformJdbcTemplate;
    private final TerminologyService terminologyService;
    private final LlmInvoker llmInvoker;
    private final AppConfigService appConfigService;

    @Data
    public static class GenerationResult {
        private String sql;
        private List<Object> params = new ArrayList<>();
        private List<TableMetaEntity> usedTables = new ArrayList<>();
        private int fetchLimit;
        private int inputTokens;
        private int outputTokens;
    }

    public GenerationResult generate(TraceContext ctx, Long datasourceId, String question) {
        DataSourceEntity ds = dataSourceMapper.selectById(datasourceId);
        if (ds == null) {
            throw new BizException(404, "数据源不存在");
        }
        // 术语同义词扩展召回 query（"GMV"→同时召回"成交额"相关表）
        TerminologyService.Context termCtx = terminologyService.context(datasourceId, question);
        String recallQuestion = termCtx.expandedQuestion();
        float[] questionVector = null;
        try {
            questionVector = llmClient.embedding(recallQuestion);
        } catch (Exception e) {
            log.warn("Embedding 不可用，NL2SQL 降级为纯关键词召回: {}", e.getMessage());
        }
        List<TableMetaEntity> tables = retrieveTables(datasourceId, recallQuestion, questionVector);
        if (tables.isEmpty()) {
            throw new BizException("未召回到相关表，请检查表配置或问题相关性");
        }
        String schemaContext = buildSchemaContext(ds, tables);
        String dialectHint = com.iqp.common.db.DialectHints.hint(ds.getDbType());

        // 术语口径块注入（命中术语的说明）
        String termBlock = termCtx.promptBlock();

        String systemPrompt = "你是资深数据分析师，根据用户问题和数据库结构生成查询 SQL。\n" +
                "规则：\n" +
                "1. 只输出一条 SELECT 语句，不要任何解释文字\n" +
                "2. 只使用下方提供的表和字段，禁止编造\n" +
                "3. 相对时间基于当前日期计算为绝对时间区间\n" +
                "4. 查询结果按合理列名输出中文别名（用 AS）\n" +
                "5. 不使用分号结尾\n" +
                "6. 严格遵循目标库方言：" + dialectHint + "\n" +
                (termBlock.isBlank() ? "" : termBlock + "\n");

        // few-shot 示例：字面关键词 + 向量相似双路召回（topk=0 关闭注入）
        String fewShotBlock = buildFewShotBlock(datasourceId, question, questionVector);

        String userPrompt = "当前日期：" + java.time.LocalDate.now() + "\n\n" +
                fewShotBlock +
                "表结构：\n" + schemaContext + "\n\n" +
                "用户问题：" + question + "\n\nSQL：";

        LlmClient.ChatResult result = llmInvoker.call(ctx, "NL2SQL", systemPrompt, userPrompt);
        String sql = extractSql(result.getContent());

        GenerationResult gr = new GenerationResult();
        gr.setInputTokens(result.getInputTokens());
        gr.setOutputTokens(result.getOutputTokens());
        gr.setUsedTables(tables);

        // 表名白名单（数据范围硬边界：仅允许召回的 chat_enabled 表）
        Set<String> allowedTables = new HashSet<>();
        for (TableMetaEntity t : tables) {
            allowedTables.add(t.getTableName().toLowerCase());
            allowedTables.add((t.getSchemaName() + "." + t.getTableName()).toLowerCase());
        }

        // AST 校验 + 自修复重试
        int retry = 0;
        int maxRetry = properties.getLlm().getMaxRetry();
        while (true) {
            try {
                String safeSql = securityGate.sanitize(sql, allowedTables);
                com.iqp.nl2sql.support.RowLimitPlanner.Plan limited =
                        com.iqp.nl2sql.support.RowLimitPlanner.apply(safeSql, properties.getSql().getDetailRowLimit());
                gr.setSql(limited.sql());
                gr.setFetchLimit(limited.fetchLimit());
                return gr;
            } catch (BizException e) {
                if (retry >= maxRetry) {
                    throw new BizException("SQL 校验失败（已重试 " + retry + " 次）: " + e.getMessage());
                }
                retry++;
                String fixPrompt = "你生成的 SQL 未通过校验。\n错误: " + e.getMessage() +
                        "\n原 SQL:\n" + sql +
                        "\n请修正后重新输出修正后的完整 SELECT 语句，不要解释。";
                LlmClient.ChatResult fix = llmInvoker.call(ctx, "NL2SQL", systemPrompt, fixPrompt);
                sql = extractSql(fix.getContent());
                gr.setInputTokens(gr.getInputTokens() + fix.getInputTokens());
                gr.setOutputTokens(gr.getOutputTokens() + fix.getOutputTokens());
            }
        }
    }

    /** 混合表级召回（语义向量 + 精确关键词 → RRF 融合），top-K = iqp.retrieval.table-top-k */
    private List<TableMetaEntity> retrieveTables(Long datasourceId, String recallQuestion, float[] questionVector) {
        int topK = properties.getRetrieval().getTableTopK();
        // 1. 语义检索（pgvector 余弦相似度）
        List<Long> vectorIds = questionVector == null ? List.of() : vectorSearchTables(datasourceId, questionVector, topK);
        // 2. 精确检索（ILIKE 关键词匹配 business_name/description/topic/tags/table_name）
        List<Long> keywordIds = keywordSearchTables(datasourceId, recallQuestion, topK);
        // 3. RRF 融合
        List<Long> fusedIds = rrfFuseIds(vectorIds, keywordIds);
        if (fusedIds.isEmpty()) {
            log.info("表混合召回结果为空: datasourceId={}, question={}", datasourceId, recallQuestion);
            return List.of();
        }
        log.info("表混合召回: vector={}, keyword={}, fused={}, datasourceId={}, question={}",
                vectorIds.size(), keywordIds.size(), fusedIds.size(), datasourceId, recallQuestion);
        // 4. 加载表实体（仅 chat_enabled 表），按融合排名排序
        List<TableMetaEntity> tables = tableMetaMapper.selectList(new LambdaQueryWrapper<TableMetaEntity>()
                .in(TableMetaEntity::getId, fusedIds)
                .eq(TableMetaEntity::getChatEnabled, 1));
        Map<Long, TableMetaEntity> tableById = new HashMap<>();
        for (TableMetaEntity t : tables) {
            tableById.put(t.getId(), t);
        }
        List<TableMetaEntity> ordered = new ArrayList<>();
        for (Long id : fusedIds) {
            TableMetaEntity t = tableById.get(id);
            if (t != null) {
                ordered.add(t);
            }
        }
        return ordered;
    }

    /** 语义检索：pgvector 余弦相似度 top-K */
    private List<Long> vectorSearchTables(Long datasourceId, float[] questionVector, int topK) {
        String vectorStr = PgVectorLiteral.of(questionVector);
        return platformJdbcTemplate.queryForList(
                "SELECT ref_id FROM embedding " +
                        "WHERE ref_type = ? AND datasource_id = ? " +
                        "ORDER BY embedding <=> ?::vector LIMIT ?",
                Long.class, EmbedRefType.TABLE.name(), datasourceId, vectorStr, topK);
    }

    /** 精确检索：ILIKE 关键词匹配 table_meta 的 business_name/description/topic/tags/table_name，按命中数排序 top-K */
    private List<Long> keywordSearchTables(Long datasourceId, String question, int topK) {
        List<String> keywords = extractKeywords(question);
        if (keywords.isEmpty()) {
            return List.of();
        }
        List<String> conditions = new ArrayList<>();
        for (String kw : keywords) {
            String escaped = escapeLike(kw);
            conditions.add("(business_name ILIKE '%" + escaped + "%' OR description ILIKE '%" + escaped
                    + "%' OR topic ILIKE '%" + escaped + "%' OR tags ILIKE '%" + escaped
                    + "%' OR table_name ILIKE '%" + escaped + "%')");
        }
        List<TableMetaEntity> tables = tableMetaMapper.selectList(new LambdaQueryWrapper<TableMetaEntity>()
                .eq(TableMetaEntity::getDatasourceId, datasourceId)
                .eq(TableMetaEntity::getChatEnabled, 1)
                .apply(String.join(" OR ", conditions))
                .last("LIMIT 50"));
        // 按命中关键词数降序排序
        List<TableMetaEntity> scored = new ArrayList<>();
        for (TableMetaEntity t : tables) {
            int hitCount = countTableKeywordHits(t, keywords);
            if (hitCount > 0) {
                scored.add(t);
            }
        }
        scored.sort((a, b) -> Integer.compare(countTableKeywordHits(b, keywords), countTableKeywordHits(a, keywords)));
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < Math.min(topK, scored.size()); i++) {
            ids.add(scored.get(i).getId());
        }
        return ids;
    }

    /** RRF 融合（Reciprocal Rank Fusion）：score = Σ 1/(k + rank)，k=60 */
    private List<Long> rrfFuseIds(List<Long> vectorIds, List<Long> keywordIds) {
        int k = 60;
        Map<Long, Double> scores = new HashMap<>();
        for (int i = 0; i < vectorIds.size(); i++) {
            scores.merge(vectorIds.get(i), 1.0 / (k + i + 1), Double::sum);
        }
        for (int i = 0; i < keywordIds.size(); i++) {
            scores.merge(keywordIds.get(i), 1.0 / (k + i + 1), Double::sum);
        }
        return scores.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .limit(20)
                .map(Map.Entry::getKey)
                .collect(Collectors.toList());
    }

    private static int countTableKeywordHits(TableMetaEntity table, List<String> keywords) {
        String searchText = joinTableNonNull(table.getBusinessName(), table.getDescription(),
                table.getTopic(), table.getTags(), table.getTableName()).toLowerCase();
        int hits = 0;
        for (String kw : keywords) {
            if (searchText.contains(kw.toLowerCase())) {
                hits++;
            }
        }
        return hits;
    }

    private static String joinTableNonNull(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                if (sb.length() > 0) sb.append(" ");
                sb.append(p);
            }
        }
        return sb.toString();
    }

    /** few-shot 双路召回：字面关键词命中优先，向量相似补足（app_config 控制开关/阈值/条数） */
    private String buildFewShotBlock(Long datasourceId, String question, float[] questionVector) {
        int topk = appConfigService.getInt("nl2sql.fewshot.topk", 2);
        if (topk <= 0) {
            return "";
        }
        List<SqlExampleEntity> merged = new ArrayList<>();
        Set<Long> seen = new HashSet<>();

        // 字面路：question 关键词 ILIKE 命中（精确词优先，业务高频问法可靠命中）
        if (appConfigService.getBool("nl2sql.fewshot.literal-enabled", true)) {
            List<String> conditions = new ArrayList<>();
            for (String keyword : extractKeywords(question)) {
                conditions.add("question ILIKE '%" + escapeLike(keyword) + "%'");
            }
            if (!conditions.isEmpty()) {
                sqlExampleMapper.selectList(new LambdaQueryWrapper<SqlExampleEntity>()
                                .eq(SqlExampleEntity::getDatasourceId, datasourceId)
                                .eq(SqlExampleEntity::getStatus, "ENABLED")
                                .apply(String.join(" OR ", conditions))
                                .orderByDesc(SqlExampleEntity::getPriority)
                                .orderByDesc(SqlExampleEntity::getId)
                                .last("LIMIT " + topk))
                        .forEach(e -> {
                            if (seen.add(e.getId())) {
                                merged.add(e);
                            }
                        });
            }
        }

        // 向量路：FEWSHOT embedding 相似度 ≥ 阈值补足
        if (merged.size() < topk && questionVector != null) {
            double threshold = appConfigService.getDouble("nl2sql.fewshot.similarity-threshold", 0.75);
            String vectorStr = PgVectorLiteral.of(questionVector);
            List<java.util.Map<String, Object>> hits = platformJdbcTemplate.queryForList(
                    "SELECT ref_id, 1 - (embedding <=> ?::vector) AS sim FROM embedding " +
                            "WHERE ref_type = ? AND datasource_id = ? " +
                            "ORDER BY embedding <=> ?::vector LIMIT " + (topk * 3),
                    vectorStr, EmbedRefType.FEWSHOT.name(), datasourceId, vectorStr);
            for (java.util.Map<String, Object> hit : hits) {
                if (merged.size() >= topk) {
                    break;
                }
                double sim = ((Number) hit.get("sim")).doubleValue();
                if (sim < threshold) {
                    continue;
                }
                Long refId = ((Number) hit.get("ref_id")).longValue();
                if (!seen.add(refId)) {
                    continue;
                }
                SqlExampleEntity example = sqlExampleMapper.selectById(refId);
                if (example != null && "ENABLED".equals(example.getStatus())) {
                    merged.add(example);
                }
            }
        }

        if (merged.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("以下为相似问题的标准 SQL（供口径与写法参考，按当前问题改写，禁止照抄）：\n");
        for (SqlExampleEntity e : merged) {
            sb.append("-- 问题：").append(e.getQuestion()).append('\n')
                    .append(e.getSqlText()).append('\n');
        }
        return sb.append('\n').toString();
    }

    /** 问题关键词（汉字/字母/数字，长度 ≥2，前 6 个）：字面召回用 */
    private static List<String> extractKeywords(String question) {
        List<String> keywords = new ArrayList<>();
        if (question == null) {
            return keywords;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("[\\p{IsHan}\\p{Alnum}]{2,}").matcher(question);
        while (matcher.find() && keywords.size() < 6) {
            keywords.add(matcher.group());
        }
        return keywords;
    }

    /** ILIKE 字面量转义（平台库 PostgreSQL）：' 翻倍，% _ \ 通配转义 */
    private static String escapeLike(String keyword) {
        return keyword.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_")
                .replace("'", "''");
    }

    /** 组装召回表的 DDL/业务名/枚举值上下文 */
    private String buildSchemaContext(DataSourceEntity ds, List<TableMetaEntity> tables) {
        int columnTopK = properties.getRetrieval().getColumnTopK();
        List<TableMetaEntity> contextTables = tables.size() > columnTopK
                ? tables.subList(0, columnTopK) : tables;
        StringBuilder sb = new StringBuilder();
        for (TableMetaEntity table : contextTables) {
            sb.append("-- 表 ").append(table.getTableName());
            if (table.getBusinessName() != null) {
                sb.append("（").append(table.getBusinessName()).append("）");
            }
            sb.append("\nCREATE TABLE ").append(table.getSchemaName()).append(".")
                    .append(table.getTableName()).append(" (\n");
            List<ColumnMetaEntity> columns = columnMetaMapper.selectList(
                    new LambdaQueryWrapper<ColumnMetaEntity>()
                            .eq(ColumnMetaEntity::getTableMetaId, table.getId())
                            .orderByAsc(ColumnMetaEntity::getId));
            for (ColumnMetaEntity col : columns) {
                sb.append("  ").append(col.getColumnName()).append(" ").append(col.getDataType());
                if (col.getIsPrimaryKey() != null && col.getIsPrimaryKey() == 1) {
                    sb.append(" PRIMARY KEY");
                }
                sb.append(" -- ");
                sb.append(col.getBusinessName() != null ? col.getBusinessName() : col.getRoleType());
                if (col.getIsTimeField() != null && col.getIsTimeField() == 1) {
                    sb.append("（时间字段）");
                }
                if (col.getEnumDict() != null && !col.getEnumDict().isBlank()) {
                    sb.append(" 枚举: ").append(enumSummary(col.getEnumDict()));
                }
                sb.append("\n");
            }
            sb.append(");\n\n");
        }
        sb.append(buildJoinHint(ds.getId(), contextTables));
        return sb.toString();
    }

    /** 表间关联提示：召回表对应模型的 sm_join 关系，供 LLM 正确生成跨表 JOIN */
    private String buildJoinHint(Long datasourceId, List<TableMetaEntity> tables) {
        if (tables.isEmpty()) {
            return "";
        }
        List<Long> tableIds = tables.stream().map(TableMetaEntity::getId).toList();
        List<SemanticModelEntity> models = modelMapper.selectList(new LambdaQueryWrapper<SemanticModelEntity>()
                .eq(SemanticModelEntity::getDatasourceId, datasourceId)
                .in(SemanticModelEntity::getTableMetaId, tableIds));
        if (models.isEmpty()) {
            return "";
        }
        Map<Long, String> modelLabel = new HashMap<>();
        for (SemanticModelEntity m : models) {
            modelLabel.put(m.getId(), m.getLabel() != null && !m.getLabel().isBlank() ? m.getLabel() : m.getName());
        }
        List<Long> modelIds = models.stream().map(SemanticModelEntity::getId).toList();
        List<SmJoinEntity> joins = joinMapper.selectList(new LambdaQueryWrapper<SmJoinEntity>()
                .in(SmJoinEntity::getLeftModelId, modelIds));
        if (joins.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("-- 表间关联（可跨表 JOIN）：\n");
        for (SmJoinEntity j : joins) {
            String left = modelLabel.get(j.getLeftModelId());
            String right = modelLabel.get(j.getRightModelId());
            if (left == null || right == null) {
                continue;
            }
            String type = "INNER".equalsIgnoreCase(j.getJoinType()) ? "INNER JOIN" : "LEFT JOIN";
            sb.append("-- ").append(left).append(" ").append(type).append(" ")
                    .append(right).append(" ON ").append(left).append(".").append(j.getLeftColumn())
                    .append(" = ").append(right).append(".").append(j.getRightColumn()).append("\n");
        }
        return sb.append("\n").toString();
    }

    private String enumSummary(String enumDict) {
        try {
            StringBuilder sb = new StringBuilder();
            for (JsonNode n : objectMapper.readTree(enumDict)) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(n.path("value").asText()).append("=").append(n.path("label").asText());
            }
            return sb.toString();
        } catch (Exception e) {
            return enumDict;
        }
    }

    /** 提取 LLM 输出中的 SQL（剥离 ```sql 代码块与结尾分号） */
    static String extractSql(String llmOutput) {
        if (llmOutput == null) {
            throw new BizException("LLM 未返回 SQL");
        }
        return LlmOutputs.stripTrailingSemicolon(LlmOutputs.stripCodeFence(llmOutput));
    }
}