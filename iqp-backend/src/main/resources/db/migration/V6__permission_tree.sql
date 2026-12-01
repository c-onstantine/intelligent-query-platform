-- ============ 行级权限：树形条件重建（批次1·能力④，对标 SQLBot row_permission） ============
-- V1 简化版（单列 IN）废弃，重建为 AND/OR 树形条件
DROP TABLE IF EXISTS row_permission;
CREATE TABLE row_permission (
    id BIGSERIAL PRIMARY KEY,
    datasource_id BIGINT NOT NULL,
    role_id BIGINT,
    user_id BIGINT,
    rule_name VARCHAR(128) NOT NULL,
    filter_tree TEXT NOT NULL,
    enabled SMALLINT NOT NULL DEFAULT 1,
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_row_permission_ds ON row_permission (datasource_id);
CREATE INDEX IF NOT EXISTS idx_row_permission_user ON row_permission (user_id);
CREATE INDEX IF NOT EXISTS idx_row_permission_role ON row_permission (role_id);

-- ============ 列级权限增强（MASK 脱敏 / DENY 隐藏） ============
ALTER TABLE column_permission ADD COLUMN IF NOT EXISTS enabled SMALLINT NOT NULL DEFAULT 1;
ALTER TABLE column_permission ADD COLUMN IF NOT EXISTS deleted SMALLINT NOT NULL DEFAULT 0;
ALTER TABLE column_permission ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP;
