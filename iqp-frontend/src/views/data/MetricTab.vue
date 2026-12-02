<template>
  <div>
    <AdminCard :title="`指标目录（${list.length}）`">
      <template #actions>
        <AppButton type="primary" @click="openCreate">＋ 新增指标</AppButton>
        <AppButton v-if="userStore.isAdmin" type="warning" :loading="revectorizing" @click="handleRevectorize">
          重构向量库
        </AppButton>
      </template>
      <FilterBar>
        <AppSelect v-model="query.metricType" :options="typeOptions" width="170px" placeholder="全部类型" @change="load" />
        <AppInput v-model="query.keyword" placeholder="搜索指标名 / 业务名" width="240px"
          @keyup.enter="load" @clear="load" />
        <AppButton @click="load">搜索</AppButton>
      </FilterBar>
      <DataTable :data="list" :columns="columns" :actions-width="190">
        <template #cell-type="{ row }"><StatusTag :value="row.metricType" :map="TYPE_MAP" /></template>
        <template #cell-define="{ row }">{{ defineText(row) }}</template>
        <template #cell-enabled="{ row }">
          <el-switch v-model="row.enabled" :active-value="1" :inactive-value="0" size="small" @change="toggleEnabled(row)" />
        </template>
        <template #actions="{ row }">
          <TableAction @click="openEdit(row)">编辑</TableAction>
          <TableAction @click="preview(row)">SQL预览</TableAction>
          <TableAction type="danger" @click="remove(row)">删除</TableAction>
        </template>
      </DataTable>
    </AdminCard>

    <!-- 新增 / 编辑 -->
    <FormDialog v-model="dialog" :title="form.id ? '编辑指标：' + form.label : '新增指标'" width="640px" :loading="saving" @confirm="save">
      <el-form :model="form" label-width="100px">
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
        <el-form-item>
          <template #label>指标名<FieldTip content="英文蛇形命名，全局唯一，用于表达式引用和 SQL 别名。如 account_enable_rate" /></template>
          <AppInput v-model="form.name" placeholder="字母数字下划线，全局唯一" />
        </el-form-item>
        <el-form-item>
          <template #label>业务名称<FieldTip content="中文业务名，参与向量召回。用用户嘴里的叫法，如「账户启用率」，而非技术名" /></template>
          <AppInput v-model="form.label" />
        </el-form-item>
        <el-form-item>
          <template #label>描述<FieldTip content="拼入向量文本，写清口径能显著提升召回准确率。多个近似指标并存时写清差异点" /></template>
          <AppInput v-model="form.description" type="textarea" :rows="2" />
        </el-form-item>

        <template v-if="form.metricType === 'SIMPLE'">
          <el-form-item>
            <template #label>语义模型<FieldTip content="指标的 SQL 来源模型，度量和维度选项来自该模型的配置。单度量类型必选" /></template>
            <AppSelect v-model="form.modelId" :options="modelOptions" filterable width="100%"
              placeholder="选择模型" @change="onModelChange" />
          </el-form-item>
        </template>

        <template v-if="form.metricType === 'SIMPLE'">
          <el-form-item>
            <template #label>度量<FieldTip content="被聚合统计的字段加聚合方式，如 amount 求和 = 总销售额。选项来自所选语义模型的度量定义" /></template>
            <AppSelect v-model="form.measureName" :options="measureSelectOptions" filterable width="100%"
              :disabled="!form.modelId" placeholder="选择度量" />
          </el-form-item>
        </template>

        <template v-if="isRatioType">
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
          <div class="form-tip">分子分母可引用不同模型（须同一数据源）；比率自带除零保护</div>
          <template v-if="form.metricType === 'CONVERSION'">
            <el-form-item label="转化实体">
              <AppInput v-model="form.conversionEntity" placeholder="如 user_id / order_id，可选" />
            </el-form-item>
            <el-form-item label="转化窗口（天）">
              <el-input-number v-model="form.conversionWindowDays" :min="1" :max="365" style="width: 100%" />
            </el-form-item>
          </template>

          <el-form-item>
            <template #label>分子口径筛选器<FieldTip content="追加在分子指标口径之上的过滤条件，只作用于分子。如分子是「订单总数」时追加 status=paid，得到「已支付订单占比」的分子" /></template>
            <div class="filter-rows">
              <div v-for="(f, i) in form.numeratorFilters" :key="i" class="filter-row">
                <AppSelect v-model="f.dim" :options="numFilterDimOptions" filterable size="small"
                  placeholder="维度" :disabled="!numModelDetail" width="140px" />
                <AppSelect v-model="f.op" :options="filterOpOptions" size="small" width="88px" :clearable="false" />
                <AppInput v-model="f.value" size="small" placeholder="值（IN 用逗号分隔）" class="filter-value" />
                <TableAction type="danger" @click="form.numeratorFilters.splice(i, 1)">删除</TableAction>
              </div>
              <AppButton class="btn-add-row" :disabled="!numModelDetail"
                @click="form.numeratorFilters.push({ dim: '', op: '=', value: '' })">＋ 添加筛选</AppButton>
            </div>
            <div class="form-tip">只作用于分子，与分母筛选、查询时过滤分开</div>
          </el-form-item>

          <el-form-item>
            <template #label>分母口径筛选器<FieldTip content="追加在分母指标口径之上的过滤条件，只作用于分母" /></template>
            <div class="filter-rows">
              <div v-for="(f, i) in form.denominatorFilters" :key="i" class="filter-row">
                <AppSelect v-model="f.dim" :options="denFilterDimOptions" filterable size="small"
                  placeholder="维度" :disabled="!denModelDetail" width="140px" />
                <AppSelect v-model="f.op" :options="filterOpOptions" size="small" width="88px" :clearable="false" />
                <AppInput v-model="f.value" size="small" placeholder="值（IN 用逗号分隔）" class="filter-value" />
                <TableAction type="danger" @click="form.denominatorFilters.splice(i, 1)">删除</TableAction>
              </div>
              <AppButton class="btn-add-row" :disabled="!denModelDetail"
                @click="form.denominatorFilters.push({ dim: '', op: '=', value: '' })">＋ 添加筛选</AppButton>
            </div>
            <div class="form-tip">只作用于分母</div>
          </el-form-item>
        </template>

        <template v-if="form.metricType === 'SIMPLE'">
          <el-form-item>
            <template #label>口径筛选器<FieldTip content="固化过滤条件，查询时自动生效，只统计满足条件的行。如「退款GMV」= 订单状态为已退款。只作用于本指标，与查询时输入的过滤条件分开" /></template>
            <div class="filter-rows">
              <div v-for="(f, i) in form.metricFilters" :key="i" class="filter-row">
                <AppSelect v-model="f.dim" :options="filterDimensionOptions" filterable size="small"
                  placeholder="维度" :disabled="!form.modelId" width="140px" />
                <AppSelect v-model="f.op" :options="filterOpOptions" size="small" width="88px" :clearable="false" />
                <AppInput v-model="f.value" size="small" placeholder="值（IN 用逗号分隔）" class="filter-value" />
                <TableAction type="danger" @click="form.metricFilters.splice(i, 1)">删除</TableAction>
              </div>
              <AppButton class="btn-add-row" :disabled="!form.modelId"
                @click="form.metricFilters.push({ dim: '', op: '=', value: '' })">＋ 添加筛选</AppButton>
            </div>
            <div class="form-tip">固化指标口径（如"退款GMV"= 已退款订单的 GMV），查询时自动生效，只作用于本指标</div>
          </el-form-item>
        </template>

        <template v-if="form.metricType === 'DERIVED'">
          <el-form-item>
            <template #label>表达式<FieldTip content="用方括号引用其它指标名做四则运算，如 [active_users] / [total_users] * 100。支持 + - * / ( ) 与 ROUND/ABS/GREATEST/LEAST/COALESCE" /></template>
            <AppInput v-model="form.expression" type="textarea" :rows="3" placeholder="如 ROUND([近30天GMV] / [近30天活跃用户数], 2)" />
            <div class="form-tip">用方括号引用其它指标；支持 + - * / ( ) 与 ROUND/ABS/GREATEST/LEAST/COALESCE</div>
          </el-form-item>
          <el-form-item>
            <template #label>插入引用<FieldTip content="快速插入已创建的指标名到表达式，方括号自动补全" /></template>
            <AppSelect v-model="tempRef" :options="refMetricOptions" filterable width="100%"
              placeholder="选择指标插入表达式" @change="insertRef" />
          </el-form-item>
        </template>

        <template v-if="form.metricType === 'CUMULATIVE'">
          <el-form-item>
            <template #label>基础指标<FieldTip content="累计指标基于一个已启用的单度量指标做时间窗口累计，如「销售额 YTD」" /></template>
            <AppSelect v-model="form.measureName" :options="metricOptions" filterable width="100%"
              placeholder="选择基础指标" />
          </el-form-item>
          <el-form-item label="累计方式">
            <el-select v-model="form.cumulativeType" style="width: 100%">
              <el-option label="月初至今 MTD" value="MTD" />
              <el-option label="年初至今 YTD" value="YTD" />
              <el-option label="滚动窗口 ROLLING" value="ROLLING" />
            </el-select>
          </el-form-item>
          <el-form-item v-if="form.cumulativeType === 'ROLLING'" label="滚动天数">
            <el-input-number v-model="form.cumulativeWindow" :min="1" :max="365" style="width: 100%" />
          </el-form-item>
        </template>

        <el-form-item label="单位 / 格式">
          <div style="display:flex;gap:8px;width:100%">
            <AppInput v-model="form.unit" placeholder="单位，如 元 / %" />
            <AppSelect v-model="form.format" :options="formatOptions" placeholder="格式" width="140px" />
            <el-input-number v-model="form.decimalScale" :min="0" :max="6" placeholder="小数位" style="width:140px" />
          </div>
        </el-form-item>
        <el-form-item label="负责人"><AppInput v-model="form.owner" placeholder="可选" /></el-form-item>
        <el-form-item>
          <template #label>标签<FieldTip content="逗号分隔的业务关键词，拼入向量文本提升召回命中率。如「账户,用户,活跃」。建议 2-3 个" /></template>
          <AppInput v-model="form.tags" placeholder="逗号分隔，可选" />
        </el-form-item>
        <el-form-item label="启用"><el-switch v-model="form.enabled" :active-value="1" :inactive-value="0" /></el-form-item>
      </el-form>
    </FormDialog>

    <!-- SQL 预览 -->
    <el-dialog v-model="previewDialog" title="SQL 预览" width="680px">
      <CodeBlock :code="previewText" :copyable="true" />
      <div v-if="previewParams.length" class="sql-params">参数：{{ previewParams.join('、') }}</div>
    </el-dialog>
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
import { AppButton, AppInput, AppSelect, DataTable, TableAction, StatusTag, FilterBar } from '@/components/base'
import { useUserStore } from '@/store/user'

const userStore = useUserStore()

const list = ref([])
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
const denModelDetail = ref(null)
const tempRef = ref(null)
const revectorizing = ref(false)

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

const isRatioType = computed(() => form.metricType === 'RATIO' || form.metricType === 'CONVERSION')

const columns = [
  { prop: 'name', label: '指标名', minWidth: 150, showOverflowTooltip: true },
  { prop: 'label', label: '业务名称', minWidth: 130, showOverflowTooltip: true },
  { key: 'type', label: '类型', width: 110, align: 'center', slot: 'type' },
  { key: 'define', label: '定义 / 表达式', minWidth: 220, slot: 'define', showOverflowTooltip: true },
  { prop: 'owner', label: '负责人', width: 90, showOverflowTooltip: true },
  { key: 'enabled', label: '启用', width: 70, align: 'center', slot: 'enabled' }
]

const measureOptions = computed(() => (modelDetail.value && modelDetail.value.measures) || [])
const dimensionOptions = computed(() => (modelDetail.value && modelDetail.value.dimensions) || [])
const filterOps = ['=', '!=', '>=', '<=', '>', '<', 'LIKE', 'IN']

const modelOptions = computed(() =>
  models.value.map(m => ({ label: m.label + '（' + m.name + '）', value: m.id }))
)
const measureSelectOptions = computed(() =>
  measureOptions.value.map(m => ({ label: m.name + '（' + (m.label || '') + '）', value: m.name }))
)
const filterDimensionOptions = computed(() =>
  dimensionOptions.value.map(d => ({ label: d.name + (d.label ? '（' + d.label + '）' : ''), value: d.name }))
)
const filterOpOptions = filterOps.map(o => ({ label: o, value: o }))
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

onMounted(loadAll)

async function loadAll() {
  models.value = (await listSemanticModels({})) || []
  await load()
}

async function load() {
  const params = {}
  if (query.metricType) params.metricType = query.metricType
  if (query.keyword) params.keyword = query.keyword
  list.value = (await listMetrics(params)) || []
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
  Object.assign(form, emptyForm())
  modelDetail.value = null
  numModelDetail.value = null
  denModelDetail.value = null
  tempRef.value = null
  refMetrics.value = list.value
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
  refMetrics.value = list.value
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
    await load()
  } finally {
    saving.value = false
  }
}

async function toggleEnabled(row) {
  const { id, createdAt, updatedAt, ...body } = row
  try {
    await updateMetric(id, body)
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

async function remove(row) {
  const ok = await confirmDelete(`确定删除指标 ${row.label}（${row.name}）？`)
  if (!ok) return
  await deleteMetric(row.id)
  ElMessage.success('已删除')
  await load()
}

async function handleRevectorize() {
  try {
    await ElMessageBox.confirm(
      '将重新向量化所有启用指标（重新生成 embedding），用于修复向量缺失或 content 格式变更后的数据不一致。\n\n此操作会调用 embedding API，可能需要数秒至数十秒，确定继续？',
      '重构向量库',
      { type: 'warning', confirmButtonText: '开始重构', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  revectorizing.value = true
  try {
    const res = await revectorizeMetricsBatch(null)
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
.filter-value {
  flex: 1;
  min-width: 0;
}
</style>
