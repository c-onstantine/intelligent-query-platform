-- ============ MCP 对接：API Key（批次3·能力⑩） ============
CREATE TABLE IF NOT EXISTS api_key (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    user_id BIGINT NOT NULL,
    key_prefix VARCHAR(16) NOT NULL,
    key_hash VARCHAR(128) NOT NULL,
    status SMALLINT NOT NULL DEFAULT 1,
    last_used_at TIMESTAMP,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_api_key_hash ON api_key (key_hash);

-- ============ 图表分享：share_link（批次3·能力⑪） ============
CREATE TABLE IF NOT EXISTS share_link (
    id BIGSERIAL PRIMARY KEY,
    token VARCHAR(64) NOT NULL UNIQUE,
    message_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    expires_at TIMESTAMP,
    view_count BIGINT NOT NULL DEFAULT 0,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- ============ 批次3 配置项 ============
-- 数据预测：历史时序窗口（线性回归输入）
INSERT INTO app_config (config_key, config_value, description) VALUES
    ('forecast.history-days', '90', '数据预测使用的历史天数（至少 14 天才可预测）')
ON CONFLICT (config_key) DO NOTHING;
