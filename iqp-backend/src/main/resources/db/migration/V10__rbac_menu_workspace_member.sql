-- ============ RBAC 菜单权限 + 工作空间多对多成员 ============

-- 1. 菜单表（树形；叶子 permission_key = 该模块全部接口的权限闸门；目录无 path）
CREATE TABLE sys_menu (
    id BIGSERIAL PRIMARY KEY,
    parent_id BIGINT NOT NULL DEFAULT 0,
    menu_name VARCHAR(50) NOT NULL,
    menu_path VARCHAR(100),
    menu_icon VARCHAR(50),
    permission_key VARCHAR(100),
    sort INT NOT NULL DEFAULT 0,
    deleted SMALLINT NOT NULL DEFAULT 0
);

-- 2. 角色-菜单关联（只关联叶子/模块节点；目录可见性由子菜单推导；ADMIN 角色不关联、代码直通）
CREATE TABLE sys_role_menu (
    role_id BIGINT NOT NULL,
    menu_id BIGINT NOT NULL,
    PRIMARY KEY (role_id, menu_id)
);

-- 3. 工作空间成员多对多（取代 sys_user.workspace_id 单字段）
CREATE TABLE workspace_member (
    id BIGSERIAL PRIMARY KEY,
    workspace_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (workspace_id, user_id)
);
CREATE INDEX idx_wm_user ON workspace_member (user_id);
CREATE INDEX idx_wm_workspace ON workspace_member (workspace_id);

-- 4. 存量搬迁：用户空间归属 -> 成员表（一人一空间模型无损映射）
INSERT INTO workspace_member (workspace_id, user_id)
SELECT DISTINCT s.workspace_id, s.id
FROM sys_user s
WHERE s.workspace_id IS NOT NULL AND s.deleted = 0;
ALTER TABLE sys_user DROP COLUMN workspace_id;

-- 5. 预置角色（幂等；ADMIN 可能已由 AdminInitRunner 建过，USER 角色是新建用户默认角色）
INSERT INTO sys_role (role_code, role_name) VALUES
    ('ADMIN',         '平台管理员'),
    ('DATA_ENGINEER', '数据工程师'),
    ('OPS',           '运维'),
    ('USER',          '普通用户')
ON CONFLICT (role_code) DO NOTHING;

-- 6. 菜单初始数据（固定 id；新增菜单一律续编新 id，已发布 id 禁止复用/修改）
INSERT INTO sys_menu (id, parent_id, menu_name, menu_path, menu_icon, permission_key, sort) VALUES
    (1,   0,  '智能问数', '/chat',                'ChatDotRound',   NULL,                1),
    (2,   0,  '数据管理', '/data',                'Coin',           NULL,                2),
    (21,  2,  '数据接入', NULL,                   NULL,             NULL,                1),
    (211, 21, '数据源',   '/data/datasource',     'Connection',     'data:datasource',   1),
    (22,  2,  '语义建模', NULL,                   NULL,             NULL,                2),
    (221, 22, '表结构',   '/data/table',          'Grid',           'data:table',        1),
    (222, 22, '语义模型', '/data/model',          'Collection',     'data:model',        2),
    (223, 22, '指标管理', '/data/metric',         'Odometer',       'data:metric',       3),
    (23,  2,  '语义调优', NULL,                   NULL,             NULL,                3),
    (231, 23, '术语库',   '/data/terminology',    'Notebook',       'data:terminology',  1),
    (232, 23, 'SQL 示例', '/data/sql-example',    'Document',       'data:sqlexample',   2),
    (233, 23, '评测案例', '/data/eval',           'List',           'data:eval',         3),
    (3,   0,  '系统管理', '/system',              'Setting',        NULL,                3),
    (31,  3,  '权限与用户', NULL,                 NULL,             NULL,                1),
    (311, 31, '用户管理', '/system/user',         'User',           'system:user',       1),
    (312, 31, '角色权限', '/system/role',         'Key',            'system:role',       2),
    (313, 31, '工作空间', '/system/workspace',    'OfficeBuilding', 'system:workspace',  3),
    (314, 31, '数据权限', '/system/permission',   'Lock',           'system:permission', 4),
    (32,  3,  '集成与配置', NULL,                 NULL,             NULL,                2),
    (321, 32, 'MCP 对接', '/system/mcp',          'Link',           'system:mcp',        1),
    (322, 32, '系统配置', '/system/config',       'Tools',          'system:config',     2),
    (4,   0,  '运维监控', '/ops',                 'Monitor',        NULL,                4),
    (41,  4,  '调用日志', '/ops/log',             'Tickets',        'ops:log',           1);

-- 7. 预置角色-菜单关联（只关联叶子；菜单 1 问数对所有角色开放）
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r, sys_menu m
WHERE r.role_code = 'USER' AND r.deleted = 0 AND m.id IN (1)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r, sys_menu m
WHERE r.role_code = 'DATA_ENGINEER' AND r.deleted = 0
  AND m.id IN (1, 2, 21, 22, 23, 211, 221, 222, 223, 231, 232, 233)
ON CONFLICT DO NOTHING;

INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, m.id FROM sys_role r, sys_menu m
WHERE r.role_code = 'OPS' AND r.deleted = 0 AND m.id IN (1, 4, 41)
ON CONFLICT DO NOTHING;
-- ADMIN 不做关联：AuthorizationService 与 MenuService 对 ROLE_ADMIN 直通

-- 8. 固定 id 插入后同步序列，防未来自增插入撞主键
SELECT setval('sys_menu_id_seq', (SELECT COALESCE(MAX(id), 1) FROM sys_menu));
