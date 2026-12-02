import * as echarts from 'echarts'

const COLORS = ['#1e40af', '#3b82f6', '#10b981', '#c559f0', '#94a3b8']

export function buildChartOption(chart, columns, rows) {
  if (!chart) return null
  if (chart.type === 'forecast') return buildForecastOption(chart)
  const allowed = ['line', 'bar', 'pie', 'table']
  if (!allowed.includes(chart.type)) return null
  if (chart.type === 'table') return null
  if (!Array.isArray(columns) || !Array.isArray(rows) || rows.length === 0) return null
  const x = chart.x
  const y = Array.isArray(chart.y) ? chart.y : []
  if (!x || !columns.includes(x) || y.length === 0 || y.some((name) => !columns.includes(name))) {
    return null
  }
  const series = y.map((name) => ({
    name,
    type: chart.type === 'pie' ? 'pie' : chart.type,
    data: rows.map((r) => (chart.type === 'pie' ? { name: r[x], value: r[name] } : r[name]))
  }))
  return {
    color: COLORS,
    title: { text: chart.title || '', left: 'center', textStyle: { fontSize: 14, fontWeight: 600, color: '#0f172a' } },
    tooltip: { trigger: chart.type === 'pie' ? 'item' : 'axis' },
    legend: y.length > 1 ? { top: 28 } : undefined,
    xAxis: chart.type === 'pie' ? undefined : {
      type: 'category',
      data: rows.map((r) => r[x]),
      axisLine: { lineStyle: { color: '#e5e7eb' } },
      axisLabel: { color: '#64748b' }
    },
    yAxis: chart.type === 'pie' ? undefined : {
      type: 'value',
      splitLine: { lineStyle: { color: '#f1f5f9' } },
      axisLabel: { color: '#64748b' }
    },
    series
  }
}

/** 预测图表：历史实线 + 预测虚线 + 80% 置信带（stack 面积） */
function buildForecastOption(chart) {
  const history = chart.history || []
  const forecast = chart.forecast || []
  const dates = [...history.map((p) => p.date), ...forecast.map((p) => p.date)]
  return {
    color: COLORS,
    title: { text: chart.title || '趋势预测', left: 'center', textStyle: { fontSize: 14, fontWeight: 600, color: '#0f172a' } },
    tooltip: { trigger: 'axis' },
    legend: { top: 28, data: ['历史', '预测'] },
    xAxis: {
      type: 'category',
      data: dates,
      axisLine: { lineStyle: { color: '#e5e7eb' } },
      axisLabel: { color: '#64748b' }
    },
    yAxis: {
      type: 'value',
      splitLine: { lineStyle: { color: '#f1f5f9' } },
      axisLabel: { color: '#64748b' }
    },
    series: [
      {
        name: '历史',
        type: 'line',
        showSymbol: false,
        data: history.map((p) => [p.date, p.value])
      },
      {
        name: '预测',
        type: 'line',
        showSymbol: false,
        lineStyle: { type: 'dashed' },
        data: forecast.map((p) => [p.date, p.value])
      },
      {
        name: '置信下界',
        type: 'line',
        stack: 'confidence',
        data: forecast.map((p) => [p.date, p.lower]),
        lineStyle: { opacity: 0 },
        symbol: 'none',
        silent: true,
        tooltip: { show: false },
        legendHoverLink: false
      },
      {
        name: '置信区间',
        type: 'line',
        stack: 'confidence',
        data: forecast.map((p) => [p.date, Math.max(0, (p.upper || 0) - (p.lower || 0))]),
        lineStyle: { opacity: 0 },
        symbol: 'none',
        areaStyle: { color: 'rgba(59, 130, 246, 0.15)' },
        silent: true,
        tooltip: { show: false },
        legendHoverLink: false
      }
    ]
  }
}
