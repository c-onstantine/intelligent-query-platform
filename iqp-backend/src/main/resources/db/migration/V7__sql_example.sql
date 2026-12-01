-- ============ SQL 示例库（批次2·能力⑤：NL2SQL few-shot 素材，字面+向量双路召回） ============
CREATE TABLE IF NOT EXISTS sql_example (
    id BIGSERIAL PRIMARY KEY,
    datasource_id BIGINT NOT NULL,
    title VARCHAR(255),
    question TEXT NOT NULL,
    sql_text TEXT NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ENABLED',
    priority INT NOT NULL DEFAULT 0,
    source VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
    ref_case_id BIGINT,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_sql_example_ds ON sql_example (datasource_id);

-- 消息表补实际使用数据源（多数据源自动路由，批次2·能力⑦）
ALTER TABLE message ADD COLUMN IF NOT EXISTS datasource_id BIGINT;

-- ============ 批次2 配置项 ============
-- NL2SQL few-shot 召回条数（0=关闭注入）
INSERT INTO app_config (config_key, config_value, description) VALUES
    ('nl2sql.fewshot.topk', '2', 'NL2SQL few-shot 注入示例条数（0 关闭）')
ON CONFLICT (config_key) DO NOTHING;
-- 向量召回相似度阈值
INSERT INTO app_config (config_key, config_value, description) VALUES
    ('nl2sql.fewshot.similarity-threshold', '0.75', 'few-shot 向量召回最低相似度（低于不注入）')
ON CONFLICT (config_key) DO NOTHING;
-- 字面召回开关（关键词 ILIKE 命中）
INSERT INTO app_config (config_key, config_value, description) VALUES
    ('nl2sql.fewshot.literal-enabled', 'true', 'few-shot 字面关键词召回开关（向量外的兜底路）')
ON CONFLICT (config_key) DO NOTHING;
-- 多轮改写历史轮数
INSERT INTO app_config (config_key, config_value, description) VALUES
    ('chat.rewrite.history-rounds', '5', '意图重建参考的对话历史轮数')
ON CONFLICT (config_key) DO NOTHING;
-- LLM-2 追问建议开关
INSERT INTO app_config (config_key, config_value, description) VALUES
    ('chat.followup.enabled', 'true', 'LLM-2 输出追问建议（suggestions）开关')
ON CONFLICT (config_key) DO NOTHING;
-- 猜你想问条数
INSERT INTO app_config (config_key, config_value, description) VALUES
    ('recommendation.topn', '5', '输入框上方猜你想问推荐条数')
ON CONFLICT (config_key) DO NOTHING;

