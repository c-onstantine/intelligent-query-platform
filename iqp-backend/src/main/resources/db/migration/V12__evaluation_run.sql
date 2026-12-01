-- ============ 回归评测运行记录 ============

CREATE TABLE IF NOT EXISTS evaluation_run (
    id BIGSERIAL PRIMARY KEY,
    run_by BIGINT NOT NULL,
    total INT NOT NULL DEFAULT 0,
    passed INT NOT NULL DEFAULT 0,
    failed INT NOT NULL DEFAULT 0,
    accuracy DOUBLE PRECISION NOT NULL DEFAULT 0,
    details TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_eval_run_time ON evaluation_run (created_at);
