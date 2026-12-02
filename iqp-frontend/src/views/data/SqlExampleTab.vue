<template>
  <div>
    <AdminCard title="SQL 示例库">
      <template #actions>
        <AppButton type="primary" @click="openCreate">新建示例</AppButton>
        <AppButton @click="load">刷新</AppButton>
      </template>
      <FilterBar>
        <DataSourceSelect v-model="query.datasourceId" placeholder="数据源（全部）" width="200px" @change="load" />
        <AppInput v-model="query.keyword" placeholder="搜索问题关键字" width="220px"
          @keyup.enter="load" @clear="load" />
        <AppButton @click="load">搜索</AppButton>
      </FilterBar>
      <DataTable :data="list" :columns="columns" :actions-width="130">
        <template #cell-question="{ row }">{{ row.question }}</template>
        <template #cell-sql="{ row }"><span class="mono">{{ row.sqlText }}</span></template>
        <template #cell-datasource="{ row }">
          <StatusTag :text="dsName(row.datasourceId)" type="primary" />
        </template>
        <template #cell-source="{ row }">
          <StatusTag :type="row.source === 'FROM_EVALUATION' ? 'warning' : 'info'"
            :text="row.source === 'FROM_EVALUATION' ? '评测转入' : '人工'" />
        </template>
        <template #cell-status="{ row }">
          <el-switch :model-value="row.status === 'ENABLED'" @change="toggle(row)" />
        </template>
        <template #actions="{ row }">
          <AppButton @click="openEdit(row)">编辑</AppButton>
          <AppButton type="danger" @click="remove(row)">删除</AppButton>
        </template>
      </DataTable>
      <template #hint>
        自由问数少量示例素材：字面关键词命中优先注入，向量相似兜底（阈值 0.75）。标准答案评测案例可在「评测案例」页一键转入。
      </template>
    </AdminCard>

    <FormDialog v-model="dialog" :title="editing ? '编辑示例' : '新建示例'" width="640px" :loading="saving" @confirm="save">
      <el-form label-width="90px">
        <el-form-item label="数据源" required>
          <DataSourceSelect v-model="form.datasourceId" :clearable="false" placeholder="选择数据源" width="100%" />
        </el-form-item>
        <el-form-item label="问题" required>
          <AppInput v-model="form.question" type="textarea" :rows="2"
            placeholder="业务标准问法，如：上月各区域的退款金额" />
        </el-form-item>
        <el-form-item label="SQL" required>
          <AppInput v-model="form.sqlText" type="textarea" :rows="6" class="mono"
            placeholder="标准 SQL（只读 SELECT），如：SELECT region, SUM(refund_amount) FROM ..." />
        </el-form-item>
        <el-form-item label="优先级">
          <el-input-number v-model="form.priority" :min="0" :max="100" />
          <span class="hint-inline">数字越大越优先注入</span>
        </el-form-item>
      </el-form>
    </FormDialog>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import {
  listSqlExamples, createSqlExample, updateSqlExample,
  deleteSqlExample, toggleSqlExample
} from '@/api'
import { useDataSources } from '@/composables/useDataSources'
import { confirmDelete } from '@/utils/confirm'
import AdminCard from '@/components/common/AdminCard.vue'
import FormDialog from '@/components/common/FormDialog.vue'
import DataSourceSelect from '@/components/business/DataSourceSelect.vue'
import { AppButton, AppInput, DataTable, StatusTag, FilterBar } from '@/components/base'

const { nameOf: dsName } = useDataSources()
const list = ref([])
const query = reactive({ datasourceId: null, keyword: '' })
const dialog = ref(false)
const editing = ref(null)
const saving = ref(false)
const form = reactive({ datasourceId: null, question: '', sqlText: '', priority: 0 })

const columns = [
  { prop: 'id', label: '编号', width: 60 },
  { key: 'question', label: '问题', minWidth: 220, slot: 'question', showOverflowTooltip: true },
  { key: 'sql', label: 'SQL 语句', minWidth: 260, slot: 'sql', showOverflowTooltip: true },
  { key: 'datasource', label: '数据源', width: 140, slot: 'datasource' },
  { prop: 'priority', label: '优先级', width: 80 },
  { key: 'source', label: '来源', width: 100, slot: 'source' },
  { key: 'status', label: '状态', width: 80, slot: 'status' }
]

onMounted(load)

async function load() {
  const params = {}
  if (query.datasourceId) params.datasourceId = query.datasourceId
  if (query.keyword) params.keyword = query.keyword
  list.value = (await listSqlExamples(params)) || []
}

function openCreate() {
  editing.value = null
  form.datasourceId = query.datasourceId || null
  form.question = ''
  form.sqlText = ''
  form.priority = 0
  dialog.value = true
}

function openEdit(row) {
  editing.value = row
  form.datasourceId = row.datasourceId
  form.question = row.question
  form.sqlText = row.sqlText
  form.priority = row.priority ?? 0
  dialog.value = true
}

async function save() {
  if (!form.datasourceId) {
    ElMessage.warning('请选择数据源')
    return
  }
  if (!form.question.trim()) {
    ElMessage.warning('请填写问题')
    return
  }
  if (!form.sqlText.trim()) {
    ElMessage.warning('请填写 SQL')
    return
  }
  saving.value = true
  try {
    const payload = {
      datasourceId: form.datasourceId,
      question: form.question.trim(),
      sqlText: form.sqlText.trim(),
      priority: form.priority
    }
    if (editing.value) {
      await updateSqlExample(editing.value.id, payload)
    } else {
      await createSqlExample(payload)
    }
    ElMessage.success('已保存')
    dialog.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggle(row) {
  await toggleSqlExample(row.id)
  await load()
}

async function remove(row) {
  const ok = await confirmDelete(`确定删除示例「${row.question}」？`)
  if (!ok) return
  await deleteSqlExample(row.id)
  ElMessage.success('已删除')
  await load()
}
</script>
