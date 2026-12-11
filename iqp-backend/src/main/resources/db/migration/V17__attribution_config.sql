-- 指标波动归因：可调参数（LLM 解读可开关、可设超时，避免外部服务抖动拖慢接口）
INSERT INTO app_config (config_key, config_value, description) VALUES
    ('insight.attribution.llm-enabled', 'true', '归因结论是否调用 LLM 改写；关闭后使用规则文案'),
    ('insight.attribution.llm-timeout-ms', '8000', '归因结论 LLM 超时（毫秒），超时降级规则文案')
ON CONFLICT (config_key) DO NOTHING;