<template>
  <div>
    <AdminCard title="表结构列表">
      <template #actions>
        <el-tooltip :content="countTip" placement="left">
          <span><StatusTag type="info" :text="countText" /></span>
        </el-tooltip>
      </template>
      <FilterBar>
        <DataSourceSelect v-model="query.datasourceId" placeholder="按数据源筛选" width="200px" @change="reload" />
        <AppInput v-model="query.keyword" placeholder="表名关键字" width="200px" @keyup.enter="load" @clear="load" />
        <AppButton type="primary" @click="load">查询</AppButton>
        <AppButton @click="reset">重置</AppButton>
        <AppButton link type="primary" @click="advancedOpen = !advancedOpen">
          {{ advancedOpen ? '收起筛选' : '更多筛选' }}
          <el-icon class="filter-arrow" :class="{ open: advancedOpen }"><ArrowDown /></el-icon>
        </AppButton>
      </FilterBar>

      <div v-if="advancedOpen" class="advanced-filter">
        <div class="af-item">
          <AppInput v-model="query.businessName" placeholder="业务名称关键字" width="100%" @keyup.enter="load" @clear="load" />
        </div>
        <div class="af-item">
          <AppInput v-model="query.topic" placeholder="主题（精确匹配）" width="100%" @keyup.enter="load" @clear="load" />
        </div>
        <div class="af-item">
          <AppSelect v-model="query.chatEnabled" :options="chatEnabledOptions" width="100%"
            placeholder="问数启用" clearable @change="load" />
        </div>
        <div class="af-item">
          <AppSelect v-model="query.synced" :options="syncedOptions" width="100%"
            placeholder="同步状态" clearable @change="load" />
        </div>
      </div>

      <DataTable :data="list" :columns="columns" :actions-width="120" @row-click="openDetail">
        <template #cell-chatEnabled="{ row }">
          <StatusTag :type="row.chatEnabled === 1 ? 'success' : 'info'"
            :text="row.chatEnabled === 1 ? '启用' : '停用'" />
        </template>
        <template #cell-synced="{ row }">
          <StatusTag :type="row.synced === 1 ? 'success' : 'warning'"
            :text="row.synced === 1 ? '已同步' : '未同步'" />
        </template>
        <template #actions="{ row }">
          <TableAction @click.stop="openDetail(row)">查看/编辑</TableAction>
        </template>
      </DataTable>
    </AdminCard>

    <el-drawer v-model="drawer" title="表详情与字段编辑" size="720px">
      <template v-if="tableInfo">
        <el-form :model="tableForm" label-width="90px">
          <el-form-item label="业务名称"><AppInput v-model="tableForm.businessName" /></el-form-item>
          <el-form-item label="描述"><AppInput v-model="tableForm.description" type="textarea" :rows="2" /></el-form-item>
          <el-form-item label="主题"><AppInput v-model="tableForm.topic" /></el-form-item>
          <el-form-item label="标签"><AppInput v-model="tableForm.tags" placeholder="逗号分隔" /></el-form-item>
          <el-form-item label="问数启用">
            <el-switch v-model="tableForm.chatEnabled" :active-value="1" :inactive-value="0" />
          </el-form-item>
        </el-form>
        <AppButton type="primary" :loading="savingTable" @click="saveTable">保存表信息</AppButton>

        <h3 class="sub-title">字段列表</h3>
        <DataTable :data="columnsData" :columns="columnDefs" size="small">
          <template #cell-businessName="{ row }">
            <AppInput v-model="row.businessName" size="small" />
          </template>
          <template #cell-roleType="{ row }">
            <AppSelect v-model="row.roleType" :options="roleOptions" size="small" placeholder="—" />
          </template>
          <template #cell-isTimeField="{ row }">
            <el-switch v-model="row.isTimeField" :active-value="1" :inactive-value="0" />
          </template>
        </DataTable>
        <AppButton type="primary" :loading="savingColumns" class="mt8" @click="saveColumns">保存字段</AppButton>
      </template>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, onMounted, reactive, computed } from 'vue'
import { ElMessage } from 'element-plus'
import { ArrowDown } from '@element-plus/icons-vue'
import {
  listTables, countTables, getTable, updateTable, updateTableColumns
} from '@/api'
import { useDataSources } from '@/composables/useDataSources'
import AdminCard from '@/components/common/AdminCard.vue'
import DataSourceSelect from '@/components/business/DataSourceSelect.vue'
import { AppButton, AppInput, AppSelect, DataTable, TableAction, StatusTag, FilterBar } from '@/components/base'

const list = ref([])
const { ensureLoaded, nameOf } = useDataSources()
const advancedOpen = ref(false)
const tableTotal = ref(null)
const query = reactive({
  datasourceId: null, keyword: '', businessName: '', topic: '', chatEnabled: null, synced: null
})
const drawer = ref(false)
const savingTable = ref(false)
const savingColumns = ref(false)
const tableInfo = ref(null)
const columnsData = ref([])
const tableForm = reactive({
  id: null, businessName: '', description: '', topic: '', tags: '', chatEnabled: 0
})

const chatEnabledOptions = [
  { label: '启用', value: 1 },
  { label: '停用', value: 0 }
]
const syncedOptions = [
  { label: '已同步', value: 1 },
  { label: '未同步', value: 0 }
]

const columns = [
  { prop: 'tableLabel', label: '表名', minWidth: 200, showOverflowTooltip: true },
  { prop: 'businessName', label: '业务名称', minWidth: 140, showOverflowTooltip: true },
  { prop: 'topic', label: '主题', width: 120, showOverflowTooltip: true },
  { key: 'chatEnabled', label: '问数启用', width: 100, align: 'center', slot: 'chatEnabled' },
  { key: 'synced', label: '同步', width: 100, align: 'center', slot: 'synced' }
]

const columnDefs = [
  { prop: 'columnName', label: '字段', minWidth: 120 },
  { prop: 'dataType', label: '类型', width: 100 },
  { key: 'businessName', label: '业务名称', minWidth: 120, slot: 'businessName' },
  { key: 'roleType', label: '角色', width: 120, slot: 'roleType', headerTip: '维度=分组或过滤用的字段；度量=被聚合统计的字段；时间=时间维度；主键=表的唯一标识' },
  { key: 'isTimeField', label: '时间字段', width: 90, align: 'center', slot: 'isTimeField' }
]

const roleOptions = [
  { label: '维度', value: 'DIMENSION' },
  { label: '度量', value: 'MEASURE' },
  { label: '时间', value: 'TIME' },
  { label: '主键', value: 'ID' }
]

const countText = computed(() => (
  tableTotal.value == null ? '统计中…' : `共 ${tableTotal.value} 张表`
))

const countTip = computed(() => {
  const scope = query.datasourceId ? nameOf(query.datasourceId) : '全部数据源'
  return `${scope}的表总数，不受关键字等筛选条件影响`
})

onMounted(async () => {
  await ensureLoaded()
  await reload()
})

async function load() {
  const params = {}
  if (query.datasourceId) params.datasourceId = query.datasourceId
  if (query.keyword) params.keyword = query.keyword
  if (query.businessName) params.businessName = query.businessName
  if (query.topic) params.topic = query.topic
  if (query.chatEnabled !== null && query.chatEnabled !== '') params.chatEnabled = query.chatEnabled
  if (query.synced !== null && query.synced !== '') params.synced = query.synced
  const data = (await listTables(params)) || []
  list.value = data.map(t => ({
    ...t,
    tableLabel: (t.schemaName ? t.schemaName + '.' : '') + t.tableName,
    businessName: t.businessName || '—',
    topic: t.topic || '—'
  }))
}

/** 表总数只随数据源变化，与关键字/主题等筛选条件无关 */
async function loadCount() {
  const params = {}
  if (query.datasourceId) params.datasourceId = query.datasourceId
  tableTotal.value = (await countTables(params)) ?? 0
}

function reload() {
  return Promise.all([load(), loadCount()])
}

function reset() {
  query.datasourceId = null
  query.keyword = ''
  query.businessName = ''
  query.topic = ''
  query.chatEnabled = null
  query.synced = null
  reload()
}

async function openDetail(row) {
  if (!row) return
  const detail = await getTable(row.id)
  const t = detail.table
  Object.assign(tableForm, {
    id: t.id,
    businessName: t.businessName || '',
    description: t.description || '',
    topic: t.topic || '',
    tags: t.tags || '',
    chatEnabled: t.chatEnabled || 0
  })
  columnsData.value = (detail.columns || []).map((c) => ({ ...c }))
  tableInfo.value = t
  drawer.value = true
}

async function saveTable() {
  savingTable.value = true
  try {
    await updateTable(tableForm.id, {
      businessName: tableForm.businessName,
      description: tableForm.description,
      topic: tableForm.topic,
      tags: tableForm.tags,
      chatEnabled: tableForm.chatEnabled
    })
    ElMessage.success('表信息已保存')
    await load()
  } finally {
    savingTable.value = false
  }
}

async function saveColumns() {
  savingColumns.value = true
  try {
    const payload = columnsData.value.map((c) => ({
      id: c.id,
      businessName: c.businessName,
      roleType: c.roleType,
      enumDict: c.enumDict,
      isTimeField: c.isTimeField,
      timeFormat: c.timeFormat
    }))
    await updateTableColumns(tableForm.id, payload)
    ElMessage.success('字段已保存')
  } finally {
    savingColumns.value = false
  }
}
</script>

<style scoped>
.advanced-filter {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
  margin-bottom: var(--spacing-16);
  padding-top: 8px;
  border-top: 1px solid var(--color-border);
  animation: filter-expand 200ms ease-out;
}

.af-item {
  flex: 1 1 160px;
  min-width: 140px;
}

.filter-arrow {
  margin-left: 2px;
  transition: transform var(--duration-fast) var(--ease-out);
}

.filter-arrow.open {
  transform: rotate(180deg);
}

@keyframes filter-expand {
  from { opacity: 0; transform: translateY(-4px); }
  to { opacity: 1; transform: translateY(0); }
}

@media (prefers-reduced-motion: reduce) {
  .advanced-filter { animation: none; }
  .filter-arrow { transition: none; }
}
</style>
