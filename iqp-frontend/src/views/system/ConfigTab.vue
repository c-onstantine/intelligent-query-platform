<template>
  <div>
    <AdminCard title="系统配置">
      <template #actions>
        <AppButton @click="load">刷新</AppButton>
      </template>
      <DataTable :data="list" :columns="columns" :actions-width="160" row-key="configKey">
        <template #cell-value="{ row }">
          <AppInput
            v-if="editingKey === row.configKey"
            v-model="editingValue"
            size="small"
            @keyup.enter="save(row)"
          />
          <span v-else class="mono">{{ row.configValue ?? '（空）' }}</span>
        </template>
        <template #actions="{ row }">
          <AppButton v-if="editingKey !== row.configKey" @click="startEdit(row)">编辑</AppButton>
          <template v-else>
            <AppButton type="primary" :loading="saving" @click="save(row)">保存</AppButton>
            <AppButton @click="cancelEdit">取消</AppButton>
          </template>
        </template>
      </DataTable>
      <template #hint>修改即时生效（缓存 60s 内自动失效），无需重启服务。</template>
    </AdminCard>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { listConfigs, updateConfig } from '@/api'
import AdminCard from '@/components/common/AdminCard.vue'
import { AppButton, AppInput, DataTable } from '@/components/base'

const list = ref([])
const editingKey = ref('')
const editingValue = ref('')
const saving = ref(false)

const columns = [
  { prop: 'configKey', label: '配置项', minWidth: 220 },
  { key: 'value', label: '值', minWidth: 240, slot: 'value', showOverflowTooltip: true },
  { prop: 'description', label: '说明', minWidth: 200, showOverflowTooltip: true }
]

onMounted(load)

async function load() {
  list.value = (await listConfigs()) || []
}

function startEdit(row) {
  editingKey.value = row.configKey
  editingValue.value = row.configValue ?? ''
}

function cancelEdit() {
  editingKey.value = ''
  editingValue.value = ''
}

async function save(row) {
  if (!editingValue.value.trim()) {
    ElMessage.warning('配置值不能为空')
    return
  }
  saving.value = true
  try {
    await updateConfig(row.configKey, editingValue.value.trim())
    ElMessage.success('已保存')
    cancelEdit()
    await load()
  } finally {
    saving.value = false
  }
}
</script>
