-- ============================================================
-- V4: 语义层业界差距补齐
-- 1. 指标级筛选器（口径固化：如"退款GMV"= status='refunded' 的 GMV）
--    存 JSON 数组: [{"dim":"status","op":"=","value":"refunded"}]
--    查询时编译为条件聚合 CASE WHEN（不影响同查询的其它指标）
-- ============================================================

ALTER TABLE metric ADD COLUMN IF NOT EXISTS metric_filters TEXT;
