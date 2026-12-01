-- ============ 术语库（批次1·能力②） ============
CREATE TABLE IF NOT EXISTS terminology (
    id BIGSERIAL PRIMARY KEY,
    datasource_id BIGINT,
    main_word VARCHAR(128) NOT NULL,
    synonyms TEXT,
    description TEXT NOT NULL,
    enabled SMALLINT NOT NULL DEFAULT 1,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_terminology_ds ON terminology (datasource_id);

-- ============ LLM 调用日志（批次1·能力③全链路可观测） ============
CREATE TABLE IF NOT EXISTS llm_call_log (
    id BIGSERIAL PRIMARY KEY,
    trace_id VARCHAR(64) NOT NULL,
    message_id BIGINT,
    conversation_id BIGINT,
    user_id BIGINT,
    step VARCHAR(32) NOT NULL,
    model VARCHAR(128),
    input_text TEXT,
    output_text TEXT,
    input_tokens INT,
    output_tokens INT,
    elapsed_ms BIGINT,
    status VARCHAR(16) NOT NULL,
    error_msg TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_llm_call_trace ON llm_call_log (trace_id);
CREATE INDEX IF NOT EXISTS idx_llm_call_msg ON llm_call_log (message_id);
CREATE INDEX IF NOT EXISTS idx_llm_call_time ON llm_call_log (created_at);

-- ============ 系统配置（批次1·能力①，运行时可调参数） ============
CREATE TABLE IF NOT EXISTS app_config (
    config_key VARCHAR(128) PRIMARY KEY,
    config_value TEXT,
    description VARCHAR(255),
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 消息表补 trace_id（全链路追踪贯穿）
ALTER TABLE message ADD COLUMN IF NOT EXISTS trace_id VARCHAR(64);
CREATE INDEX IF NOT EXISTS idx_message_trace ON message (trace_id);

-- ============ 初始配置项 ============
INSERT INTO app_config (config_key, config_value, description) VALUES
    ('chat.rewrite.history-rounds', '5', '问题补全携带的历史轮数'),
    ('chat.followup.enabled', 'true', 'LLM-2 是否生成追问建议'),
    ('nl2sql.fewshot.topk', '2', 'few-shot 注入条数上限'),
    ('nl2sql.fewshot.similarity-threshold', '0.75', 'few-shot 向量召回相似度阈值'),
    ('nl2sql.fewshot.literal-enabled', 'true', '是否启用字面双路召回'),
    ('terminology.auto-expand', 'true', '术语同义词是否参与召回扩展'),
    ('forecast.history-days', '90', '预测使用的历史天数'),
    ('recommendation.topn', '5', '猜你想问返回条数')
ON CONFLICT (config_key) DO NOTHING;
