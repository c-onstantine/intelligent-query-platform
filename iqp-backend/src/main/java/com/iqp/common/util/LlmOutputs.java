package com.iqp.common.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iqp.common.exception.BizException;

import java.util.ArrayList;
import java.util.List;

/**
 * LLM 文本输出解析：代码块剥离、JSON 提取、字段取值（所有 LLM 步骤共用一套规则）。
 */
public final class LlmOutputs {

    private LlmOutputs() {
    }

    /** 剥离 ```sql / ```json 围栏，返回围栏内正文；无围栏时返回 trim 后原文 */
    public static String stripCodeFence(String text) {
        if (text == null) {
            return null;
        }
        String content = text.trim();
        if (content.contains("```")) {
            int start = content.indexOf("```");
            int lineEnd = content.indexOf('\n', start);
            int end = content.lastIndexOf("```");
            if (lineEnd > 0 && end > lineEnd) {
                content = content.substring(lineEnd + 1, end).trim();
            }
        }
        return content;
    }

    /** 去掉 SQL 结尾分号 */
    public static String stripTrailingSemicolon(String sql) {
        return sql != null && sql.endsWith(";") ? sql.substring(0, sql.length() - 1) : sql;
    }

    /** 解析 LLM 输出的 JSON 对象：剥离围栏后取首个 { 到末个 } 之间的内容 */
    public static JsonNode parseJson(ObjectMapper objectMapper, String content) {
        String json = stripCodeFence(content == null ? "" : content);
        int braceStart = json.indexOf('{');
        int braceEnd = json.lastIndexOf('}');
        if (braceStart >= 0 && braceEnd > braceStart) {
            json = json.substring(braceStart, braceEnd + 1);
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            throw new BizException("LLM 输出解析失败: " + content);
        }
    }

    /** 取文本字段：缺失/空白时返回默认值 */
    public static String text(JsonNode node, String field, String defaultValue) {
        JsonNode value = node == null ? null : node.path(field);
        String text = value == null ? null : value.asText(null);
        return text == null || text.isBlank() ? defaultValue : text;
    }

    /** 取字符串数组元素（忽略非文本/空白项） */
    public static List<String> stringList(JsonNode arrayNode) {
        List<String> values = new ArrayList<>();
        if (arrayNode == null || !arrayNode.isArray()) {
            return values;
        }
        for (JsonNode node : arrayNode) {
            String text = node.asText(null);
            if (text != null && !text.isBlank()) {
                values.add(text);
            }
        }
        return values;
    }
}