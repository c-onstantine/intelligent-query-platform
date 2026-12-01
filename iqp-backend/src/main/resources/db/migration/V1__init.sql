-- 智能问数平台 初始化 DDL
CREATE EXTENSION IF NOT EXISTS vector;

-- ============ 用户体系 ============
CREATE TABLE IF NOT EXISTS sys_user (
    id BIGSERIAL PRIMARY KEY,
    username VARCHAR(64) NOT NULL UNIQUE,
    password VARCHAR(128) NOT NULL,
    nickname VARCHAR(64),
    email VARCHAR(128),
    status SMALLINT NOT NULL DEFAULT 1,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS sys_role (
    id BIGSERIAL PRIMARY KEY,
    role_code VARCHAR(64) NOT NULL UNIQUE,
    role_name VARCHAR(64) NOT NULL,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS sys_user_role (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    UNIQUE (user_id, role_id)
);

-- ============ 数据源 ============
CREATE TABLE IF NOT EXISTS datasource (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    db_type VARCHAR(16) NOT NULL,
    host VARCHAR(255) NOT NULL,
    port INT NOT NULL,
    database_name VARCHAR(128) NOT NULL,
    username VARCHAR(64) NOT NULL,
    password TEXT NOT NULL,
    jdbc_params VARCHAR(512),
    pool_max_size INT NOT NULL DEFAULT 10,
    status SMALLINT NOT NULL DEFAULT 1,
    last_sync_at TIMESTAMP,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by BIGINT
);

-- ============ 表结构元数据 ============
CREATE TABLE IF NOT EXISTS table_meta (
    id BIGSERIAL PRIMARY KEY,
    datasource_id BIGINT NOT NULL,
    schema_name VARCHAR(64) NOT NULL DEFAULT 'public',
    table_name VARCHAR(128) NOT NULL,
    business_name VARCHAR(128),
    description TEXT,
    topic VARCHAR(64),
    tags VARCHAR(255),
    chat_enabled SMALLINT NOT NULL DEFAULT 0,
    synced SMALLINT NOT NULL DEFAULT 1,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (datasource_id, schema_name, table_name)
);
CREATE INDEX IF NOT EXISTS idx_table_meta_ds ON table_meta (datasource_id);

CREATE TABLE IF NOT EXISTS column_meta (
    id BIGSERIAL PRIMARY KEY,
    table_meta_id BIGINT NOT NULL,
    column_name VARCHAR(128) NOT NULL,
    business_name VARCHAR(128),
    data_type VARCHAR(64) NOT NULL,
    description TEXT,
    role_type VARCHAR(16) NOT NULL DEFAULT 'DIMENSION',
    is_primary_key SMALLINT NOT NULL DEFAULT 0,
    enum_dict TEXT,
    is_time_field SMALLINT NOT NULL DEFAULT 0,
    time_format VARCHAR(64),
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (table_meta_id, column_name)
);
CREATE INDEX IF NOT EXISTS idx_column_meta_table ON column_meta (table_meta_id);

CREATE TABLE IF NOT EXISTS table_relation (
    id BIGSERIAL PRIMARY KEY,
    datasource_id BIGINT NOT NULL,
    left_table_id BIGINT NOT NULL,
    left_column VARCHAR(128) NOT NULL,
    right_table_id BIGINT NOT NULL,
    right_column VARCHAR(128) NOT NULL,
    join_type VARCHAR(16) NOT NULL DEFAULT 'INNER',
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- ============ 向量（pgvector） ============
CREATE TABLE IF NOT EXISTS embedding (
    id BIGSERIAL PRIMARY KEY,
    ref_type VARCHAR(16) NOT NULL,
    ref_id BIGINT NOT NULL,
    datasource_id BIGINT NOT NULL DEFAULT 0,
    content TEXT NOT NULL,
    embedding vector(1536),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (ref_type, ref_id)
);
CREATE INDEX IF NOT EXISTS idx_embedding_vector ON embedding USING hnsw (embedding vector_cosine_ops);
CREATE INDEX IF NOT EXISTS idx_embedding_ds ON embedding (datasource_id);

-- ============ 三层指标体系 ============
CREATE TABLE IF NOT EXISTS metric_atomic (
    id BIGSERIAL PRIMARY KEY,
    datasource_id BIGINT NOT NULL,
    table_meta_id BIGINT NOT NULL,
    metric_name VARCHAR(128) NOT NULL,
    business_name VARCHAR(128) NOT NULL,
    description TEXT,
    agg_function VARCHAR(20) NOT NULL,
    column_name VARCHAR(128) NOT NULL,
    dimension_ids TEXT,
    unit VARCHAR(32),
    enabled SMALLINT NOT NULL DEFAULT 1,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by BIGINT
);

CREATE TABLE IF NOT EXISTS metric_derived (
    id BIGSERIAL PRIMARY KEY,
    atomic_metric_id BIGINT NOT NULL,
    metric_name VARCHAR(128) NOT NULL,
    business_name VARCHAR(128) NOT NULL,
    description TEXT,
    time_period VARCHAR(64),
    time_start DATE,
    time_end DATE,
    qualifiers TEXT,
    granularity VARCHAR(32),
    enabled SMALLINT NOT NULL DEFAULT 1,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by BIGINT
);

CREATE TABLE IF NOT EXISTS metric_composite (
    id BIGSERIAL PRIMARY KEY,
    metric_name VARCHAR(128) NOT NULL,
    business_name VARCHAR(128) NOT NULL,
    description TEXT,
    expression TEXT NOT NULL,
    metric_refs TEXT NOT NULL,
    compare_mode VARCHAR(16),
    enabled SMALLINT NOT NULL DEFAULT 1,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by BIGINT
);

-- ============ 对话 ============
CREATE TABLE IF NOT EXISTS conversation (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    title VARCHAR(255),
    datasource_id BIGINT,
    status SMALLINT NOT NULL DEFAULT 1,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_conversation_user ON conversation (user_id);

CREATE TABLE IF NOT EXISTS message (
    id BIGSERIAL PRIMARY KEY,
    conversation_id BIGINT NOT NULL,
    role VARCHAR(16) NOT NULL,
    question TEXT,
    rewritten_question TEXT,
    intent VARCHAR(32),
    route_channel VARCHAR(16),
    matched_metric_id BIGINT,
    sql_text TEXT,
    sql_params TEXT,
    result_columns TEXT,
    result_rows TEXT,
    row_count BIGINT,
    summary TEXT,
    chart_config TEXT,
    suggestions TEXT,
    clarify_options TEXT,
    clarify_answer TEXT,
    error_msg TEXT,
    llm_input_tokens INT,
    llm_output_tokens INT,
    elapsed_ms BIGINT,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_message_conversation ON message (conversation_id);

-- ============ 反馈与评测 ============
CREATE TABLE IF NOT EXISTS feedback (
    id BIGSERIAL PRIMARY KEY,
    message_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    rating SMALLINT NOT NULL,
    reason VARCHAR(64),
    comment TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_feedback_message ON feedback (message_id);

CREATE TABLE IF NOT EXISTS evaluation_case (
    id BIGSERIAL PRIMARY KEY,
    question TEXT NOT NULL,
    expected_sql TEXT,
    actual_sql TEXT,
    source_message_id BIGINT,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    datasource_id BIGINT,
    case_type VARCHAR(16) NOT NULL DEFAULT 'BAD_CASE',
    annotated_by BIGINT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS quick_query (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    conversation_id BIGINT,
    question TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_quick_query_user ON quick_query (user_id);

-- ============ 数据权限 ============
CREATE TABLE IF NOT EXISTS data_permission_binding (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    datasource_id BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (user_id, datasource_id)
);

CREATE TABLE IF NOT EXISTS row_permission (
    id BIGSERIAL PRIMARY KEY,
    datasource_id BIGINT NOT NULL,
    role_id BIGINT,
    user_id BIGINT,
    column_name VARCHAR(128) NOT NULL,
    allowed_values TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS column_permission (
    id BIGSERIAL PRIMARY KEY,
    datasource_id BIGINT NOT NULL,
    table_name VARCHAR(128) NOT NULL,
    column_name VARCHAR(128) NOT NULL,
    role_id BIGINT,
    user_id BIGINT,
    action VARCHAR(16) NOT NULL DEFAULT 'MASK',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- ============ 查询日志 ============
CREATE TABLE IF NOT EXISTS query_log (
    id BIGSERIAL PRIMARY KEY,
    trace_id VARCHAR(64) NOT NULL,
    user_id BIGINT,
    conversation_id BIGINT,
    message_id BIGINT,
    datasource_id BIGINT,
    route_channel VARCHAR(16),
    sql_text TEXT,
    row_count BIGINT,
    elapsed_ms BIGINT,
    status VARCHAR(16) NOT NULL,
    error_msg TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_query_log_trace ON query_log (trace_id);
CREATE INDEX IF NOT EXISTS idx_query_log_time ON query_log (created_at);
