-- P1/P2 平台加固：认证、指标能力、审计、依赖、查询计划

ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS failed_attempts INT NOT NULL DEFAULT 0;
ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS locked_until TIMESTAMP;
ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS token_version INT NOT NULL DEFAULT 0;
ALTER TABLE sys_user ADD COLUMN IF NOT EXISTS last_login_at TIMESTAMP;

ALTER TABLE api_key ADD COLUMN IF NOT EXISTS expires_at TIMESTAMP;

ALTER TABLE message ADD COLUMN IF NOT EXISTS plan_json TEXT;
ALTER TABLE query_log ADD COLUMN IF NOT EXISTS plan_json TEXT;
ALTER TABLE share_link ADD COLUMN IF NOT EXISTS revoked_at TIMESTAMP;

ALTER TABLE metric ADD COLUMN IF NOT EXISTS allowed_dimensions TEXT;
ALTER TABLE metric ADD COLUMN IF NOT EXISTS metric_time_dim VARCHAR(64);
ALTER TABLE metric ADD COLUMN IF NOT EXISTS unit VARCHAR(32);
ALTER TABLE metric ADD COLUMN IF NOT EXISTS format VARCHAR(32);
ALTER TABLE metric ADD COLUMN IF NOT EXISTS decimal_scale INT;
ALTER TABLE metric ADD COLUMN IF NOT EXISTS cumulative_type VARCHAR(16);
ALTER TABLE metric ADD COLUMN IF NOT EXISTS cumulative_window INT;
ALTER TABLE metric ADD COLUMN IF NOT EXISTS conversion_entity VARCHAR(64);
ALTER TABLE metric ADD COLUMN IF NOT EXISTS conversion_window_days INT;

ALTER TABLE sm_measure ADD COLUMN IF NOT EXISTS non_additive_dimension VARCHAR(64);
ALTER TABLE sm_measure ADD COLUMN IF NOT EXISTS non_additive_mode VARCHAR(16) DEFAULT 'LAST';

CREATE TABLE IF NOT EXISTS audit_log (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT,
    action VARCHAR(64) NOT NULL,
    resource VARCHAR(128),
    detail TEXT,
    ip VARCHAR(64),
    created_at TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_audit_log_created_at ON audit_log (created_at DESC);

CREATE TABLE IF NOT EXISTS metric_change_log (
    id BIGSERIAL PRIMARY KEY,
    metric_id BIGINT NOT NULL,
    metric_name VARCHAR(128),
    action VARCHAR(16) NOT NULL,
    before_json TEXT,
    after_json TEXT,
    operator_id BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_metric_change_log_metric ON metric_change_log (metric_id, id DESC);

CREATE TABLE IF NOT EXISTS metric_dependency (
    id BIGSERIAL PRIMARY KEY,
    metric_id BIGINT NOT NULL,
    depends_on_metric_id BIGINT NOT NULL,
    dependency_type VARCHAR(16) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT now(),
    CONSTRAINT uq_metric_dependency UNIQUE (metric_id, depends_on_metric_id)
);
CREATE INDEX IF NOT EXISTS idx_metric_dependency_target ON metric_dependency (depends_on_metric_id);

CREATE INDEX IF NOT EXISTS idx_message_conversation ON message (conversation_id);
CREATE INDEX IF NOT EXISTS idx_share_link_message ON share_link (message_id);
