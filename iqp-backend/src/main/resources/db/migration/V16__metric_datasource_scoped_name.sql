-- 指标归属数据源 + 指标名改为「同一数据源内唯一」
ALTER TABLE metric ADD COLUMN IF NOT EXISTS datasource_id BIGINT;

-- 1) 直接绑定模型的指标
UPDATE metric m
   SET datasource_id = sm.datasource_id
  FROM semantic_model sm
 WHERE m.model_id = sm.id
   AND m.datasource_id IS NULL;

-- 2) 引用型指标沿依赖链回填（多轮覆盖多级引用）
UPDATE metric m
   SET datasource_id = b.datasource_id
  FROM metric_dependency d
  JOIN metric b ON b.id = d.depends_on_metric_id
 WHERE d.metric_id = m.id
   AND m.datasource_id IS NULL
   AND b.datasource_id IS NOT NULL;

UPDATE metric m
   SET datasource_id = b.datasource_id
  FROM metric_dependency d
  JOIN metric b ON b.id = d.depends_on_metric_id
 WHERE d.metric_id = m.id
   AND m.datasource_id IS NULL
   AND b.datasource_id IS NOT NULL;

UPDATE metric m
   SET datasource_id = b.datasource_id
  FROM metric_dependency d
  JOIN metric b ON b.id = d.depends_on_metric_id
 WHERE d.metric_id = m.id
   AND m.datasource_id IS NULL
   AND b.datasource_id IS NOT NULL;

-- 3) 没有依赖记录时按名称引用兜底（RATIO/CONVERSION 分子、CUMULATIVE base）
UPDATE metric m
   SET datasource_id = b.datasource_id
  FROM metric b
 WHERE m.datasource_id IS NULL
   AND m.metric_type IN ('RATIO', 'CONVERSION')
   AND m.numerator_measure = b.name
   AND b.datasource_id IS NOT NULL;

UPDATE metric m
   SET datasource_id = b.datasource_id
  FROM metric b
 WHERE m.datasource_id IS NULL
   AND m.metric_type = 'CUMULATIVE'
   AND m.measure_name = b.name
   AND b.datasource_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_metric_datasource ON metric (datasource_id);

-- 放开全局唯一：删除仅约束 name 的唯一约束/索引
ALTER TABLE metric DROP CONSTRAINT IF EXISTS metric_name_key;

DO $$
DECLARE c record;
BEGIN
    FOR c IN
        SELECT con.conname AS name
          FROM pg_constraint con
          JOIN pg_class t ON t.oid = con.conrelid
         WHERE t.relname = 'metric'
           AND con.contype = 'u'
           AND pg_get_constraintdef(con.oid) = 'UNIQUE (name)'
    LOOP
        EXECUTE format('ALTER TABLE metric DROP CONSTRAINT %I', c.name);
    END LOOP;

    FOR c IN
        SELECT i.relname AS name
          FROM pg_index x
          JOIN pg_class t ON t.oid = x.indrelid
          JOIN pg_class i ON i.oid = x.indexrelid
         WHERE t.relname = 'metric'
           AND x.indisunique
           AND x.indnatts = 1
           AND pg_get_indexdef(x.indexrelid) LIKE '%(name)%'
    LOOP
        EXECUTE format('DROP INDEX IF EXISTS %I', c.name);
    END LOOP;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uk_metric_datasource_name ON metric (datasource_id, name);
