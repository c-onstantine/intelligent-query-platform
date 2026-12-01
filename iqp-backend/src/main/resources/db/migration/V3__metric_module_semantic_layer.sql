-- ============================================================
-- V3: 指标模块重构 —— 现代语义层（dbt MetricFlow / Cube / Looker 风格）
-- 设计：docs/2026-11-23-metric-module-semantic-layer-redesign.md
-- 决策：弃旧建新（无存量包袱）
--   删除三层固化指标（原子/派生/复合），时间/过滤/分组改为查询时参数
--   新增：语义模型（表+维度+度量+实体/join）+ 统一指标（SIMPLE/RATIO/DERIVED）
-- ============================================================

-- ---------- 弃旧 ----------
DROP TABLE IF EXISTS metric_atomic;
DROP TABLE IF EXISTS metric_derived;
DROP TABLE IF EXISTS metric_composite;
DROP TABLE IF EXISTS table_relation;

-- 旧指标向量作废（新保存时按新结构重建）
DELETE FROM embedding WHERE ref_type = 'METRIC';
DELETE FROM embedding WHERE ref_type = 'MODEL';

-- ---------- 语义模型（1:1 业务表） ----------
CREATE TABLE IF NOT EXISTS semantic_model (
    id BIGSERIAL PRIMARY KEY,
    datasource_id BIGINT NOT NULL,
    table_meta_id BIGINT NOT NULL,
    name VARCHAR(128) NOT NULL,
    label VARCHAR(128) NOT NULL,
    description TEXT,
    primary_entity VARCHAR(128),
    default_time_dim VARCHAR(128),
    enabled SMALLINT NOT NULL DEFAULT 1,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (datasource_id, table_meta_id),
    UNIQUE (name)
);
CREATE INDEX IF NOT EXISTS idx_semantic_model_ds ON semantic_model (datasource_id);

-- ---------- 模型维度 ----------
CREATE TABLE IF NOT EXISTS sm_dimension (
    id BIGSERIAL PRIMARY KEY,
    model_id BIGINT NOT NULL,
    name VARCHAR(128) NOT NULL,
    label VARCHAR(128),
    column_name VARCHAR(128) NOT NULL,
    dim_type VARCHAR(16) NOT NULL DEFAULT 'CATEGORICAL',
    enum_dict TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (model_id, name)
);
CREATE INDEX IF NOT EXISTS idx_sm_dimension_model ON sm_dimension (model_id);

-- ---------- 模型度量（取代原子指标） ----------
CREATE TABLE IF NOT EXISTS sm_measure (
    id BIGSERIAL PRIMARY KEY,
    model_id BIGINT NOT NULL,
    name VARCHAR(128) NOT NULL,
    label VARCHAR(128) NOT NULL,
    description TEXT,
    agg VARCHAR(16) NOT NULL,
    column_name VARCHAR(128),
    unit VARCHAR(32),
    non_additive SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (model_id, name)
);
CREATE INDEX IF NOT EXISTS idx_sm_measure_model ON sm_measure (model_id);

-- ---------- 模型关联（激活旧 table_relation） ----------
CREATE TABLE IF NOT EXISTS sm_join (
    id BIGSERIAL PRIMARY KEY,
    left_model_id BIGINT NOT NULL,
    right_model_id BIGINT NOT NULL,
    left_column VARCHAR(128) NOT NULL,
    right_column VARCHAR(128) NOT NULL,
    join_type VARCHAR(16) NOT NULL DEFAULT 'LEFT',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (left_model_id, right_model_id, left_column, right_column)
);
CREATE INDEX IF NOT EXISTS idx_sm_join_left ON sm_join (left_model_id);
CREATE INDEX IF NOT EXISTS idx_sm_join_right ON sm_join (right_model_id);

-- ---------- 统一指标（取代三层指标） ----------
CREATE TABLE IF NOT EXISTS metric (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    label VARCHAR(128) NOT NULL,
    description TEXT,
    metric_type VARCHAR(16) NOT NULL,
    model_id BIGINT,
    measure_name VARCHAR(128),
    numerator_measure VARCHAR(128),
    denominator_measure VARCHAR(128),
    expression TEXT,
    ref_metric_names TEXT,
    owner VARCHAR(64),
    tags VARCHAR(255),
    enabled SMALLINT NOT NULL DEFAULT 1,
    version INT NOT NULL DEFAULT 1,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (name)
);
CREATE INDEX IF NOT EXISTS idx_metric_model ON metric (model_id);
CREATE INDEX IF NOT EXISTS idx_metric_type ON metric (metric_type);
