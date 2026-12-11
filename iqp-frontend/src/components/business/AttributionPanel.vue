<template>
  <div class="attr-panel" v-loading="loading">
    <div class="attr-toolbar">
      <div class="attr-title">
        <span class="attr-name">{{ data?.label || metric }}</span>
        <span class="attr-sub" v-if="data?.period">
          {{ data.period.start }} ~ {{ data.period.end }}
          <em>对比 {{ data.period.prevStart }} ~ {{ data.period.prevEnd }}</em>
        </span>
      </div>
      <div class="attr-controls">
        <el-date-picker v-model="range" type="daterange" size="small" value-format="YYYY-MM-DD"
          :clearable="false" start-placeholder="开始" end-placeholder="结束" style="width:240px"
          @change="load" />
        <AppSelect v-model="cmp" :options="compareOptions" width="110px" @change="load" />
      </div>
    </div>

    <div class="attr-cards">
      <div class="attr-card">
        <div class="attr-k">当期</div>
        <div class="attr-v">{{ num(total.cur) }}</div>
      </div>
      <div class="attr-card">
        <div class="attr-k">上期</div>
        <div class="attr-v">{{ num(total.prev) }}</div>
      </div>
      <div class="attr-card">
        <div class="attr-k">变化</div>
        <div class="attr-v" :class="signClass(total.change)">{{ signed(total.change) }}</div>
      </div>
      <div class="attr-card">
        <div class="attr-k">变化率</div>
        <div class="attr-v" :class="signClass(total.change)">{{ total.changeRate == null ? '无基期' : pct(total.changeRate) }}</div>
      </div>
    </div>

    <div v-if="candidates.length" class="attr-dims">
      <span class="attr-dims-label">拆解维度</span>
      <button v-for="d in candidates" :key="d.name" class="chip"
        :class="{ active: d.name === dim }" @click="pickDim(d.name)">{{ d.label || d.name }}</button>
    </div>

    <div v-if="data && data.mode === 'NO_BASE'" class="attr-hint">
      上一期没有可对比数据，只展示当期总量；请调整时间范围或对比周期。
    </div>
    <div v-if="data && data.mode === 'FLAT'" class="attr-hint">
      总量基本持平，贡献度不具解释意义，下方按绝对变化量排序。
    </div>
    <div v-if="data && data.mode === 'NON_ADDITIVE'" class="attr-hint">
      比率/派生类指标不可加，总量变化不等于各成员变化之和，因此不做贡献度拆分，仅展示各成员自身对比。
    </div>

    <div v-if="chartOption" class="attr-chart">
      <ChartView :option="chartOption" />
    </div>

    <div v-if="data?.summary" class="attr-summary">
      <span class="attr-badge">{{ data.summarySource === 'LLM' ? 'AI 解读' : '规则解读' }}</span>
      <p>{{ data.summary }}</p>
    </div>

    <DataTable v-if="rows.length" :data="rows" :columns="tableColumns" row-key="member">
      <template #cell-change="{ row }">
        <span :class="signClass(row.change)">{{ signed(row.change) }}</span>
      </template>
      <template #cell-changeRate="{ row }">
        {{ row.changeRate == null ? '—' : pct(row.changeRate) }}
      </template>
      <template #cell-contribution="{ row }">
        {{ row.contribution == null ? '—' : pct(row.contribution) }}
      </template>
    </DataTable>
    <el-empty v-else-if="!loading && !dim" description="选择一个维度，查看变化由谁贡献" :image-size="60" />
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { attributeMetric } from '@/api'
import ChartView from '@/components/business/ChartView.vue'
import { AppSelect, DataTable } from '@/components/base'

const props = defineProps({
  datasourceId: { type: Number, required: true },
  metric: { type: String, required: true },
  start: { type: String, default: '' },
  end: { type: String, default: '' },
  comparison: { type: String, default: 'MOM' },
  dimension: { type: String, default: '' }
})

const compareOptions = [
  { label: '环比', value: 'MOM' },
  { label: '同比', value: 'YOY' },
  { label: '日环比', value: 'DOD' }
]

const columns = [
  { prop: 'member', label: '成员', minWidth: 120 },
  { prop: 'cur', label: '当期', width: 130, formatter: (row) => num(row.cur) },
  { prop: 'prev', label: '上期', width: 130, formatter: (row) => num(row.prev) },
  { prop: 'change', label: '变化', width: 130, slot: 'cell-change' },
  { prop: 'changeRate', label: '变化率', width: 110, slot: 'cell-changeRate' }
]

const contributable = computed(() => (data.value?.items || []).some((i) => i.contribution != null))

const tableColumns = computed(() => (contributable.value
  ? [...columns, { prop: 'contribution', label: '贡献度', width: 110, slot: 'cell-contribution' }]
  : columns))

const loading = ref(false)
const data = ref(null)
const range = ref([props.start || lastMonthStart(), props.end || lastMonthEnd()])
const cmp = ref(props.comparison || 'MOM')
const dim = ref(props.dimension || '')

const total = computed(() => ({
  cur: data.value?.total?.cur,
  prev: data.value?.total?.prev,
  change: data.value?.total?.change,
  changeRate: data.value?.total?.changeRate
}))
const candidates = computed(() => data.value?.candidateDimensions || [])

const rows = computed(() => {
  const d = data.value
  if (!d || !d.dimension) return []
  const list = (d.items || []).map((i) => ({ ...i }))
  if (d.others && Number(d.others.change || 0) !== 0) {
    list.push({ ...d.others, member: d.others.member || '其他' })
  }
  return list
})

const chartOption = computed(() => {
  const d = data.value
  if (!d || !d.dimension || !rows.value.length) return null
  const steps = rows.value
  let cum = 0
  const base = []
  const bars = []
  steps.forEach((s) => {
    const v = Number(s.change) || 0
    const start = v >= 0 ? cum : cum + v
    base.push(round(start))
    bars.push({
      value: round(Math.abs(v)),
      itemStyle: { color: v >= 0 ? '#2f9e6f' : '#e06c5a', borderRadius: [3, 3, 0, 0] }
    })
    cum += v
  })
  return {
    grid: { left: 12, right: 20, top: 32, bottom: 8, containLabel: true },
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: (params) => {
        const i = params[0]?.dataIndex ?? 0
        const s = steps[i]
        return `${s.member}<br/>变化 ${signed(s.change)}<br/>贡献 ${s.contribution == null ? '—' : pct(s.contribution)}`
      }
    },
    xAxis: {
      type: 'category',
      data: steps.map((s) => s.member),
      axisLabel: { interval: 0, width: 80, overflow: 'truncate' }
    },
    yAxis: { type: 'value', splitLine: { lineStyle: { color: '#eef2f7' } } },
    series: [
      { name: 'base', type: 'bar', stack: 'wf', silent: true, itemStyle: { color: 'transparent' }, data: base },
      {
        name: '变化',
        type: 'bar',
        stack: 'wf',
        barMaxWidth: 44,
        data: bars,
        label: {
          show: true,
          position: 'top',
          formatter: (p) => signed(steps[p.dataIndex].change)
        }
      }
    ]
  }
})

function round(v) {
  return Math.round(v * 100) / 100
}

function num(v) {
  if (v === null || v === undefined || v === '') return '—'
  const n = Number(v)
  if (Number.isNaN(n)) return String(v)
  return n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

function signed(v) {
  if (v === null || v === undefined || v === '') return '—'
  const n = Number(v)
  if (Number.isNaN(n)) return String(v)
  const text = num(Math.abs(n))
  return n > 0 ? `+${text}` : n < 0 ? `-${text}` : text
}

function pct(v) {
  const n = Number(v)
  if (Number.isNaN(n)) return '—'
  return (n * 100).toFixed(1) + '%'
}

function signClass(v) {
  const n = Number(v)
  if (!n) return ''
  return n > 0 ? 'up' : 'down'
}

function pickDim(name) {
  dim.value = name
  load()
}

function pad(n) {
  return String(n).padStart(2, '0')
}

function lastMonthStart() {
  const now = new Date()
  const first = new Date(now.getFullYear(), now.getMonth() - 1, 1)
  return `${first.getFullYear()}-${pad(first.getMonth() + 1)}-01`
}

function lastMonthEnd() {
  const now = new Date()
  const first = new Date(now.getFullYear(), now.getMonth(), 1)
  const last = new Date(first.getTime() - 86400000)
  return `${last.getFullYear()}-${pad(last.getMonth() + 1)}-${pad(last.getDate())}`
}

async function load() {
  if (!props.datasourceId || !props.metric) return
  if (!range.value || range.value.length !== 2) return
  loading.value = true
  try {
    data.value = await attributeMetric({
      datasourceId: props.datasourceId,
      metric: props.metric,
      timeRange: { start: range.value[0], end: range.value[1] },
      comparison: cmp.value,
      dimension: dim.value || null,
      topN: 6
    })
    if (!dim.value && data.value?.candidateDimensions?.length) {
      dim.value = data.value.candidateDimensions[0].name
      await load()
    }
  } catch (e) {
    data.value = null
  } finally {
    loading.value = false
  }
}

watch(() => [props.datasourceId, props.metric], () => {
  dim.value = props.dimension || ''
  if (props.start && props.end) {
    range.value = [props.start, props.end]
  }
  load()
}, { immediate: true })
</script>

<style scoped>
.attr-panel { display: flex; flex-direction: column; gap: 14px; }
.attr-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.attr-title { display: flex; flex-direction: column; gap: 2px; }
.attr-name { font-size: 16px; font-weight: 600; color: #1f2937; }
.attr-sub { font-size: 12px; color: #7b8794; }
.attr-sub em { font-style: normal; color: #9aa5b1; margin-left: 6px; }
.attr-controls { display: flex; align-items: center; gap: 8px; }
.attr-cards { display: grid; grid-template-columns: repeat(4, 1fr); gap: 10px; }
.attr-card { background: #f7f9fc; border: 1px solid #eef2f7; border-radius: 10px; padding: 10px 12px; }
.attr-k { font-size: 12px; color: #7b8794; margin-bottom: 4px; }
.attr-v { font-size: 17px; font-weight: 600; color: #1f2937; font-variant-numeric: tabular-nums; }
.attr-v.up { color: #2f9e6f; }
.attr-v.down { color: #e06c5a; }
.attr-dims { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.attr-dims-label { font-size: 12px; color: #7b8794; }
.chip { border: 1px solid #dde3ea; background: #fff; color: #475467; border-radius: 14px; padding: 3px 12px; font-size: 12px; cursor: pointer; }
.chip.active { border-color: #409eff; color: #409eff; background: #eef5ff; }
.attr-chart { background: #fff; border: 1px solid #eef2f7; border-radius: 10px; padding: 6px 6px 0; }
.attr-hint { font-size: 12px; color: #b45309; background: #fffbeb; border: 1px solid #fde68a; border-radius: 8px; padding: 8px 10px; }
.attr-summary { background: #f4f8ff; border: 1px solid #dbe7fb; border-radius: 10px; padding: 10px 12px; }
.attr-summary p { margin: 6px 0 0; font-size: 13px; line-height: 1.7; color: #334155; }
.attr-badge { font-size: 11px; color: #2563eb; background: #e2edff; border-radius: 10px; padding: 2px 8px; }
.up { color: #2f9e6f; }
.down { color: #e06c5a; }
</style>