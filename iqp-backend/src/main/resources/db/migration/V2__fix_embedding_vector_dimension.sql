-- ============================================================
-- V2: 修复 embedding 向量列维度不匹配
-- 根因：V1 将 embedding.embedding 固定为 vector(1536)，而实际配置的
--       Embedding 模型 BAAI/bge-m3（SiliconFlow）输出 1024 维，
--       导致 INSERT 报错 "expected 1536 dimensions, not 1024"，
--       表/指标向量化全部失败并回滚保存事务。
-- 修复：向量列重建为 vector(1024)。
--       向量为可再生数据（表/指标元数据源头仍在，保存时重新向量化），
--       因此先清空旧向量再重建列，无数据丢失风险。
-- ============================================================

DELETE FROM embedding;

DROP INDEX IF EXISTS idx_embedding_vector;

ALTER TABLE embedding DROP COLUMN embedding;
ALTER TABLE embedding ADD COLUMN embedding vector(1024);

CREATE INDEX IF NOT EXISTS idx_embedding_vector ON embedding USING hnsw (embedding vector_cosine_ops);
