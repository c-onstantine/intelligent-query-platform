-- ============================================================
-- IQP Postgres 容器首次启动初始化脚本（可选兜底）
-- 挂载目录：./initdb-extra → 容器 /docker-entrypoint-initdb.d
-- 执行时机：仅当 iqp_pg_data 卷为空（全新初始化）时由 pg 入口脚本自动按文件名顺序执行
--
-- 说明：
--   IQP 应用自身的建表 DDL 由 Flyway 管理（V1__init.sql，含 pgvector 扩展与全部 21 张表），
--   本脚本只做"容器侧"的轻量兜底，不与应用 DDL 重复，避免冲突：
--     1. 确认 pgvector 扩展可创建（镜像自带 vector 扩展）
--     2. 幂等地创建 iqp 扩展（即使 Flyway 后续再建也兼容）
--   admin 用户种子不在这里写——BCrypt 哈希无法手写，
--   由应用层 AdminInitRunner 在首次启动时通过 IQP_ADMIN_PASSWORD 环境变量生成。
-- ============================================================

-- 确认 pgvector 扩展可用并幂等创建（与 V1__init.sql 的 CREATE EXTENSION 等价）
CREATE EXTENSION IF NOT EXISTS vector;

-- 记录初始化标记（便于排查：该表存在即代表此脚本跑过）
CREATE TABLE IF NOT EXISTS iqp_bootstrap_meta (
    key     VARCHAR(64) PRIMARY KEY,
    value   TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO iqp_bootstrap_meta (key, value)
VALUES ('bootstrapped_at', to_char(CURRENT_TIMESTAMP, 'YYYY-MM-DD HH24:MI:SS'))
ON CONFLICT (key) DO NOTHING;
