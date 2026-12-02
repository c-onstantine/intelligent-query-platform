/**
 * 界面展示用的中文标签。
 *
 * 后端枚举值（SIMPLE / SEMANTIC / INTENT ...）保持不变，只在这里做展示映射，
 * 保证界面口径与《指标管理配置与使用教程》等文档一致。
 */

/** 意图（ChatService 返回的 intent） */
export const INTENT_LABELS = {
  QUERY_METRIC: '指标问数',
  QUERY_TABLE: '明细问数',
  PREDICT: '趋势预测',
  GREETING: '闲聊问候',
  OUT_OF_SCOPE: '超出范围',
  CLARIFY: '需要澄清'
}

/** 问数通道（routeChannel） */
export const CHANNEL_LABELS = {
  SEMANTIC: '语义指标',
  NL2SQL: '自由问数'
}

/** LLM 调用步骤（step） */
export const STEP_LABELS = {
  INTENT: '意图识别',
  NL2SQL: 'SQL 生成',
  SUMMARY: '结果总结',
  FORECAST: '趋势预测',
  RECOMMEND: '问题推荐',
  MCP_QUERY: 'MCP 查询'
}

/** 执行状态（SUCCESS / ERROR） */
export const RUN_STATUS_LABELS = {
  SUCCESS: '成功',
  ERROR: '失败'
}

/** 评测案例类型 */
export const CASE_TYPE_LABELS = {
  GOLDEN: '标准答案',
  BAD_CASE: '错题案例'
}

/** 按映射取中文标签，没有映射时回退原值 */
export function labelOf(map, value, fallback = '—') {
  if (value === null || value === undefined || value === '') return fallback
  return map[value] || value
}
