-- ============ 批次4：权限补完 + 多租户 + 方言/Excel（第 15 章候选项） ============

-- 1. 数据源访问控制绑定表（重建：支持 user/role 双绑定；原表零使用，重建无损）
DROP TABLE IF EXISTS data_permission_binding;
CREATE TABLE data_permission_binding (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT,
    role_id BIGINT,
    datasource_id BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT dpb_target_check CHECK (user_id IS NOT NULL OR role_id IS NOT NULL)
);
CREATE INDEX idx_dpb_datasource ON data_permission_binding (datasource_id);
CREATE INDEX idx_dpb_user ON data_permission_binding (user_id);
CREATE INDEX idx_dpb_role ON data_permission_binding (role_id);

-- 2. filter_tree 系统变量数据基础：sys_user 部门属性（${user.department}）
ALTER TABLE sys_user ADD COLUMN department VARCHAR(128);

-- 3. 工作空间多租户：workspace + 用户/数据源归属
CREATE TABLE IF NOT EXISTS workspace (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(128) NOT NULL UNIQUE,
    code VARCHAR(64) NOT NULL UNIQUE,
    description VARCHAR(255),
    deleted SMALLINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
ALTER TABLE sys_user ADD COLUMN workspace_id BIGINT;
ALTER TABLE datasource ADD COLUMN workspace_id BIGINT;

-- 4. 配置项
INSERT INTO app_config (config_key, config_value, description) VALUES
    ('permission.datasource.access-control-enabled', 'false', '数据源访问控制：开启后普通用户仅可见绑定表授权+同工作空间的数据源（无绑定则不可见，ADMIN 角色豁免）')
ON CONFLICT (config_key) DO NOTHING;
