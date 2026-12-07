<template>
  <div>
    <AdminCard title="数据权限">
      <template #actions>
        <AppButton @click="load">刷新</AppButton>
      </template>
      <FilterBar>
        <DataSourceSelect v-model="datasourceId" placeholder="选择数据源" width="220px" @change="load" />
      </FilterBar>

      <!-- 行权限 -->
      <h4 class="section-title">行级权限（树形条件 → 注入查询 WHERE）</h4>
      <AppButton type="primary" :disabled="!datasourceId" @click="openRowCreate">新建规则</AppButton>
      <DataTable :data="rowRules" :columns="rowColumns" :actions-width="170" class="section-table">
        <template #cell-filterTree="{ row }">{{ row.filterTree }}</template>
        <template #cell-bind="{ row }">{{ bindText(row) }}</template>
        <template #cell-enabled="{ row }">
          <el-switch :model-value="row.enabled === 1" @change="toggleRow(row)" />
        </template>
        <template #actions="{ row }">
          <TableAction @click="openRowEdit(row)">编辑</TableAction>
          <TableAction @click="openTest(row)">试跑</TableAction>
          <TableAction type="danger" @click="removeRow(row)">删除</TableAction>
        </template>
      </DataTable>

      <!-- 列权限 -->
      <h4 class="section-title">列级权限（脱敏展示 / 直接隐藏）</h4>
      <AppButton type="primary" :disabled="!datasourceId" @click="openColumnCreate">新建列权限</AppButton>
      <DataTable :data="columnRules" :columns="columnColumns" :actions-width="130" class="section-table">
        <template #cell-action="{ row }">
          <StatusTag :type="row.action === 'DENY' ? 'danger' : 'warning'" :text="row.action === 'DENY' ? '隐藏' : '脱敏'" />
        </template>
        <template #cell-bind="{ row }">{{ bindText(row) }}</template>
        <template #cell-enabled="{ row }">
          <el-switch :model-value="row.enabled === 1" @change="toggleColumn(row)" />
        </template>
        <template #actions="{ row }">
          <TableAction @click="openColumnEdit(row)">编辑</TableAction>
          <TableAction type="danger" @click="removeColumn(row)">删除</TableAction>
        </template>
      </DataTable>

      <!-- 数据源访问控制绑定 -->
      <h4 class="section-title">数据源访问控制（绑定用户/角色 → 可见数据源白名单）</h4>
      <AppButton type="primary" :disabled="!datasourceId" @click="openBindingCreate">添加绑定</AppButton>
      <DataTable :data="bindings" :columns="bindingColumns" :actions-width="90" class="section-table">
        <template #cell-bindType="{ row }">
          <StatusTag :type="row.userId ? 'primary' : 'warning'" :text="row.userId ? '用户' : '角色'" />
        </template>
        <template #cell-bindObject="{ row }">{{ bindText(row) }}</template>
        <template #cell-datasource="{ row }">{{ dsName(row.datasourceId) }}</template>
        <template #actions="{ row }">
          <TableAction type="danger" @click="removeBinding(row)">删除</TableAction>
        </template>
      </DataTable>
      <template #hint>
        开关 permission.datasource.access-control-enabled（系统配置）开启后生效：普通用户仅可见被绑定的数据源（无绑定则均不可见），ADMIN 角色豁免；叠加工作空间归属过滤。
      </template>
    </AdminCard>

    <!-- 数据源绑定编辑 -->
    <FormDialog v-model="bindingDialog" title="添加数据源绑定" width="480px" :loading="saving" @confirm="saveBinding">
      <el-form label-width="80px">
        <el-form-item label="数据源">
          <DataSourceSelect v-model="bindingForm.datasourceId" :clearable="false" placeholder="选择数据源" width="100%" />
        </el-form-item>
        <el-form-item label="绑定">
          <BindingSelects v-model:user-id="bindingForm.userId" v-model:role-id="bindingForm.roleId" />
        </el-form-item>
      </el-form>
    </FormDialog>

    <!-- 行权限编辑 -->
    <FormDialog v-model="rowDialog" :title="rowEditing ? '编辑行权限' : '新建行权限'" width="720px" :loading="saving" @confirm="saveRow">
      <el-form label-width="80px">
        <el-form-item label="规则名" required>
          <AppInput v-model="rowForm.ruleName" maxlength="128" placeholder="如：华东大区只能看华东" />
        </el-form-item>
        <el-form-item label="绑定">
          <BindingSelects v-model:user-id="rowForm.userId" v-model:role-id="rowForm.roleId" />
        </el-form-item>
        <el-form-item label="过滤条件" required>
          <FilterTreeEditor :node="rowForm.tree" :is-root="true" :field-options="fieldOptions" />
        </el-form-item>
      </el-form>
    </FormDialog>

    <!-- 试跑 -->
    <FormDialog v-model="testDialog" title="试跑：行权限注入预览" width="720px">
      <AppInput v-model="testSql" type="textarea" :rows="3" placeholder="输入一条 SELECT 语句" />
      <div class="test-result">
        <CodeBlock label="注入后 SQL" :code="testResult?.injectedSql" empty="（点击试跑查看）" min-height="48px" />
      </div>
      <template #footer>
        <AppButton @click="testDialog = false">关闭</AppButton>
        <AppButton type="primary" :loading="testing" @click="runTest">试跑</AppButton>
      </template>
    </FormDialog>

    <!-- 列权限编辑 -->
    <FormDialog v-model="columnDialog" :title="columnEditing ? '编辑列权限' : '新建列权限'" width="520px" :loading="saving" @confirm="saveColumn">
      <el-form label-width="80px">
        <el-form-item label="表名" required>
          <AppSelect v-model="columnForm.tableName" :options="tableNameOptions" filterable allow-create width="100%"
            placeholder="选择表" @change="onColumnTableChange" />
        </el-form-item>
        <el-form-item label="列名" required>
          <AppSelect v-model="columnForm.columnName" :options="columnNameOptionsForForm" filterable allow-create width="100%"
            placeholder="选择字段" :disabled="!columnForm.tableName" />
        </el-form-item>
        <el-form-item label="动作" required>
          <el-radio-group v-model="columnForm.action">
            <el-radio-button value="MASK">脱敏展示</el-radio-button>
            <el-radio-button value="DENY">直接隐藏</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="绑定">
          <BindingSelects v-model:user-id="columnForm.userId" v-model:role-id="columnForm.roleId" />
        </el-form-item>
      </el-form>
    </FormDialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import FilterTreeEditor from '@/components/business/FilterTreeEditor.vue'
import {
  listRowPermissions, createRowPermission, updateRowPermission,
  deleteRowPermission, toggleRowPermission, testRowFilter,
  listColumnPermissions, createColumnPermission, updateColumnPermission,
  deleteColumnPermission, toggleColumnPermission,
  listDatasourceBindings, createDatasourceBinding, deleteDatasourceBinding,
  listTables, getTable
} from '@/api'
import { useDataSources } from '@/composables/useDataSources'
import { useUsersAndRoles } from '@/composables/useUsersAndRoles'
import { confirmDelete } from '@/utils/confirm'
import AdminCard from '@/components/common/AdminCard.vue'
import FormDialog from '@/components/common/FormDialog.vue'
import DataSourceSelect from '@/components/business/DataSourceSelect.vue'
import BindingSelects from '@/components/business/BindingSelects.vue'
import CodeBlock from '@/components/common/CodeBlock.vue'
import { AppButton, AppInput, AppSelect, DataTable, TableAction, StatusTag, FilterBar } from '@/components/base'

const { dataSources, ensureLoaded: loadDataSources, nameOf: dsName } = useDataSources()
const { ensureLoaded: loadUsersAndRoles, userLabel, roleName } = useUsersAndRoles()
const datasourceId = ref(null)
const rowRules = ref([])
const columnRules = ref([])
const bindings = ref([])

const rowColumns = [
  { prop: 'id', label: '编号', width: 60 },
  { prop: 'ruleName', label: '规则名', minWidth: 140 },
  { key: 'filterTree', label: '过滤条件', minWidth: 260, slot: 'filterTree', showOverflowTooltip: true },
  { key: 'bind', label: '绑定', minWidth: 150, slot: 'bind', showOverflowTooltip: true },
  { key: 'enabled', label: '状态', width: 80, slot: 'enabled' }
]

const columnColumns = [
  { prop: 'id', label: '编号', width: 60 },
  { prop: 'tableName', label: '表名', minWidth: 140 },
  { prop: 'columnName', label: '列名', minWidth: 120 },
  { key: 'action', label: '动作', width: 100, slot: 'action' },
  { key: 'bind', label: '绑定', minWidth: 150, slot: 'bind', showOverflowTooltip: true },
  { key: 'enabled', label: '状态', width: 80, slot: 'enabled' }
]

const bindingColumns = [
  { prop: 'id', label: '编号', width: 60 },
  { key: 'bindType', label: '绑定类型', width: 100, slot: 'bindType' },
  { key: 'bindObject', label: '绑定对象', minWidth: 160, slot: 'bindObject', showOverflowTooltip: true },
  { key: 'datasource', label: '数据源', minWidth: 160, slot: 'datasource', showOverflowTooltip: true }
]

const bindingDialog = ref(false)
const bindingForm = reactive({ datasourceId: null, userId: null, roleId: null })

const rowDialog = ref(false)
const rowEditing = ref(null)
const saving = ref(false)
const rowForm = reactive({ ruleName: '', userId: null, roleId: null, tree: null })

const columnDialog = ref(false)
const columnEditing = ref(null)
const columnForm = reactive({ tableName: '', columnName: '', action: 'MASK', userId: null, roleId: null })

const testDialog = ref(false)
const testSql = ref('')
const testResult = ref(null)
const testing = ref(false)
const testFilterTree = ref('')

const tableOptions = ref([])
const tableColumnCache = ref({})
const fieldOptions = ref([])

onMounted(load)

const tableNameOptions = computed(() =>
  tableOptions.value.map(t => ({
    label: t.businessName ? t.tableName + '（' + t.businessName + '）' : t.tableName,
    value: t.tableName
  }))
)

const selectedTableMetaId = computed(() => {
  const t = tableOptions.value.find(x => x.tableName === columnForm.tableName)
  return t ? t.id : null
})

const columnNameOptionsForForm = computed(() => {
  const cols = (selectedTableMetaId.value && tableColumnCache.value[selectedTableMetaId.value]) || []
  const opts = cols.map(c => ({
    label: c.businessName ? c.businessName + '（' + c.columnName + '）' : c.columnName,
    value: c.columnName
  }))
  const cur = columnForm.columnName
  if (cur && !opts.some(o => o.value === cur)) {
    return [{ label: cur, value: cur }, ...opts]
  }
  return opts
})

/** 按 tableMetaId 缓存字段列表，避免重复请求 */
async function ensureTableColumns(tableMetaId) {
  if (!tableMetaId || tableColumnCache.value[tableMetaId]) return
  const detail = await getTable(tableMetaId)
  tableColumnCache.value[tableMetaId] = (detail.columns || []).map(c => ({ ...c }))
}

async function onColumnTableChange() {
  if (!selectedTableMetaId.value) {
    columnForm.columnName = ''
    return
  }
  await ensureTableColumns(selectedTableMetaId.value)
  const cols = tableColumnCache.value[selectedTableMetaId.value] || []
  if (columnForm.columnName && !cols.some(c => c.columnName === columnForm.columnName)) {
    columnForm.columnName = ''
  }
}

/** 行权限字段下拉：按表分组展示该数据源下所有字段 */
async function loadFieldOptions() {
  if (!datasourceId.value) {
    fieldOptions.value = []
    return
  }
  if (!tableOptions.value.length) {
    tableOptions.value = (await listTables({ datasourceId: datasourceId.value })) || []
  }
  await Promise.all(tableOptions.value.map(t => ensureTableColumns(t.id)))
  fieldOptions.value = tableOptions.value
    .map(t => ({
      label: t.businessName ? t.tableName + '（' + t.businessName + '）' : t.tableName,
      value: t.tableName,
      options: (tableColumnCache.value[t.id] || []).map(c => ({
        label: c.businessName ? c.columnName + '（' + c.businessName + '）' : c.columnName,
        value: c.columnName
      }))
    }))
    .filter(g => g.options.length)
}

async function load() {
  await loadDataSources()
  await loadUsersAndRoles()
  if (!datasourceId.value) {
    datasourceId.value = dataSources.value[0]?.id ?? null
  }
  if (!datasourceId.value) return
  rowRules.value = (await listRowPermissions({ datasourceId: datasourceId.value })) || []
  columnRules.value = (await listColumnPermissions({ datasourceId: datasourceId.value })) || []
  bindings.value = (await listDatasourceBindings({ datasourceId: datasourceId.value })) || []
  tableOptions.value = (await listTables({ datasourceId: datasourceId.value })) || []
}

/** 绑定对象展示：用户 / 角色 / 所有人 */
function bindText(row) {
  if (row.userId) return `用户：${userLabel(row.userId)}`
  if (row.roleId) return `角色：${roleName(row.roleId)}`
  return '所有人'
}

async function saveBinding() {
  if (!bindingForm.datasourceId) { ElMessage.warning('请选择数据源'); return }
  if (!bindingForm.userId && !bindingForm.roleId) { ElMessage.warning('用户与角色必须二选一'); return }
  if (bindingForm.userId && bindingForm.roleId) { ElMessage.warning('用户与角色只能选一个'); return }
  saving.value = true
  try {
    await createDatasourceBinding({ ...bindingForm })
    ElMessage.success('绑定已添加')
    bindingDialog.value = false
    bindingForm.userId = null
    bindingForm.roleId = null
    await load()
  } finally { saving.value = false }
}

async function removeBinding(row) {
  const ok = await confirmDelete('确认删除该数据源绑定？')
  if (!ok) return
  await deleteDatasourceBinding(row.id)
  ElMessage.success('已删除')
  await load()
}

function openBindingCreate() {
  bindingForm.datasourceId = datasourceId.value
  bindingForm.userId = null
  bindingForm.roleId = null
  bindingDialog.value = true
}

function newTree() {
  return { type: 'group', logic: 'AND', children: [{ type: 'condition', field: '', op: '=', value: '' }] }
}

function openRowCreate() {
  rowEditing.value = null
  rowForm.ruleName = ''
  rowForm.userId = null
  rowForm.roleId = null
  rowForm.tree = newTree()
  rowDialog.value = true
  loadFieldOptions()
}

function openRowEdit(row) {
  rowEditing.value = row
  rowForm.ruleName = row.ruleName
  rowForm.userId = row.userId
  rowForm.roleId = row.roleId
  try {
    rowForm.tree = JSON.parse(row.filterTree)
  } catch (e) {
    rowForm.tree = newTree()
  }
  rowDialog.value = true
  loadFieldOptions()
}

function validateTree(node) {
  if (node.type === 'group') {
    if (!node.children?.length) {
      ElMessage.warning('条件组至少包含一个子条件')
      return false
    }
    return node.children.every(validateTree)
  }
  if (!node.field?.trim()) {
    ElMessage.warning('条件字段名不能为空')
    return false
  }
  if (!/^[a-zA-Z_][a-zA-Z0-9_]*$/.test(node.field.trim())) {
    ElMessage.warning(`字段名「${node.field}」非法（仅字母数字下划线）`)
    return false
  }
  const v = node.value
  if (node.op === 'IS NULL' || node.op === 'IS NOT NULL') return true
  if (Array.isArray(v) ? !v.length : (v == null || v === '')) {
    ElMessage.warning(`条件「${node.field}」的值不能为空`)
    return false
  }
  return true
}

async function saveRow() {
  if (!rowForm.ruleName.trim()) {
    ElMessage.warning('请填写规则名')
    return
  }
  if (!validateTree(rowForm.tree)) return
  saving.value = true
  try {
    const payload = {
      datasourceId: datasourceId.value,
      ruleName: rowForm.ruleName.trim(),
      userId: rowForm.userId,
      roleId: rowForm.roleId,
      filterTree: JSON.stringify(rowForm.tree)
    }
    if (rowEditing.value) {
      await updateRowPermission(rowEditing.value.id, payload)
    } else {
      await createRowPermission(payload)
    }
    ElMessage.success('已保存')
    rowDialog.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggleRow(row) {
  await toggleRowPermission(row.id)
  await load()
}

async function removeRow(row) {
  const ok = await confirmDelete(`确定删除行权限「${row.ruleName}」？`)
  if (!ok) return
  await deleteRowPermission(row.id)
  ElMessage.success('已删除')
  await load()
}

function openTest(row) {
  testDialog.value = true
  testResult.value = null
  testSql.value = 'SELECT * FROM your_table'
  testFilterTree.value = row.filterTree
}

async function runTest() {
  if (!testSql.value.trim()) {
    ElMessage.warning('请输入 SQL')
    return
  }
  testing.value = true
  try {
    testResult.value = await testRowFilter({
      sql: testSql.value.trim(),
      filterTree: testFilterTree.value
    })
  } finally {
    testing.value = false
  }
}

function openColumnCreate() {
  columnEditing.value = null
  columnForm.tableName = ''
  columnForm.columnName = ''
  columnForm.action = 'MASK'
  columnForm.userId = null
  columnForm.roleId = null
  columnDialog.value = true
}

function openColumnEdit(row) {
  columnEditing.value = row
  columnForm.tableName = row.tableName
  columnForm.columnName = row.columnName
  columnForm.action = row.action
  columnForm.userId = row.userId
  columnForm.roleId = row.roleId
  columnDialog.value = true
  const t = tableOptions.value.find(x => x.tableName === row.tableName)
  if (t) ensureTableColumns(t.id)
}

async function saveColumn() {
  if (!columnForm.tableName.trim() || !columnForm.columnName.trim()) {
    ElMessage.warning('请填写表名与列名')
    return
  }
  saving.value = true
  try {
    const payload = {
      datasourceId: datasourceId.value,
      tableName: columnForm.tableName.trim(),
      columnName: columnForm.columnName.trim(),
      action: columnForm.action,
      userId: columnForm.userId,
      roleId: columnForm.roleId
    }
    if (columnEditing.value) {
      await updateColumnPermission(columnEditing.value.id, payload)
    } else {
      await createColumnPermission(payload)
    }
    ElMessage.success('已保存')
    columnDialog.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggleColumn(row) {
  await toggleColumnPermission(row.id)
  await load()
}

async function removeColumn(row) {
  const ok = await confirmDelete(`确定删除列权限「${row.tableName}.${row.columnName}」？`)
  if (!ok) return
  await deleteColumnPermission(row.id)
  ElMessage.success('已删除')
  await load()
}
</script>
