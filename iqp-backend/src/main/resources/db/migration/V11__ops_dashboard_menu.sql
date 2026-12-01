-- ============ 运营看板菜单 + OPS 角色授权 ============

-- 1. 运营看板菜单（挂在运维监控 /ops 下，id 续编 42）
INSERT INTO sys_menu (id, parent_id, menu_name, menu_path, menu_icon, permission_key, sort) VALUES
    (42, 4, '运营看板', '/ops/dashboard', 'DataAnalysis', 'ops:dashboard', 2)
ON CONFLICT (id) DO NOTHING;

-- 2. OPS 角色授权运营看板
INSERT INTO sys_role_menu (role_id, menu_id)
SELECT r.id, 42 FROM sys_role r
WHERE r.role_code = 'OPS' AND r.deleted = 0
ON CONFLICT DO NOTHING;

-- 3. 同步序列
SELECT setval('sys_menu_id_seq', (SELECT COALESCE(MAX(id), 1) FROM sys_menu));
