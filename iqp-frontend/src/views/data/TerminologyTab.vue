<template>
  <div>
    <AdminCard title="术语库">
      <template #actions>
        <AppButton type="primary" @click="openCreate">新建术语</AppButton>
        <AppButton @click="load">刷新</AppButton>
      </template>
      <FilterBar>
        <DataSourceSelect v-model="query.datasourceId" include-global placeholder="作用域（全部）" width="200px" @change="load" />
      </FilterBar>
      <DataTable :data="list" :columns="columns" :actions-width="130">
        <template #cell-synonyms="{ row }">{{ row.synonyms || '—' }}</template>
        <template #cell-scope="{ row }">
          <StatusTag
            :type="row.datasourceId ? 'primary' : 'success'"
            :text="row.datasourceId ? dsName(row.datasourceId, `#${row.datasourceId}`) : '全局'"
          />
        </template>
        <template #cell-enabled="{ row }">
          <el-switch :model-value="row.enabled === 1" @change="toggle(row)" />
        </template>
        <template #actions="{ row }">
          <AppButton @click="openEdit(row)">编辑</AppButton>
          <AppButton type="danger" @click="remove(row)">删除</AppButton>
        </template>
      </DataTable>
      <template #hint>
        术语在问数时自动匹配：口径说明注入 LLM 理解，同义词参与指标与表的召回扩展（如 GMV = 成交额 = 商品交易总额）。
      </template>
    </AdminCard>

    <FormDialog v-model="dialog" :title="editing ? '编辑术语' : '新建术语'" width="560px" :loading="saving" @confirm="save">
      <el-form label-width="90px">
        <el-form-item label="作用域">
          <DataSourceSelect v-model="form.datasourceId" placeholder="全局（所有数据源生效）" width="100%" />
        </el-form-item>
        <el-form-item label="主术语" required>
          <AppInput v-model="form.mainWord" placeholder="如：GMV" maxlength="128" />
        </el-form-item>
        <el-form-item label="同义词">
          <AppInput v-model="form.synonyms" placeholder="英文逗号分隔，如：成交额,商品交易总额" />
        </el-form-item>
        <el-form-item label="口径说明" required>
          <AppInput v-model="form.description" type="textarea" :rows="3"
            placeholder="注入 LLM 的口径解释，如：指已支付订单的金额总和，不含退款" />
        </el-form-item>
      </el-form>
    </FormDialog>
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import {
  listTerminologies, createTerminology, updateTerminology,
  deleteTerminology, toggleTerminology
} from '@/api'
import { useDataSources } from '@/composables/useDataSources'
import { confirmDelete } from '@/utils/confirm'
import AdminCard from '@/components/common/AdminCard.vue'
import FormDialog from '@/components/common/FormDialog.vue'
import DataSourceSelect from '@/components/business/DataSourceSelect.vue'
import { AppButton, AppInput, DataTable, StatusTag, FilterBar } from '@/components/base'

const { nameOf: dsName } = useDataSources()
const list = ref([])
const query = reactive({ datasourceId: null })
const dialog = ref(false)
const editing = ref(null)
const saving = ref(false)
const form = reactive({ datasourceId: null, mainWord: '', synonyms: '', description: '' })

const columns = [
  { prop: 'id', label: '编号', width: 60 },
  { prop: 'mainWord', label: '主术语', width: 140 },
  { key: 'synonyms', label: '同义词', minWidth: 180, slot: 'synonyms', showOverflowTooltip: true },
  { prop: 'description', label: '口径说明', minWidth: 220, showOverflowTooltip: true },
  { key: 'scope', label: '作用域', width: 140, slot: 'scope' },
  { key: 'enabled', label: '状态', width: 80, slot: 'enabled' }
]

onMounted(load)

async function load() {
  const params = {}
  if (query.datasourceId === 'global') params.globalOnly = true
  else if (query.datasourceId) params.datasourceId = query.datasourceId
  list.value = (await listTerminologies(params)) || []
}

function openCreate() {
  editing.value = null
  form.datasourceId = query.datasourceId && query.datasourceId !== 'global' ? query.datasourceId : null
  form.mainWord = ''
  form.synonyms = ''
  form.description = ''
  dialog.value = true
}

function openEdit(row) {
  editing.value = row
  form.datasourceId = row.datasourceId
  form.mainWord = row.mainWord
  form.synonyms = row.synonyms || ''
  form.description = row.description || ''
  dialog.value = true
}

async function save() {
  if (!form.mainWord.trim()) {
    ElMessage.warning('请填写主术语')
    return
  }
  if (!form.description.trim()) {
    ElMessage.warning('请填写口径说明')
    return
  }
  saving.value = true
  try {
    const payload = {
      datasourceId: form.datasourceId ?? null,
      mainWord: form.mainWord.trim(),
      synonyms: form.synonyms.trim(),
      description: form.description.trim()
    }
    if (editing.value) {
      await updateTerminology(editing.value.id, payload)
    } else {
      await createTerminology(payload)
    }
    ElMessage.success('已保存')
    dialog.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggle(row) {
  await toggleTerminology(row.id)
  await load()
}

async function remove(row) {
  const ok = await confirmDelete(`确定删除术语「${row.mainWord}」？`)
  if (!ok) return
  await deleteTerminology(row.id)
  ElMessage.success('已删除')
  await load()
}
</script>
