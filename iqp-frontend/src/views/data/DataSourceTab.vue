<template>
  <div>
    <AdminCard title="数据源列表">
      <template #actions>
        <AppButton type="primary" @click="openDialog()">＋ 新增数据源</AppButton>
      </template>

      <FilterBar>
        <AppInput v-model="query.keyword" placeholder="名称 / 库名 / 主机 关键词" width="220px"
          clearable @keydown.enter="search" @clear="search" />
        <AppSelect v-model="query.dbType" :options="dbTypeFilterOptions" width="160px"
          placeholder="数据库类型" clearable @change="search" />
        <AppSelect v-model="query.status" :options="statusOptions" width="120px"
          placeholder="状态" clearable @change="search" />
        <AppButton type="primary" @click="search">查询</AppButton>
        <AppButton @click="reset">重置</AppButton>
        <AppButton link type="primary" @click="advancedOpen = !advancedOpen">
          {{ advancedOpen ? '收起筛选' : '更多筛选' }}
          <el-icon class="filter-arrow" :class="{ open: advancedOpen }"><ArrowDown /></el-icon>
        </AppButton>
      </FilterBar>

      <div v-if="advancedOpen" class="advanced-filter">
        <div class="af-item">
          <AppSelect v-model="query.workspaceId" :options="workspaceFilterOptions" width="100%"
            placeholder="工作空间（全部）" clearable @change="search" />
        </div>
        <div class="af-item">
          <AppInput v-model="query.host" placeholder="主机地址模糊匹配" width="100%"
            clearable @keydown.enter="search" @clear="search" />
        </div>
        <div class="af-item">
          <AppInput v-model="query.username" placeholder="用户名模糊匹配" width="100%"
            clearable @keydown.enter="search" @clear="search" />
        </div>
      </div>

      <DataTable :data="filteredList" :columns="columns" :actions-width="270">
        <template #cell-dbType="{ row }">
          <StatusTag :type="isPgLike(row.dbType) ? 'success' : 'primary'" :text="dbTypeLabel(row.dbType)" />
        </template>
        <template #cell-connection="{ row }">
          <span class="mono">{{ row.host }}:{{ row.port }}/{{ row.databaseName }}</span>
        </template>
        <template #cell-workspace="{ row }">
          <span :class="{ muted: !row.workspaceId }">{{ workspaceName(row.workspaceId) }}</span>
        </template>
        <template #cell-status="{ row }">
          <StatusTag :type="row.status === 1 ? 'success' : 'info'" :text="row.status === 1 ? '启用' : '停用'" />
        </template>
        <template #cell-lastSync="{ row }">
          <span :class="{ muted: !row.lastSyncAt }">{{ row.lastSyncAt ? formatTime(row.lastSyncAt) : '—' }}</span>
        </template>
        <template #actions="{ row }">
          <TableAction @click="test(row)">测试</TableAction>
          <TableAction type="success" @click="sync(row)">同步</TableAction>
          <TableAction type="warning" @click="openExcel(row)">导入 Excel</TableAction>
          <TableAction @click="openDialog(row)">编辑</TableAction>
          <TableAction type="danger" @click="remove(row)">删除</TableAction>
        </template>
      </DataTable>
    </AdminCard>

    <FormDialog v-model="dialog" :title="form.id ? '编辑数据源' : '新增数据源'" width="540px" :loading="saving" @confirm="save">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
        <el-form-item label="名称" prop="name"><AppInput v-model="form.name" /></el-form-item>
        <el-form-item prop="dbType">
          <template #label>数据库类型<FieldTip content="MySQL 协议系（MySQL、MariaDB、TiDB、OceanBase、Doris、StarRocks）或 PostgreSQL 协议系（PostgreSQL、GaussDB、KingbaseES）。决定连接串格式和元数据查询方式" /></template>
          <AppSelect v-model="form.dbType" :options="dbTypeOptions" width="100%" :clearable="false" />
        </el-form-item>
        <el-form-item label="主机" prop="host">
          <AppInput v-model="form.host" placeholder="如 192.168.1.100" />
        </el-form-item>
        <el-form-item label="端口" prop="port">
          <el-input-number v-model="form.port" :min="1" :max="65535" :placeholder="String(DEFAULT_PORTS[form.dbType] || '')" style="width:100%" />
        </el-form-item>
        <el-form-item label="库名" prop="databaseName"><AppInput v-model="form.databaseName" /></el-form-item>
        <el-form-item label="用户名" prop="username"><AppInput v-model="form.username" /></el-form-item>
        <el-form-item label="密码" prop="password">
          <AppInput v-model="form.password" type="password" show-password
            :placeholder="form.id ? '留空则不修改' : ''" />
        </el-form-item>
        <el-form-item>
          <template #label>JDBC参数<FieldTip content="可选，附加 JDBC 连接参数，如 useSSL=false&amp;characterEncoding=utf8。留空使用默认" /></template>
          <AppInput v-model="form.jdbcParams" placeholder="可选" />
        </el-form-item>
        <el-form-item>
          <template #label>池大小<FieldTip content="连接池最大连接数，默认 10。根据并发查询量调整，过大浪费资源，过小导致排队" /></template>
          <el-input-number v-model="form.poolMaxSize" :min="1" :max="50" />
        </el-form-item>
        <el-form-item>
          <template #label>工作空间<FieldTip content="数据源归属的工作空间。用户归属某空间后仅可见同空间与共享数据源。选「全工作空间共享」则所有人可见" /></template>
          <AppSelect v-model="form.workspaceId" :options="workspaceOptions" width="100%"
            placeholder="全工作空间共享" />
        </el-form-item>
      </el-form>
      <template #footer>
        <AppButton @click="dialog = false">取消</AppButton>
        <AppButton :loading="testing" @click="testConn">测试连接</AppButton>
        <AppButton type="primary" :loading="saving" @click="save">保存</AppButton>
      </template>
    </FormDialog>

    <FormDialog v-model="excelDialog" :title="`Excel 导入 → ${excelDs?.name || ''}`" width="480px"
      confirm-text="导入" :loading="importing" @confirm="doImportExcel">
      <el-alert type="info" :closable="false" show-icon
        title="读取 .xlsx 首个工作表（表头为第一行，上限 1 万行），在目标库创建新表并写入数据" />
      <el-form label-width="90px" style="margin-top:14px">
        <el-form-item label="新表名" required>
          <AppInput v-model="excelTable" placeholder="如 excel_orders（字母/数字/下划线）" />
        </el-form-item>
        <el-form-item label="文件" required>
          <input ref="excelFile" type="file" accept=".xlsx" />
        </el-form-item>
      </el-form>
    </FormDialog>
  </div>
</template>

<script setup>
import { ref, computed, watch, onMounted, nextTick } from 'vue'
import { ElMessage } from 'element-plus'
import {
  createDataSource, updateDataSource, deleteDataSource,
  testDataSource, testDatasourceConnection, syncDataSource,
  listWorkspaces, listDataSources, importExcel
} from '@/api'
import { useDataSources } from '@/composables/useDataSources'
import { confirmDelete } from '@/utils/confirm'
import AdminCard from '@/components/common/AdminCard.vue'
import FormDialog from '@/components/common/FormDialog.vue'
import { AppButton, AppInput, AppSelect, DataTable, TableAction, StatusTag, FilterBar, FieldTip } from '@/components/base'

const DB_TYPES = {
  mysql: [
    { value: 'MYSQL', label: 'MySQL', port: 3306 },
    { value: 'MARIADB', label: 'MariaDB', port: 3306 },
    { value: 'TIDB', label: 'TiDB', port: 4000 },
    { value: 'OCEANBASE', label: 'OceanBase', port: 2881 },
    { value: 'DORIS', label: 'Apache Doris', port: 9030 },
    { value: 'STARROCKS', label: 'StarRocks', port: 9030 }
  ],
  pg: [
    { value: 'POSTGRES', label: 'PostgreSQL', port: 5432 },
    { value: 'GAUSSDB', label: 'GaussDB', port: 5432 },
    { value: 'KINGBASE', label: 'KingbaseES', port: 54321 }
  ]
}
const DEFAULT_PORTS = Object.fromEntries(
  [...DB_TYPES.mysql, ...DB_TYPES.pg].map(t => [t.value, t.port])
)

const dbTypeOptions = [
  { label: 'MySQL 协议', options: DB_TYPES.mysql.map(t => ({ label: t.label, value: t.value })) },
  { label: 'PostgreSQL 协议', options: DB_TYPES.pg.map(t => ({ label: t.label, value: t.value })) }
]

const isPgLike = (type) => ['POSTGRES', 'GAUSSDB', 'KINGBASE'].includes(type)
const dbTypeLabel = (type) => (dbTypeFilterOptions.find(o => o.value === type) || {}).label || type

// 本地查询列表（带条件），全局单例 useDataSources 仅供其它页面下拉同步
const list = ref([])
const { refresh: refreshGlobal } = useDataSources()
const advancedOpen = ref(false)
const query = ref({ keyword: '', dbType: null, status: null, workspaceId: null, host: '', username: '' })

const dbTypeFilterOptions = Object.values(DB_TYPES).flat().map(t => ({ label: t.label, value: t.value }))
const statusOptions = [
  { label: '启用', value: 1 },
  { label: '停用', value: 0 }
]

const filteredList = computed(() => list.value)

async function load() {
  const params = {}
  if (query.value.keyword?.trim()) params.keyword = query.value.keyword.trim()
  if (query.value.dbType) params.dbType = query.value.dbType
  if (query.value.status !== null && query.value.status !== '') params.status = query.value.status
  if (query.value.workspaceId !== null && query.value.workspaceId !== '') params.workspaceId = query.value.workspaceId
  if (query.value.host?.trim()) params.host = query.value.host.trim()
  if (query.value.username?.trim()) params.username = query.value.username.trim()
  list.value = (await listDataSources(params)) || []
}

function search() { load() }

async function reset() {
  query.value = { keyword: '', dbType: null, status: null, workspaceId: null, host: '', username: '' }
  await load()
}

const columns = [
  { prop: 'id', label: '编号', width: 64, align: 'center' },
  { prop: 'name', label: '名称', minWidth: 150, showOverflowTooltip: true },
  { key: 'dbType', label: '类型', width: 130, align: 'center', slot: 'dbType' },
  { key: 'connection', label: '连接', minWidth: 210, slot: 'connection', showOverflowTooltip: true },
  { prop: 'username', label: '用户名', minWidth: 110, showOverflowTooltip: true },
  { key: 'workspace', label: '工作空间', minWidth: 120, align: 'center', slot: 'workspace', showOverflowTooltip: true },
  { key: 'status', label: '状态', width: 90, align: 'center', slot: 'status' },
  { key: 'lastSync', label: '最近同步', width: 170, align: 'center', slot: 'lastSync' }
]

const workspaces = ref([])
const workspaceOptions = computed(() =>
  workspaces.value.map(ws => ({ label: ws.name, value: ws.id }))
)
const workspaceFilterOptions = computed(() => [
  { label: '共享（无归属）', value: 0 },
  ...workspaceOptions.value
])
const workspaceName = (id) => {
  const ws = workspaces.value.find(w => w.id === id)
  return ws ? ws.name : (id ? `#${id}` : '共享')
}
async function loadWorkspaces() {
  try { workspaces.value = await listWorkspaces() } catch (e) { workspaces.value = [] }
}

const excelDialog = ref(false)
const excelDs = ref(null)
const excelTable = ref('')
const importing = ref(false)
const excelFile = ref(null)

function openExcel(row) {
  excelDs.value = row
  excelTable.value = ''
  excelDialog.value = true
}

async function doImportExcel() {
  const file = excelFile.value?.files?.[0]
  if (!excelTable.value.trim()) { ElMessage.warning('请输入新表名'); return }
  if (!file) { ElMessage.warning('请选择 .xlsx 文件'); return }
  importing.value = true
  try {
    const r = await importExcel(excelDs.value.id, file, excelTable.value.trim())
    ElMessage.success(`导入完成：${r.tableName}，共 ${r.rowCount} 行，请点击「同步」刷新元数据`)
    excelDialog.value = false
  } catch (e) { /* 拦截器已提示 */ }
  finally { importing.value = false }
}

const dialog = ref(false)
const saving = ref(false)
const testing = ref(false)
const formRef = ref(null)
const emptyForm = () => ({
  id: null, name: '', dbType: 'MYSQL', host: '', port: DEFAULT_PORTS.MYSQL, databaseName: '',
  username: '', password: '', jdbcParams: '', poolMaxSize: 10, status: 1, workspaceId: null
})
const form = ref(emptyForm())

const rules = {
  name: [{ required: true, message: '请输入名称', trigger: 'blur' }],
  dbType: [{ required: true, message: '请选择数据库类型' }],
  host: [{ required: true, message: '请输入主机地址', trigger: 'blur' }],
  port: [{ required: true, message: '请输入端口', trigger: 'blur' }],
  databaseName: [{ required: true, message: '请输入库名', trigger: 'blur' }],
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{
    validator: (rule, value, cb) => {
      if (!form.value.id && !value) cb(new Error('请输入密码'))
      else cb()
    },
    trigger: 'blur'
  }]
}

// 切换数据库类型时联动默认端口：端口为空或仍是上一类型的默认值时自动切换，自定义端口保留
watch(() => form.value.dbType, (type, oldType) => {
  if (!type || type === oldType) return
  const prevDefault = oldType ? DEFAULT_PORTS[oldType] : null
  if (!form.value.port || form.value.port === prevDefault) {
    form.value.port = DEFAULT_PORTS[type]
  }
})

onMounted(() => { load(); loadWorkspaces() })

async function reloadAll() {
  await Promise.all([load(), refreshGlobal()])
}

function openDialog(row) {
  form.value = row ? { ...emptyForm(), ...row, password: '' } : emptyForm()
  dialog.value = true
  nextTick(() => formRef.value?.clearValidate())
}

async function save() {
  // 端口清空时自动回填当前类型的默认端口
  if (!form.value.port) form.value.port = DEFAULT_PORTS[form.value.dbType]
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    const { id, ...body } = form.value
    if (!form.value.password && id) delete body.password
    if (id) await updateDataSource(id, body)
    else await createDataSource(body)
    ElMessage.success('保存成功')
    dialog.value = false
    await reloadAll()
  } finally { saving.value = false }
}

// 保存前用表单当前配置测试连通性（编辑时密码留空则用已存密码测试）
async function testConn() {
  if (!form.value.port) form.value.port = DEFAULT_PORTS[form.value.dbType]
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  testing.value = true
  try {
    const { id, dbType, host, port, databaseName, username, password, jdbcParams } = form.value
    const msg = await testDatasourceConnection({ id, dbType, host, port, databaseName, username, password, jdbcParams })
    ElMessage.success(msg)
  } catch (e) { /* 拦截器已提示 */ }
  finally { testing.value = false }
}

async function test(row) {
  try {
    const msg = await testDataSource(row.id)
    ElMessage.success(msg)
  } catch (e) { /* 拦截器已提示 */ }
}

async function sync(row) {
  ElMessage.info('正在同步元数据…')
  try {
    const r = await syncDataSource(row.id)
    ElMessage.success(`同步完成，字段数：${r.syncedColumns}`)
    await reloadAll()
  } catch (e) { /* 拦截器已提示 */ }
}

async function remove(row) {
  const ok = await confirmDelete(`确认删除数据源「${row.name}」？`)
  if (!ok) return
  await deleteDataSource(row.id)
  ElMessage.success('已删除')
  await reloadAll()
}

function formatTime(t) {
  return new Date(t).toLocaleString('zh-CN', { hour12: false })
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
  flex: 1 1 180px;
  min-width: 160px;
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
