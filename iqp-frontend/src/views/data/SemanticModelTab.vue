<template>
  <div class="semantic-page">
    <div class="page-card page-toolbar">
      <div class="toolbar-main">
        <DataSourceSelect v-model="datasourceId" filterable placeholder="选择数据源" width="220px" @change="loadModels" />
        <AppInput v-model="query.keyword" placeholder="搜索模型名 / 业务名" width="240px" clearable />
        <AppSelect v-model="query.status" :options="statusOptions" width="130px" clearable placeholder="全部状态" />
        <AppButton @click="loadModels">刷新列表</AppButton>
      </div>
      <div class="toolbar-actions">
        <AppButton @click="loadModels">刷新</AppButton>
        <AppButton type="primary" @click="openGenerate">从表生成模型</AppButton>
        <AppButton @click="createBlank">空白新建</AppButton>
      </div>
    </div>

    <div class="stat-row">
      <div class="stat-card">
        <div class="stat-num">{{ summary.total }}</div>
        <div class="stat-label">模型总数</div>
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

    <div class="model-layout">
      <AdminCard :title="`模型列表（${filteredModels.length}）`" class="model-list">
        <div v-if="filteredModels.length" class="model-cards">
          <div v-for="row in filteredModels" :key="row.id"
            class="model-card" :class="{ active: form && form.id === row.id }"
            @click="onSelect(row)">
            <div class="model-card-head">
              <div class="model-card-icon">
                <el-icon><Grid /></el-icon>
              </div>
              <div class="model-card-title">
                <div class="model-card-label" :title="row.label">{{ row.label || '未命名' }}</div>
                <div class="model-card-name" :title="row.name">{{ row.name }}</div>
              </div>
              <StatusTag :type="row.enabled === 1 ? 'success' : 'info'"
                :text="row.enabled === 1 ? '启用' : '停用'" />
            </div>
            <div v-if="row.description" class="model-card-desc" :title="row.description">
              {{ row.description }}
            </div>
            <div class="model-card-meta">
              <span v-if="row.primaryEntity">实体 · {{ row.primaryEntity }}</span>
              <span v-if="row.defaultTimeDim">时间 · {{ row.defaultTimeDim }}</span>
            </div>
          </div>
        </div>
        <el-empty v-else description="暂无匹配模型" :image-size="80" />
      </AdminCard>

      <AdminCard class="model-editor"
        :title="form ? (form.id ? '编辑模型：' + form.name : (form.name ? '新建模型：' + form.name : '新建模型')) : '模型编辑'">
        <template #actions>
          <template v-if="form">
            <AppButton v-if="form.id" @click="remove">删除</AppButton>
            <AppButton type="primary" :loading="saving" @click="save">保存</AppButton>
          </template>
        </template>
        <template v-if="form">
          <el-form label-width="100px" size="small" class="editor-form">
            <div class="form-grid">
              <el-form-item label="模型名"><AppInput v-model="form.name" placeholder="字母数字下划线" size="small" /></el-form-item>
              <el-form-item label="业务名称"><AppInput v-model="form.label" size="small" /></el-form-item>
              <el-form-item>
                <template #label>主实体<FieldTip content="本模型的粒度键，通常为主键列（如 id）。不是指向父表的外键，填错会把模型折叠到其他粒度" /></template>
                <AppSelect v-model="form.primaryEntity" :options="columnOptionsFor(form.primaryEntity)" filterable width="100%"
                  placeholder="粒度键，如 id" size="small" allow-create />
              </el-form-item>
              <el-form-item>
                <template #label>时间维度<FieldTip content="默认时间维度，用于时间范围过滤和按时间分组。问数时未指定时间维度则用此列" /></template>
                <AppSelect v-model="form.defaultTimeDim" :options="timeDimensionOptions" filterable width="100%"
                  placeholder="默认时间维度" size="small" />
              </el-form-item>
            </div>
            <el-form-item label="描述"><AppInput v-model="form.description" type="textarea" :rows="2" size="small" /></el-form-item>
            <el-form-item label="启用"><el-switch v-model="form.enabled" :active-value="1" :inactive-value="0" /></el-form-item>
          </el-form>

          <h4 class="section-title">维度（{{ form.dimensions.length }}）</h4>
          <DataTable :data="form.dimensions" :columns="dimensionColumns" size="small" :max-height="240"
            :actions-width="60" :actions-fixed="false" :row-key="null">
            <template #cell-name="{ row }"><AppInput v-model="row.name" size="small" /></template>
            <template #cell-label="{ row }"><AppInput v-model="row.label" size="small" /></template>
            <template #cell-columnName="{ row }"><AppSelect v-model="row.columnName" :options="columnOptionsFor(row.columnName)" size="small" filterable allow-create placeholder="选择或输入列名" /></template>
            <template #cell-dimType="{ row }">
              <AppSelect v-model="row.dimType" :options="dimTypeOptions" size="small" :clearable="false" />
            </template>
            <template #cell-enumDict="{ row }"><AppInput v-model="row.enumDict" size="small" placeholder="可选" /></template>
            <template #actions="{ index }">
              <TableAction type="danger" @click="form.dimensions.splice(index, 1)">删除</TableAction>
            </template>
          </DataTable>
          <AppButton class="btn-add-row mt8" @click="addRow(form.dimensions, { name: '', label: '', columnName: '', dimType: 'CATEGORICAL', enumDict: '' })">＋ 添加维度</AppButton>

          <h4 class="section-title">度量（{{ form.measures.length }}）</h4>
          <DataTable :data="form.measures" :columns="measureColumns" size="small" :max-height="240"
            :actions-width="60" :actions-fixed="false" :row-key="null">
            <template #cell-name="{ row }"><AppInput v-model="row.name" size="small" /></template>
            <template #cell-label="{ row }"><AppInput v-model="row.label" size="small" /></template>
            <template #cell-agg="{ row }">
              <AppSelect v-model="row.agg" :options="aggSelectOptions" size="small" filterable :clearable="false"
                placeholder="请选择" />
            </template>
            <template #cell-columnName="{ row }"><AppSelect v-model="row.columnName" :options="columnOptionsFor(row.columnName)" size="small" filterable allow-create placeholder="选择或输入列名" /></template>
            <template #cell-unit="{ row }"><AppInput v-model="row.unit" size="small" placeholder="如 元" /></template>
            <template #actions="{ index }">
              <TableAction type="danger" @click="form.measures.splice(index, 1)">删除</TableAction>
            </template>
          </DataTable>
          <AppButton class="btn-add-row mt8" @click="addRow(form.measures, { name: '', label: '', agg: '', columnName: '', unit: '', nonAdditive: 0 })">＋ 添加度量</AppButton>

          <h4 class="section-title">关联（{{ form.joins.length }}）</h4>
          <DataTable :data="form.joins" :columns="joinColumns" size="small" :max-height="240"
            :actions-width="60" :actions-fixed="false" :row-key="null">
            <template #cell-rightModelId="{ row }">
              <AppSelect v-model="row.rightModelId" :options="joinModelOptions" size="small" filterable
                placeholder="选择模型" @change="onJoinModelChange(row)" />
            </template>
            <template #cell-leftColumn="{ row }">
              <AppSelect v-model="row.leftColumn" :options="columnOptionsFor(row.leftColumn)" size="small"
                filterable allow-create placeholder="选择字段" />
            </template>
            <template #cell-rightColumn="{ row }">
              <AppSelect v-model="row.rightColumn" :options="rightColumnOptionsFor(row)" size="small"
                filterable allow-create placeholder="选择字段" :disabled="!row.rightModelId" />
            </template>
            <template #cell-joinType="{ row }">
              <AppSelect v-model="row.joinType" :options="joinTypeOptions" size="small" :clearable="false" />
            </template>
            <template #cell-relationship="{ row }">
              <AppSelect v-model="row.relationship" :options="relationshipOptions" size="small" :clearable="false" />
            </template>
            <template #actions="{ index }">
              <TableAction type="danger" @click="form.joins.splice(index, 1)">删除</TableAction>
            </template>
          </DataTable>
          <AppButton class="btn-add-row mt8" @click="addRow(form.joins, { rightModelId: null, leftColumn: '', rightColumn: '', joinType: 'LEFT', relationship: 'MANY_TO_ONE' })">＋ 添加关联</AppButton>
        </template>
        <el-empty v-else description="选择左侧模型，或从表生成模型" />
      </AdminCard>
    </div>

    <!-- 从表生成 -->
    <FormDialog v-model="generateDialog" title="从表生成模型" width="480px" confirm-text="生成"
      :loading="generating" @confirm="doGenerate">
      <el-form label-width="90px">
        <el-form-item label="数据源">
          <AppInput :model-value="currentDsName" disabled />
        </el-form-item>
        <el-form-item label="表">
          <AppSelect v-model="generateTableMetaId" :options="tableSelectOptions" filterable width="100%"
            placeholder="选择表（已建模的不可选）" />
        </el-form-item>
      </el-form>
    </FormDialog>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import {
  listSemanticModels, getSemanticModel, createSemanticModel, updateSemanticModel,
  deleteSemanticModel, generateModelDraft, listTables, getTable
} from '@/api'
import { useDataSources } from '@/composables/useDataSources'
import { confirmDelete } from '@/utils/confirm'
import FormDialog from '@/components/common/FormDialog.vue'
import DataSourceSelect from '@/components/business/DataSourceSelect.vue'
import AdminCard from '@/components/common/AdminCard.vue'
import { AppButton, AppInput, AppSelect, DataTable, TableAction, StatusTag, FieldTip } from '@/components/base'

const aggOptions = [
  { label: '求和', value: 'SUM' },
  { label: '计数', value: 'COUNT' },
  { label: '去重计数', value: 'COUNT_DISTINCT' },
  { label: '平均', value: 'AVG' },
  { label: '最大', value: 'MAX' },
  { label: '最小', value: 'MIN' },
  { label: '不聚合', value: 'NONE' }
]

const { dataSources, ensureLoaded } = useDataSources()
const datasourceId = ref(null)
const models = ref([])
const query = ref({ keyword: '', status: '' })
const form = ref(null)
const saving = ref(false)
const generating = ref(false)
const generateDialog = ref(false)
const generateTableMetaId = ref(null)
const tableOptions = ref([])
const tableColumns = ref([])

const statusOptions = [
  { label: '启用', value: 1 },
  { label: '停用', value: 0 }
]

const dimensionColumns = [
  { key: 'name', label: '维度名', minWidth: 110, slot: 'name' },
  { key: 'label', label: '业务名', minWidth: 110, slot: 'label' },
  { key: 'columnName', label: '列名', minWidth: 110, slot: 'columnName' },
  { key: 'dimType', label: '类型', width: 105, slot: 'dimType', headerTip: '普通=按字段值分组或过滤；时间=时间维度，用于时间范围过滤和按时间分组' },
  { key: 'enumDict', label: '枚举字典', minWidth: 110, slot: 'enumDict', headerTip: 'JSON 值翻译字典，如 [{"value":"01","label":"华东"}]。查询时原始值自动翻译为标签' }
]

const measureColumns = [
  { key: 'name', label: '度量名', minWidth: 110, slot: 'name' },
  { key: 'label', label: '业务名', minWidth: 110, slot: 'label' },
  { key: 'agg', label: '聚合', width: 130, slot: 'agg', headerTip: '聚合方式：对统计字段求和、计数、去重计数、平均、最大、最小；不聚合表示直接取字段值' },
  { key: 'columnName', label: '统计字段', minWidth: 110, slot: 'columnName', headerTip: '被聚合统计的字段，如 amount；计数时填 id 等非空字段' },
  { key: 'unit', label: '单位', width: 90, slot: 'unit', headerTip: '度量单位，如「元」「单」「人」。仅用于展示，不影响计算' }
]

const joinColumns = [
  { key: 'rightModelId', label: '目标模型', minWidth: 170, slot: 'rightModelId' },
  { key: 'leftColumn', label: '本方字段', minWidth: 140, slot: 'leftColumn', headerTip: '本模型的关联字段，与对方模型的字段做关联；选项来自本模型所选表的字段' },
  { key: 'rightColumn', label: '对方字段', minWidth: 140, slot: 'rightColumn', headerTip: '目标模型的关联字段；选项来自目标模型所选表的字段' },
  { key: 'joinType', label: '关联方式', width: 110, slot: 'joinType', headerTip: '左连接=保留本模型全部行；内连接=只保留双方都能匹配的行' },
  { key: 'relationship', label: '基数', width: 110, slot: 'relationship', headerTip: '本方 : 对方。订单→客户为多对一；订单→订单明细为一对多' }
]

const dimTypeOptions = [
  { label: '普通', value: 'CATEGORICAL' },
  { label: '时间', value: 'TIME' }
]
const aggSelectOptions = aggOptions
const joinTypeOptions = [
  { label: '左连接', value: 'LEFT' },
  { label: '内连接', value: 'INNER' }
]
const relationshipOptions = [
  { label: '多对一', value: 'MANY_TO_ONE' },
  { label: '一对多', value: 'ONE_TO_MANY' },
  { label: '一对一', value: 'ONE_TO_ONE' }
]

const currentDsName = computed(() => {
  const ds = dataSources.value.find(d => d.id === datasourceId.value)
  return ds ? ds.name : ''
})

const timeDimensionOptions = computed(() => {
  const dims = ((form.value && form.value.dimensions) || []).filter(x => x.dimType === 'TIME')
  return dims.map(d => ({ label: d.name + (d.label ? '（' + d.label + '）' : ''), value: d.name }))
})

const modeledTableIds = computed(() => models.value.map(m => m.tableMetaId))
const joinableModels = computed(() => models.value.filter(m => m.id !== (form.value && form.value.id)))
const joinModelOptions = computed(() =>
  joinableModels.value.map(m => ({ label: m.label + '（' + m.name + '）', value: m.id }))
)
const tableSelectOptions = computed(() =>
  tableOptions.value.map(t => ({
    label: t.tableName + (t.businessName ? '（' + t.businessName + '）' : ''),
    value: t.id,
    disabled: modeledTableIds.value.includes(t.id)
  }))
)

const columnNameOptions = computed(() =>
  tableColumns.value.map(c => ({
    label: c.businessName ? c.businessName + '（' + c.columnName + '）' : c.columnName,
    value: c.columnName
  }))
)

function columnOptionsFor(current) {
  const opts = columnNameOptions.value
  if (current && !opts.some(o => o.value === current)) {
    return [{ label: current, value: current }, ...opts]
  }
  return opts
}

/** 关联目标模型的字段缓存：tableMetaId -> 字段列表，避免每次渲染重复请求 */
const tableColumnCache = ref({})

function columnOptionsOf(tableMetaId, current) {
  const cols = (tableMetaId && tableColumnCache.value[tableMetaId]) || []
  const opts = cols.map(c => ({
    label: c.businessName ? c.businessName + '（' + c.columnName + '）' : c.columnName,
    value: c.columnName
  }))
  if (current && !opts.some(o => o.value === current)) {
    return [{ label: current, value: current }, ...opts]
  }
  return opts
}

/** 目标模型的字段下拉选项（本方字段用当前模型字段，对方字段用目标模型字段） */
function rightColumnOptionsFor(row) {
  const model = models.value.find(m => m.id === row.rightModelId)
  return columnOptionsOf(model && model.tableMetaId, row.rightColumn)
}

async function loadTableColumnsOf(tableMetaId) {
  if (!tableMetaId || tableColumnCache.value[tableMetaId]) return
  const detail = await getTable(tableMetaId)
  tableColumnCache.value[tableMetaId] = (detail.columns || []).map(c => ({ ...c }))
}

/** 切换目标模型后清掉不属于该模型的字段，并预加载其字段列表 */
async function onJoinModelChange(row) {
  const model = models.value.find(m => m.id === row.rightModelId)
  if (!model) {
    row.rightColumn = ''
    return
  }
  await loadTableColumnsOf(model.tableMetaId)
  const cols = tableColumnCache.value[model.tableMetaId] || []
  if (row.rightColumn && !cols.some(c => c.columnName === row.rightColumn)) {
    row.rightColumn = ''
  }
}

/** 预加载所有已配置关联的目标模型字段，保证下拉框打开即有选项 */
async function prefetchJoinColumns(joins) {
  const ids = [...new Set((joins || []).map(j => j.rightModelId).filter(Boolean))]
  await Promise.all(ids.map(id => {
    const model = models.value.find(m => m.id === id)
    return model ? loadTableColumnsOf(model.tableMetaId) : null
  }))
}

async function loadTableColumns(tableMetaId) {
  if (!tableMetaId) {
    tableColumns.value = []
    return
  }
  const detail = await getTable(tableMetaId)
  tableColumns.value = (detail.columns || []).map(c => ({ ...c }))
}

onMounted(async () => {
  await ensureLoaded()
  if (dataSources.value.length) {
    datasourceId.value = dataSources.value[0].id
    await loadModels()
  }
})

async function loadModels() {
  form.value = null
  models.value = datasourceId.value
    ? (await listSemanticModels({ datasourceId: datasourceId.value })) || []
    : []
}

const filteredModels = computed(() => {
  const kw = (query.value.keyword || '').trim().toLowerCase()
  const status = query.value.status
  return models.value.filter(m => {
    const matchKw = !kw
      || (m.name || '').toLowerCase().includes(kw)
      || (m.label || '').toLowerCase().includes(kw)
    const matchStatus = status === '' || status === null || status === undefined
      || (m.enabled === 1 ? 1 : 0) === Number(status)
    return matchKw && matchStatus
  })
})

const summary = computed(() => ({
  total: models.value.length,
  enabled: models.value.filter(m => m.enabled === 1).length,
  disabled: models.value.filter(m => m.enabled !== 1).length
}))

async function onSelect(row) {
  if (!row) return
  const detail = await getSemanticModel(row.id)
  form.value = {
    id: detail.model.id,
    datasourceId: detail.model.datasourceId,
    tableMetaId: detail.model.tableMetaId,
    name: detail.model.name,
    label: detail.model.label,
    description: detail.model.description || '',
    primaryEntity: detail.model.primaryEntity || '',
    defaultTimeDim: detail.model.defaultTimeDim || '',
    enabled: detail.model.enabled,
    dimensions: (detail.dimensions || []).map(d => ({ ...d })),
    measures: (detail.measures || []).map(m => ({ ...m })),
    joins: (detail.joins || []).map(j => ({ ...j, relationship: j.relationship || 'MANY_TO_ONE' }))
  }
  await loadTableColumns(form.value.tableMetaId)
  await prefetchJoinColumns(form.value.joins)
}

function createBlank() {
  if (!datasourceId.value) {
    ElMessage.warning('请先选择数据源')
    return
  }
  form.value = {
    id: null, datasourceId: datasourceId.value, tableMetaId: null,
    name: '', label: '', description: '',
    primaryEntity: '', defaultTimeDim: '', enabled: 1,
    dimensions: [], measures: [], joins: []
  }
  tableColumns.value = []
}

async function openGenerate() {
  if (!datasourceId.value) {
    ElMessage.warning('请先选择数据源')
    return
  }
  generateTableMetaId.value = null
  tableOptions.value = (await listTables({ datasourceId: datasourceId.value })) || []
  generateDialog.value = true
}

async function doGenerate() {
  if (!generateTableMetaId.value) {
    ElMessage.warning('请选择表')
    return
  }
  generating.value = true
  try {
    const draft = await generateModelDraft({
      datasourceId: datasourceId.value,
      tableMetaId: generateTableMetaId.value
    })
    form.value = {
      ...draft,
      id: null,
      description: draft.description || '',
      primaryEntity: draft.primaryEntity || '',
      defaultTimeDim: draft.defaultTimeDim || '',
      enabled: 1,
      dimensions: (draft.dimensions || []).map(d => ({ ...d })),
      measures: (draft.measures || []).map(m => ({ ...m })),
      joins: []
    }
    await loadTableColumns(form.value.tableMetaId)
    generateDialog.value = false
  } finally {
    generating.value = false
  }
}

function addRow(list, row) {
  list.push(row)
}

const IDENTIFIER_RE = /^[A-Za-z_][A-Za-z0-9_]*$/

function normalizeIdentifiers() {
  const trimRow = (row) => {
    row.name = (row.name || '').trim()
    row.columnName = (row.columnName || '').trim()
  }
  form.value.dimensions.forEach(trimRow)
  form.value.measures.forEach(trimRow)
}

async function save() {
  if (!form.value.name || !form.value.label || !form.value.tableMetaId) {
    ElMessage.warning('模型名、业务名称、表为必填')
    return
  }
  normalizeIdentifiers()
  const invalidIdents = []
  const checkIdent = (kind, name) => {
    if (!IDENTIFIER_RE.test(name || '')) invalidIdents.push(`${kind}「${name || '未命名'}」`)
  }
  form.value.dimensions.forEach(d => checkIdent('维度', d.name))
  form.value.measures.forEach(m => checkIdent('度量', m.name))
  if (invalidIdents.length) {
    ElMessage.warning(`命名不合法：${invalidIdents.join('、')}，仅允许字母、数字、下划线且不能以数字开头`)
    return
  }
  const pendingAgg = form.value.measures.filter(m => !m.agg)
  if (pendingAgg.length) {
    ElMessage.warning(`度量 ${pendingAgg.map(m => m.name || '(未命名)').join('、')} 未选择聚合函数，请确认后保存`)
    return
  }
  saving.value = true
  try {
    const { id, ...body } = form.value
    if (id) {
      await updateSemanticModel(id, body)
    } else {
      form.value.id = await createSemanticModel(body)
    }
    ElMessage.success('已保存')
    await loadModels()
  } finally {
    saving.value = false
  }
}

async function remove() {
  const ok = await confirmDelete(`确定删除模型 ${form.value.name}？`)
  if (!ok) return
  await deleteSemanticModel(form.value.id)
  ElMessage.success('已删除')
  await loadModels()
}
</script>

<style scoped>
.semantic-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.page-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 16px 20px;
  margin-bottom: 0;
}

.toolbar-main,
.toolbar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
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

.model-layout {
  display: flex;
  gap: 16px;
  align-items: stretch;
}

.model-list {
  width: 340px;
  flex-shrink: 0;
}

.model-list :deep(.page-card) {
  height: 100%;
}

.model-editor {
  flex: 1;
  min-width: 0;
}

.model-cards {
  display: flex;
  flex-direction: column;
  gap: 12px;
  max-height: calc(100vh - 320px);
  overflow-y: auto;
  padding-right: 2px;
}

.model-card {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-cards);
  padding: 14px 16px;
  background: #ffffff;
  cursor: pointer;
  transition: border-color var(--duration-fast) var(--ease-out),
    box-shadow var(--duration-fast) var(--ease-out),
    transform var(--duration-fast) var(--ease-out);
}

.model-card:hover {
  border-color: #bfdbfe;
  box-shadow: var(--shadow-hover);
  transform: translateY(-1px);
}

.model-card.active {
  border-color: var(--color-corporate-blue);
  background: var(--color-primary-tint);
  box-shadow: 0 2px 8px rgba(30, 64, 175, 0.1);
}

.model-card-head {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.model-card-icon {
  width: 36px;
  height: 36px;
  flex-shrink: 0;
  border-radius: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: var(--color-corporate-blue);
  background: var(--color-primary-tint);
  font-size: 18px;
}

.model-card.active .model-card-icon {
  background: #ffffff;
}

.model-card-title {
  flex: 1;
  min-width: 0;
}

.model-card-label {
  font-size: 14px;
  font-weight: 600;
  color: var(--color-text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.model-card-name {
  font-family: var(--font-mono);
  font-size: 12px;
  color: var(--color-slate);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.model-card-desc {
  margin-top: 8px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--color-text-secondary);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.model-card-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 12px;
  margin-top: 10px;
  font-size: var(--text-label);
  color: var(--color-slate);
}

.model-card-meta span {
  font-family: var(--font-mono);
}

@media (max-width: 1080px) {
  .model-layout {
    flex-direction: column;
  }

  .model-list {
    width: 100%;
  }

  .model-cards {
    max-height: none;
  }
}

@media (max-width: 768px) {
  .stat-row {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}
</style>
