<template>
  <div>
    <AdminCard :title="`指标目录（${list.length}）`">
      <template #actions>
        <AppButton type="primary" @click="openCreate">＋ 新增指标</AppButton>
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

        <template v-if="form.metricType === 'SIMPLE' || form.metricType === 'RATIO'">
          <el-form-item>
            <template #label>语义模型<FieldTip content="指标的 SQL 来源模型，度量和维度选项来自该模型的配置。SIMPLE 和 RATIO 类型必选" /></template>
            <AppSelect v-model="form.modelId" :options="modelOptions" filterable width="100%"
              placeholder="选择模型" @change="onModelChange" />
          </el-form-item>
        </template>

        <template v-if="form.metricType === 'SIMPLE'">
          <el-form-item>
            <template #label>度量<FieldTip content="被聚合的统计列+聚合函数，如 SUM(amount)=总销售额。选项来自所选语义模型的 measures 定义" /></template>
            <AppSelect v-model="form.measureName" :options="measureSelectOptions" filterable width="100%"
              :disabled="!form.modelId" placeholder="选择度量" />
          </el-form-item>
        </template>

        <template v-if="form.metricType === 'RATIO'">
          <el-form-item>
            <template #label>分子度量<FieldTip content="比率的分子，即「部分」的度量。如活跃用户数。自动用 NULLIF(分母,0) 保护除零" /></template>
            <AppSelect v-model="form.numeratorMeasure" :options="measureSelectOptions" filterable width="100%"
              :disabled="!form.modelId" placeholder="分子" />
          </el-form-item>
          <el-form-item>
            <template #label>分母度量<FieldTip content="比率的分母，即「整体」的度量。如总用户数。不能与分子相同" /></template>
            <AppSelect v-model="form.denominatorMeasure" :options="measureSelectOptions" filterable width="100%"
              :disabled="!form.modelId" placeholder="分母" />
          </el-form-item>
          <div class="form-tip">比率指标自动用 NULLIF(分母, 0) 保护：分母为 0 时返回空而非报错</div>
        </template>

        <template v-if="form.metricType === 'SIMPLE' || form.metricType === 'RATIO'">
          <el-form-item>
            <template #label>口径筛选器<FieldTip content="固化过滤条件，查询时自动生效，编译为 CASE WHEN 条件聚合。如「退款GMV」= status=refunded。只作用于本指标，与查询时 WHERE 过滤器分离" /></template>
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
            <div class="form-tip">固化指标口径（如"退款GMV"= status = refunded 的 GMV），查询时自动生效，只作用于本指标</div>
          </el-form-item>
        </template>

        <template v-if="form.metricType === 'DERIVED'">
          <el-form-item>
            <template #label>表达式<FieldTip content="用方括号引用其它指标名做四则运算，如 [active_users] / [total_users] * 100。支持 + - * / ( )" /></template>
            <AppInput v-model="form.expression" type="textarea" :rows="3" placeholder="如 [近30天GMV] / [近30天活跃用户数] * 100" />
            <div class="form-tip">用方括号引用其它指标；支持 + - * / ( ) 与 SUM / AVG / MAX / MIN / COUNT</div>
          </el-form-item>
          <el-form-item>
            <template #label>插入引用<FieldTip content="快速插入已创建的指标名到表达式，方括号自动补全" /></template>
            <AppSelect v-model="tempRef" :options="refMetricOptions" filterable width="100%"
              placeholder="选择指标插入表达式" @change="insertRef" />
          </el-form-item>
        </template>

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
import { ElMessage } from 'element-plus'
import {
  listMetrics, getMetric, createMetric, updateMetric, deleteMetric,
  previewMetric, listSemanticModels, getSemanticModel
} from '@/api'
import { confirmDelete } from '@/utils/confirm'
import AdminCard from '@/components/AdminCard.vue'
import FormDialog from '@/components/FormDialog.vue'
import CodeBlock from '@/components/CodeBlock.vue'
import { AppButton, AppInput, AppSelect, DataTable, TableAction, StatusTag, FilterBar } from '@/components/base'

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
const tempRef = ref(null)

const TYPE_MAP = {
  SIMPLE: { text: 'SIMPLE', type: 'primary' },
  RATIO: { text: 'RATIO', type: 'warning' },
  DERIVED: { text: 'DERIVED', type: 'success' }
}

const typeOptions = [
  { label: 'SIMPLE（单度量）', value: 'SIMPLE' },
  { label: 'RATIO（比率）', value: 'RATIO' },
  { label: 'DERIVED（表达式）', value: 'DERIVED' }
]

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

function emptyForm() {
  return {
    id: null, name: '', label: '', description: '',
    metricType: 'SIMPLE', modelId: null,
    measureName: '', numeratorMeasure: '', denominatorMeasure: '', expression: '',
    metricFilters: [], owner: '', tags: '', enabled: 1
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
  if (row.metricType === 'RATIO') return `${row.numeratorMeasure} / ${row.denominatorMeasure}`
  return row.expression || '-'
}

function openCreate() {
  Object.assign(form, emptyForm())
  modelDetail.value = null
  tempRef.value = null
  refMetrics.value = list.value
  dialog.value = true
}

async function openEdit(row) {
  const m = await getMetric(row.id)
  Object.assign(form, emptyForm(), m, { tags: m.tags || '' })
  form.metricFilters = []
  if (m.metricFilters) {
    try {
      form.metricFilters = JSON.parse(m.metricFilters) || []
    } catch {
      form.metricFilters = []
    }
  }
  modelDetail.value = null
  tempRef.value = null
  refMetrics.value = list.value
  if (form.modelId) {
    modelDetail.value = await getSemanticModel(form.modelId)
  }
  dialog.value = true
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
  if (form.metricType === 'SIMPLE' && !form.measureName) {
    ElMessage.warning('请选择度量')
    return
  }
  if (form.metricType === 'RATIO' && (!form.numeratorMeasure || !form.denominatorMeasure)) {
    ElMessage.warning('请选择分子、分母度量')
    return
  }
  if (form.metricType === 'DERIVED' && !form.expression) {
    ElMessage.warning('请填写表达式')
    return
  }
  if (form.metricType !== 'DERIVED' && !form.modelId) {
    ElMessage.warning('请选择语义模型')
    return
  }
  saving.value = true
  try {
    const filters = (form.metricFilters || []).filter(f => f.dim && f.value)
    const body = {
      ...form,
      metricFilters: filters.length ? JSON.stringify(filters) : null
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
</script>

<style scoped>
.filter-value {
  flex: 1;
  min-width: 0;
}
</style>
