<template>
  <div class="metric-page">
    <div class="stat-row">
      <div class="stat-card">
        <div class="stat-num">{{ summary.total }}</div>
        <div class="stat-label">指标总数</div>
      </div>
      <div class="stat-card">
        <div class="stat-num stat-success">{{ summary.enabled }}</div>
        <div class="stat-label">启用中</div>
      </div>
      <div class="stat-card">
        <div class="stat-num stat-muted">{{ summary.disabled }}</div>
        <div class="stat-label">已停用</div>
      </div>
    </div>

    <div class="type-bar">
      <span class="type-bar-label">类型分布</span>
      <button class="type-chip" :class="{ active: !query.metricType }" @click="filterType(null)">
        全部 <span class="type-chip-num">{{ summary.total }}</span>
      </button>
      <button v-for="t in typeStats" :key="t.value" class="type-chip"
        :class="{ active: query.metricType === t.value }" @click="filterType(t.value)">
        {{ t.label }} <span class="type-chip-num">{{ t.count }}</span>
      </button>
    </div>

    <AdminCard :title="`指标目录（${list.length}）`">
      <template #actions>
        <AppButton type="primary" @click="openCreate">＋ 新增指标</AppButton>
        <AppButton v-if="userStore.isAdmin" type="warning" :loading="revectorizing" @click="handleRevectorize">
          重构向量库
        </AppButton>
      </template>
      <FilterBar>
        <DataSourceSelect v-model="datasourceId" placeholder="选择数据源" width="220px" @change="loadAll" />
        <AppInput v-model="query.keyword" placeholder="搜索指标名 / 业务名" width="240px"
          @keyup.enter="load" @clear="load" />
        <AppButton @click="load">搜索</AppButton>
      </FilterBar>
      <DataTable :data="list" :columns="columns" :actions-width="250">
        <template #cell-type="{ row }"><StatusTag :value="row.metricType" :map="TYPE_MAP" /></template>
        <template #cell-define="{ row }">{{ defineText(row) }}</template>
        <template #cell-enabled="{ row }">
          <el-switch v-model="row.enabled" :active-value="1" :inactive-value="0" size="small" @change="toggleEnabled(row)" />
        </template>
        <template #actions="{ row }">
          <TableAction @click="openEdit(row)">编辑</TableAction>
          <TableAction @click="preview(row)">SQL预览</TableAction>
          <TableAction @click="openAttribution(row)">归因</TableAction>
          <TableAction type="danger" @click="remove(row)">删除</TableAction>
        </template>
      </DataTable>
    </AdminCard>

    <!-- 新增 / 编辑 -->
    <FormDialog v-model="dialog" :title="form.id ? '编辑指标：' + form.label : '新增指标'" width="760px" :loading="saving" @confirm="save">
      <div class="metric-dialog-body">
        <el-form :model="form" label-width="92px" class="metric-form">
          <div class="form-section first">
            <div class="section-head"><span class="section-title">基本信息</span></div>
            <el-form-item>
              <template #label>类型<FieldTip content="单度量/比率/表达式，创建后不可修改。决定指标的 SQL 生成方式：单度量=一个聚合，比率=分子/分母，表达式=引用其它指标做四则运算" /></template>
              <el-radio-group v-model="form.metricType" :disabled="!!form.id">
                <el-radio-button label="SIMPLE">单度量</el-radio-button>
                <el-radio-button label="RATIO">比率</el-radio-button>
                <el-radio-button label="DERIVED">表达式</el-radio-button>
                <el-radio-button label="CUMULATIVE">累计</el-radio-button>
                <el-radio-button label="CONVERSION">转化</el-radio-button>
              </el-radio-group>
            </el-form-item>
            <div class="form-grid cols-2">
              <el-form-item>
                <template #label>指标名<FieldTip content="英文蛇形命名，同一数据源内唯一，用于表达式引用和 SQL 别名。如 account_enable_rate" /></template>
                <AppInput v-model="form.name" placeholder="字母数字下划线，同一数据源内唯一" />
              </el-form-item>
              <el-form-item>
                <template #label>业务名称<FieldTip content="中文业务名，参与向量召回。用用户嘴里的叫法，如「账户启用率」，而非技术名" /></template>
                <AppInput v-model="form.label" />
              </el-form-item>
            </div>
            <el-form-item>
              <template #label>描述<FieldTip content="拼入向量文本，写清口径能显著提升召回准确率。多个近似指标并存时写清差异点" /></template>
              <AppInput v-model="form.description" type="textarea" :rows="2" />
            </el-form-item>
          </div>

          <div class="form-section">
            <div class="section-head">
              <span class="section-title">口径定义</span>
              <span class="section-sub">{{ typeDescription }}</span>
            </div>

            <template v-if="form.metricType === 'SIMPLE'">
              <div class="form-grid cols-2">
                <el-form-item>
                  <template #label>语义模型<FieldTip content="指标的 SQL 来源模型，度量和维度选项来自该模型的配置。单度量类型必选" /></template>
                  <AppSelect v-model="form.modelId" :options="modelOptions" filterable width="100%"
                    placeholder="选择模型" @change="onModelChange" />
                </el-form-item>
                <el-form-item>
                  <template #label>度量<FieldTip content="被聚合统计的字段加聚合方式，如 amount 求和 = 总销售额。选项来自所选语义模型的度量定义" /></template>
                  <AppSelect v-model="form.measureName" :options="measureSelectOptions" filterable width="100%"
                    :disabled="!form.modelId" placeholder="选择度量" />
                </el-form-item>
              </div>
            </template>

            <template v-if="isRatioType">
              <div class="form-grid cols-2">
                <el-form-item>
                  <template #label>{{ form.metricType === 'CONVERSION' ? '转化分子' : '分子指标' }}<FieldTip content="比率的分子，引用一个已创建的指标（如「活跃用户数」）。转化指标同样使用分子/分母口径" /></template>
                  <AppSelect v-model="form.numeratorMeasure" :options="metricOptions" filterable width="100%"
                    placeholder="选择指标" @change="onNumChange" />
                </el-form-item>
                <el-form-item>
                  <template #label>{{ form.metricType === 'CONVERSION' ? '转化分母' : '分母指标' }}<FieldTip content="比率的分母，引用一个已创建的指标（如「用户总数」）。分母为 0 时结果为空而非报错" /></template>
                  <AppSelect v-model="form.denominatorMeasure" :options="metricOptions" filterable width="100%"
                    placeholder="选择指标" @change="onDenChange" />
                </el-form-item>
              </div>
              <div v-if="form.metricType === 'CONVERSION'" class="form-grid cols-2">
                <el-form-item>
                  <template #label>转化实体<FieldTip content="计算转化所用的实体字段，通常是用户/订单 ID 类字段，可选" /></template>
                  <AppSelect v-model="form.conversionEntity" :options="conversionEntityOptions" filterable width="100%"
                    allow-create placeholder="选择实体字段，可选" :disabled="!numModelDetail" />
                </el-form-item>
                <el-form-item>
                  <template #label>转化窗口<FieldTip content="从首次触达到完成转化允许的最大天数" /></template>
                  <el-input-number v-model="form.conversionWindowDays" :min="1" :max="365"
                    controls-position="right" class="num-input" />
                  <span class="unit-text">天</span>
                </el-form-item>
              </div>
              <div class="filter-stack">
                <MetricFilterRows title="分子口径筛选器" :filters="form.numeratorFilters"
                  :dim-options="numFilterDimOptions" :disabled="!numModelDetail"
                  empty-disabled="先选择分子指标" tip="只作用于分子指标，与分母筛选、查询时过滤相互独立" />
                <MetricFilterRows title="分母口径筛选器" :filters="form.denominatorFilters"
                  :dim-options="denFilterDimOptions" :disabled="!denModelDetail"
                  empty-disabled="先选择分母指标" tip="只作用于分母指标" />
              </div>
            </template>

            <template v-if="form.metricType === 'SIMPLE'">
              <MetricFilterRows title="口径筛选器" :filters="form.metricFilters"
                :dim-options="filterDimensionOptions" :disabled="!form.modelId"
                empty-disabled="先选择语义模型" tip="固化指标口径，查询时自动生效，只作用于本指标" />
            </template>

            <template v-if="form.metricType === 'DERIVED'">
              <el-form-item>
                <template #label>表达式<FieldTip content="用方括号引用其它指标的指标名（英文名，如 paid_gmv）做四则运算，如 [active_users] / [total_users] * 100。支持 + - * / ( ) 与 ROUND/ABS/GREATEST/LEAST/COALESCE" /></template>
                <AppInput v-model="form.expression" type="textarea" :rows="4"
                  placeholder="如 ROUND([paid_gmv] / [paid_orders], 2)" />
                <div class="form-tip">用方括号引用其它指标的指标名；支持 + - * / ( ) 与 ROUND/ABS/GREATEST/LEAST/COALESCE</div>
              </el-form-item>
              <el-form-item>
                <template #label>插入引用<FieldTip content="快速插入已创建的指标名到表达式，方括号自动补全" /></template>
                <AppSelect v-model="tempRef" :options="refMetricOptions" filterable width="320px"
                  placeholder="选择指标插入表达式" @change="insertRef" />
              </el-form-item>
            </template>

            <template v-if="form.metricType === 'CUMULATIVE'">
              <div class="form-grid cols-2">
                <el-form-item>
                  <template #label>基础指标<FieldTip content="累计指标基于一个已启用的单度量指标做时间窗口累计，如「销售额 YTD」" /></template>
                  <AppSelect v-model="form.measureName" :options="metricOptions" filterable width="100%"
                    placeholder="选择基础指标" />
                </el-form-item>
                <el-form-item label="累计方式">
                  <AppSelect v-model="form.cumulativeType" :options="cumulativeTypeOptions"
                    :clearable="false" width="100%" />
                </el-form-item>
              </div>
              <el-form-item v-if="form.cumulativeType === 'ROLLING'" label="滚动天数">
                <el-input-number v-model="form.cumulativeWindow" :min="1" :max="365"
                  controls-position="right" class="num-input" />
                <span class="unit-text">天</span>
              </el-form-item>
            </template>
          </div>

          <div class="form-section">
            <div class="section-head">
              <span class="section-title">展示与归属</span>
              <span class="section-sub">归属数据源：{{ currentDatasourceLabel }}</span>
            </div>
            <div class="form-grid cols-3">
              <el-form-item label="单位"><AppInput v-model="form.unit" placeholder="元 / % / 单" /></el-form-item>
              <el-form-item label="格式">
                <AppSelect v-model="form.format" :options="formatOptions" :clearable="false" width="100%" />
              </el-form-item>
              <el-form-item>
                <template #label>小数位<FieldTip content="展示时保留的小数位，仅影响结果展示，不影响计算" /></template>
                <AppSelect v-model="form.decimalScale" :options="decimalOptions" :clearable="false" width="100%" />
              </el-form-item>
            </div>
            <div class="form-grid cols-2">
              <el-form-item label="负责人"><AppInput v-model="form.owner" placeholder="可选" /></el-form-item>
              <el-form-item>
                <template #label>标签<FieldTip content="逗号分隔的业务关键词，拼入向量文本提升召回命中率。如「账户,用户,活跃」。建议 2-3 个" /></template>
                <AppInput v-model="form.tags" placeholder="逗号分隔，可选" />
              </el-form-item>
            </div>
            <el-form-item label="启用" class="switch-item">
              <el-switch v-model="form.enabled" :active-value="1" :inactive-value="0" />
            </el-form-item>
          </div>
        </el-form>
      </div>
    </FormDialog>

    <!-- SQL 预览 -->
    <el-dialog v-model="previewDialog" title="SQL 预览" width="680px">
      <CodeBlock :code="previewText" :copyable="true" />
      <div v-if="previewParams.length" class="sql-params">参数：{{ previewParams.join('、') }}</div>
    </el-dialog>

    <!-- 波动归因 -->
    <el-drawer v-model="attrDrawer" title="指标波动归因" size="820px" destroy-on-close>
      <AttributionPanel v-if="attrCtx" v-bind="attrCtx" />
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listMetrics, getMetric, createMetric, updateMetric, deleteMetric,
  previewMetric, listSemanticModels, getSemanticModel,
  revectorizeMetricsBatch
} from '@/api'
import { confirmDelete } from '@/utils/confirm'
import AdminCard from '@/components/common/AdminCard.vue'
import FormDialog from '@/components/common/FormDialog.vue'
import CodeBlock from '@/components/common/CodeBlock.vue'
import DataSourceSelect from '@/components/business/DataSourceSelect.vue'
import MetricFilterRows from '@/components/business/MetricFilterRows.vue'
import AttributionPanel from '@/components/business/AttributionPanel.vue'
import { AppButton, AppInput, AppSelect, DataTable, TableAction, StatusTag, FilterBar } from '@/components/base'
import { useUserStore } from '@/store/user'
import { useDataSources } from '@/composables/useDataSources'

const userStore = useUserStore()
const { dataSources, ensureLoaded } = useDataSources()

const datasourceId = ref(null)

const list = ref([])
const statsMetrics = ref([])
const models = ref([])
const refMetrics = ref([])
const query = reactive({ metricType: null, keyword: '' })
const dialog = ref(false)
const saving = ref(false)
const previewDialog = ref(false)
const previewText = ref('')
const previewParams = ref([])
const modelDetail = ref(null)
const numModelDetail = ref(null)
const attrDrawer = ref(false)
const attrCtx = ref(null)
const denModelDetail = ref(null)
const tempRef = ref(null)
const revectorizing = ref(false)

const currentDatasourceLabel = computed(() => {
  const id = form.datasourceId || datasourceId.value
  const ds = dataSources.value.find(d => d.id === id)
  return ds?.name || '未选择'
})

const TYPE_MAP = {
  SIMPLE: { text: '单度量', type: 'primary' },
  RATIO: { text: '比率', type: 'warning' },
  DERIVED: { text: '表达式', type: 'success' },
  CUMULATIVE: { text: '累计', type: 'info' },
  CONVERSION: { text: '转化', type: 'danger' }
}

const typeOptions = [
  { label: '单度量', value: 'SIMPLE' },
  { label: '比率', value: 'RATIO' },
  { label: '表达式', value: 'DERIVED' },
  { label: '累计', value: 'CUMULATIVE' },
  { label: '转化', value: 'CONVERSION' }
]

const formatOptions = [
  { label: '数值', value: 'number' },
  { label: '百分比', value: 'percent' },
  { label: '金额', value: 'currency' }
]

const decimalOptions = [0, 1, 2, 3, 4, 5, 6].map(n => ({ label: `${n} 位`, value: n }))

const cumulativeTypeOptions = [
  { label: '月初至今 MTD', value: 'MTD' },
  { label: '年初至今 YTD', value: 'YTD' },
  { label: '滚动窗口 ROLLING', value: 'ROLLING' }
]

const isRatioType = computed(() => form.metricType === 'RATIO' || form.metricType === 'CONVERSION')

const typeDescription = computed(() => ({
  SIMPLE: '一个度量 + 聚合方式，生成单条聚合 SQL',
  RATIO: '两个指标的比值（须同一数据源），自带除零保护',
  DERIVED: '引用多个指标做四则运算（须同一数据源）',
  CUMULATIVE: '基于基础指标做 MTD / YTD / 滚动累计',
  CONVERSION: '转化分子 / 分母口径，可设转化窗口'
}[form.metricType] || ''))

const columns = [
  { prop: 'name', label: '指标名', minWidth: 150, showOverflowTooltip: true },
  { prop: 'label', label: '业务名称', minWidth: 130, showOverflowTooltip: true },
  { key: 'type', label: '类型', width: 110, align: 'center', slot: 'type' },
  { key: 'define', label: '定义 / 表达式', minWidth: 220, slot: 'define', showOverflowTooltip: true },
  { prop: 'owner', label: '负责人', width: 90, showOverflowTooltip: true },
  { key: 'enabled', label: '启用', width: 70, align: 'center', slot: 'enabled' }
]

const summary = computed(() => ({
  total: statsMetrics.value.length,
  enabled: statsMetrics.value.filter(m => m.enabled === 1).length,
  disabled: statsMetrics.value.filter(m => m.enabled !== 1).length
}))

const typeStats = computed(() => {
  const counts = {}
  for (const m of statsMetrics.value) {
    counts[m.metricType] = (counts[m.metricType] || 0) + 1
  }
  return typeOptions.map(t => ({ ...t, count: counts[t.value] || 0 }))
})

function filterType(value) {
  query.metricType = value
  load()
}

const measureOptions = computed(() => (modelDetail.value && modelDetail.value.measures) || [])
const dimensionOptions = computed(() => (modelDetail.value && modelDetail.value.dimensions) || [])

const modelOptions = computed(() =>
  models.value.map(m => ({ label: m.label + '（' + m.name + '）', value: m.id }))
)
const measureSelectOptions = computed(() =>
  measureOptions.value.map(m => ({ label: m.name + '（' + (m.label || '') + '）', value: m.name }))
)
const filterDimensionOptions = computed(() =>
  dimensionOptions.value.map(d => ({ label: d.name + (d.label ? '（' + d.label + '）' : ''), value: d.name }))
)
const refMetricOptions = computed(() =>
  refMetrics.value.map(m => ({ label: m.label + '（' + m.name + '）', value: m.name }))
)
const metricOptions = computed(() =>
  refMetrics.value.map(m => ({ label: m.label + '（' + m.name + '）', value: m.name }))
)
const numFilterDimOptions = computed(() =>
  ((numModelDetail.value && numModelDetail.value.dimensions) || [])
    .map(d => ({ label: d.name + (d.label ? '（' + d.label + '）' : ''), value: d.name }))
)
const denFilterDimOptions = computed(() =>
  ((denModelDetail.value && denModelDetail.value.dimensions) || [])
    .map(d => ({ label: d.name + (d.label ? '（' + d.label + '）' : ''), value: d.name }))
)
/** 转化实体候选：分子指标所在模型的维度 + 度量字段 */
const conversionEntityOptions = computed(() => {
  const detail = numModelDetail.value
  if (!detail) return []
  const names = [
    ...((detail.dimensions) || []).map(d => d.name),
    ...((detail.measures) || []).map(m => m.name)
  ]
  const cur = form.conversionEntity
  const opts = [...new Set(names)].filter(Boolean).map(n => ({ label: n, value: n }))
  if (cur && !opts.some(o => o.value === cur)) {
    return [{ label: cur, value: cur }, ...opts]
  }
  return opts
})

function emptyForm() {
  return {
    id: null, name: '', label: '', description: '',
    metricType: 'SIMPLE', modelId: null,
    measureName: '', numeratorMeasure: '', denominatorMeasure: '', expression: '',
    cumulativeType: 'MTD', cumulativeWindow: 30, conversionEntity: '', conversionWindowDays: 7,
    metricFilters: [], numeratorFilters: [], denominatorFilters: [],
    unit: '', format: 'number', decimalScale: 2,
    owner: '', tags: '', enabled: 1
  }
}
const form = reactive(emptyForm())

onMounted(async () => {
  await ensureLoaded()
  datasourceId.value = dataSources.value[0]?.id ?? null
  await loadAll()
})

async function loadAll() {
  models.value = datasourceId.value
    ? (await listSemanticModels({ datasourceId: datasourceId.value })) || []
    : []
  await Promise.all([load(), loadStats()])
}

async function load() {
  const params = {}
  if (datasourceId.value) params.datasourceId = datasourceId.value
  if (query.metricType) params.metricType = query.metricType
  if (query.keyword) params.keyword = query.keyword
  list.value = (await listMetrics(params)) || []
}

/** 统计口径只按数据源过滤，不受类型/关键词筛选影响 */
async function loadStats() {
  statsMetrics.value = datasourceId.value
    ? ((await listMetrics({ datasourceId: datasourceId.value })) || [])
    : []
}

function defineText(row) {
  if (row.metricType === 'SIMPLE') return row.measureName || '-'
  if (row.metricType === 'RATIO' || row.metricType === 'CONVERSION') {
    return `${row.numeratorMeasure} / ${row.denominatorMeasure}`
  }
  if (row.metricType === 'CUMULATIVE') {
    return `${row.measureName} · ${row.cumulativeType || 'MTD'}${row.cumulativeWindow ? ' · ' + row.cumulativeWindow + '天' : ''}`
  }
  return row.expression || '-'
}

function openCreate() {
  if (!datasourceId.value) {
    ElMessage.warning('请先选择数据源')
    return
  }
  Object.assign(form, emptyForm())
  modelDetail.value = null
  numModelDetail.value = null
  denModelDetail.value = null
  tempRef.value = null
  refMetrics.value = statsMetrics.value.length ? statsMetrics.value : list.value
  dialog.value = true
}

async function loadModelDetail(modelId) {
  return modelId ? ((await getSemanticModel(modelId)) || null) : null
}

async function onNumChange() {
  form.numeratorMeasure = form.numeratorMeasure || ''
  const m = refMetrics.value.find(x => x.name === form.numeratorMeasure)
  numModelDetail.value = m ? await loadModelDetail(m.modelId) : null
}

async function onDenChange() {
  form.denominatorMeasure = form.denominatorMeasure || ''
  const m = refMetrics.value.find(x => x.name === form.denominatorMeasure)
  denModelDetail.value = m ? await loadModelDetail(m.modelId) : null
}

async function openEdit(row) {
  const m = await getMetric(row.id)
  Object.assign(form, emptyForm(), m, { tags: m.tags || '' })
  form.metricFilters = parseFilters(m.metricFilters)
  form.numeratorFilters = parseFilters(m.numeratorFilters)
  form.denominatorFilters = parseFilters(m.denominatorFilters)
  modelDetail.value = null
  numModelDetail.value = null
  denModelDetail.value = null
  tempRef.value = null
  refMetrics.value = statsMetrics.value.length ? statsMetrics.value : list.value
  if (form.modelId) {
    modelDetail.value = await getSemanticModel(form.modelId)
  }
  if (row.metricType === 'RATIO' || row.metricType === 'CONVERSION') {
    await onNumChange()
    await onDenChange()
  }
  dialog.value = true
}

function parseFilters(json) {
  if (!json) return []
  try {
    return JSON.parse(json) || []
  } catch {
    return []
  }
}

async function onModelChange() {
  form.measureName = ''
  form.numeratorMeasure = ''
  form.denominatorMeasure = ''
  modelDetail.value = form.modelId ? await getSemanticModel(form.modelId) : null
}

function insertRef(v) {
  if (!v) return
  form.expression = (form.expression ? form.expression + ' ' : '') + '[' + v + ']'
  tempRef.value = null
}

async function save() {
  if (!form.name || !form.label) {
    ElMessage.warning('指标名、业务名称为必填')
    return
  }
  if (!/^[A-Za-z_][A-Za-z0-9_]*$/.test(form.name)) {
    ElMessage.warning('指标名仅允许字母、数字、下划线，且不能以数字开头')
    return
  }
  if (form.metricType === 'SIMPLE' && !form.measureName) {
    ElMessage.warning('请选择度量')
    return
  }
  if (isRatioType.value && (!form.numeratorMeasure || !form.denominatorMeasure)) {
    ElMessage.warning('请选择分子、分母指标')
    return
  }
  if (form.metricType === 'CUMULATIVE' && !form.measureName) {
    ElMessage.warning('请选择累计指标的基础指标')
    return
  }
  if (form.metricType === 'DERIVED' && !form.expression) {
    ElMessage.warning('请填写表达式')
    return
  }
  if (form.metricType === 'DERIVED') {
    const refs = [...form.expression.matchAll(/\[([^\]]+)\]/g)].map(m => m[1].trim())
    const known = new Set(refMetrics.value.map(m => m.name))
    const unknown = refs.filter(r => !known.has(r))
    if (unknown.length) {
      ElMessage.warning('表达式引用了不存在的指标：' + unknown.join('、'))
      return
    }
  }
  if (form.metricType === 'SIMPLE' && !form.modelId) {
    ElMessage.warning('请选择语义模型')
    return
  }
  saving.value = true
  try {
    const toJson = (arr) => {
      const valid = (arr || []).filter(f => f.dim && f.value)
      return valid.length ? JSON.stringify(valid) : null
    }
    const body = {
      ...form,
      datasourceId: form.datasourceId || datasourceId.value,
      metricFilters: form.metricType === 'SIMPLE' ? toJson(form.metricFilters) : null,
      numeratorFilters: isRatioType.value ? toJson(form.numeratorFilters) : null,
      denominatorFilters: isRatioType.value ? toJson(form.denominatorFilters) : null
    }
    delete body.id
    if (form.id) {
      await updateMetric(form.id, body)
    } else {
      await createMetric(body)
    }
    ElMessage.success('已保存')
    dialog.value = false
    await Promise.all([load(), loadStats()])
  } finally {
    saving.value = false
  }
}

async function toggleEnabled(row) {
  const { id, createdAt, updatedAt, ...body } = row
  try {
    await updateMetric(id, body)
    await loadStats()
  } catch {
    row.enabled = row.enabled === 1 ? 0 : 1
  }
}

async function preview(row) {
  const r = await previewMetric(row.id)
  previewText.value = r.sql || ''
  previewParams.value = r.params || []
  previewDialog.value = true
}

function lastMonthRange() {
  const now = new Date()
  const first = new Date(now.getFullYear(), now.getMonth() - 1, 1)
  const last = new Date(now.getFullYear(), now.getMonth(), 0)
  const pad = (n) => String(n).padStart(2, '0')
  return {
    start: `${first.getFullYear()}-${pad(first.getMonth() + 1)}-01`,
    end: `${last.getFullYear()}-${pad(last.getMonth() + 1)}-${pad(last.getDate())}`
  }
}

function openAttribution(row) {
  if (!row.datasourceId) {
    ElMessage.warning('该指标未绑定数据源，无法归因')
    return
  }
  const { start, end } = lastMonthRange()
  attrCtx.value = {
    datasourceId: Number(row.datasourceId),
    metric: row.name,
    start,
    end,
    comparison: 'MOM'
  }
  attrDrawer.value = true
}

async function remove(row) {
  const ok = await confirmDelete(`确定删除指标 ${row.label}（${row.name}）？`)
  if (!ok) return
  await deleteMetric(row.id)
  ElMessage.success('已删除')
  await Promise.all([load(), loadStats()])
}

async function handleRevectorize() {
  try {
    await ElMessageBox.confirm(
      '将重新向量化当前数据源下的所有启用指标（重新生成 embedding），用于修复向量缺失或 content 格式变更后的数据不一致。\n\n此操作会调用 embedding API，可能需要数秒至数十秒，确定继续？',
      '重构向量库',
      { type: 'warning', confirmButtonText: '开始重构', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  revectorizing.value = true
  try {
    const res = await revectorizeMetricsBatch(datasourceId.value)
    const { total, success, fail, failed } = res.data || res
    if (fail === 0) {
      ElMessage.success(`重构完成：共 ${total} 个指标，全部成功`)
    } else {
      ElMessage.warning(`重构完成：成功 ${success}，失败 ${fail}。失败指标：${(failed || []).join('、')}`)
    }
  } catch (e) {
    ElMessage.error('重构失败：' + (e.message || '未知错误'))
  } finally {
    revectorizing.value = false
  }
}
</script>

<style scoped>
.metric-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.stat-row {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.stat-card {
  background: #ffffff;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-cards);
  box-shadow: var(--shadow-rest);
  padding: 14px 18px;
}

.stat-num {
  font-size: 22px;
  font-weight: 600;
  color: var(--color-text);
  line-height: 1.2;
}

.stat-num.stat-success {
  color: var(--el-color-success-dark-2);
}

.stat-num.stat-muted {
  color: var(--color-slate);
}

.stat-label {
  margin-top: 2px;
  font-size: var(--text-label);
  color: var(--color-slate);
}

.type-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 10px 18px;
  background: #ffffff;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-cards);
  box-shadow: var(--shadow-rest);
}

.type-bar-label {
  margin-right: 4px;
  font-size: var(--text-label);
  color: var(--color-slate);
}

.type-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  font-size: var(--text-label);
  color: var(--color-text-secondary);
  background: var(--color-slate-mist);
  border: 1px solid transparent;
  border-radius: var(--radius-badges);
  cursor: pointer;
  transition: border-color var(--duration-fast) var(--ease-out),
    background var(--duration-fast) var(--ease-out);
}

.type-chip:hover {
  border-color: var(--color-border-strong);
}

.type-chip.active {
  color: var(--color-corporate-blue);
  background: var(--color-primary-tint);
}

.type-chip-num {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.metric-dialog-body {
  max-height: 66vh;
  overflow-y: auto;
  padding-right: 6px;
}

.form-section {
  padding-top: 14px;
  margin-bottom: 4px;
  border-top: 1px dashed var(--color-border);
}

.form-section.first {
  padding-top: 0;
  border-top: none;
}

.section-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin-bottom: 12px;
}

.section-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text);
}

.section-sub {
  font-size: 12px;
  color: var(--color-slate);
}

.form-grid {
  display: grid;
  column-gap: 16px;
}

.form-grid.cols-2 {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

.form-grid.cols-3 {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}

.filter-stack {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.num-input {
  width: 140px;
}

.unit-text {
  margin-left: 8px;
  font-size: 12px;
  color: var(--color-slate);
}

.switch-item :deep(.el-form-item__content) {
  align-items: center;
}

.metric-form :deep(.el-form-item) {
  margin-bottom: 16px;
}

.metric-form :deep(.el-form-item__label) {
  color: var(--color-text-secondary);
}

@media (max-width: 700px) {
  .stat-row,
  .form-grid.cols-2,
  .form-grid.cols-3 {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
