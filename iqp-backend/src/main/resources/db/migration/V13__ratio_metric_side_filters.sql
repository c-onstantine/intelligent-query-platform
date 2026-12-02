-- RATIO 指标对齐 dbt ratio 语义：分子分母改为引用指标，口径筛选拆分到分子/分母两侧
ALTER TABLE metric ADD COLUMN IF NOT EXISTS numerator_filters TEXT;
ALTER TABLE metric ADD COLUMN IF NOT EXISTS denominator_filters TEXT;
