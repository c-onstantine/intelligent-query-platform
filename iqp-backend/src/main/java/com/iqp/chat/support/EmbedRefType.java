package com.iqp.chat.support;

/**
 * 向量引用对象类型，对应 embedding.ref_type 字段的唯一取值来源。
 *
 * <p>所有写入/删除/召回都必须引用此枚举，避免在调用方与原生 SQL 中散落字符串字面量。
 */
public enum EmbedRefType {
    /** 物理表（NL2SQL 表召回） */
    TABLE,
    /** 指标（语义层指标召回） */
    METRIC,
    /** 语义模型 */
    MODEL,
    /** 评测基线坏例 */
    EVAL,
    /** NL2SQL few-shot 示例 */
    FEWSHOT
}
