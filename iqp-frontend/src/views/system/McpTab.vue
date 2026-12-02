<template>
  <div>
    <AdminCard title="MCP 对接">
      <template #actions>
        <AppButton type="primary" @click="openCreate">新建密钥</AppButton>
        <AppButton @click="load">刷新</AppButton>
      </template>
      <DataTable :data="list" :columns="columns" :actions-width="160">
        <template #cell-keyPrefix="{ row }">
          <span class="mono">{{ row.keyPrefix }}…</span>
        </template>
        <template #cell-user="{ row }">{{ userLabel(row.userId) }}</template>
        <template #cell-status="{ row }">
          <StatusTag :value="row.status" :map="STATUS_MAP" />
        </template>
        <template #cell-lastUsedAt="{ row }">{{ row.lastUsedAt || '—' }}</template>
        <template #actions="{ row }">
          <TableAction v-if="row.status === 1" type="warning" @click="revoke(row)">吊销</TableAction>
          <TableAction type="danger" @click="remove(row)">删除</TableAction>
        </template>
      </DataTable>
      <template #hint>
        MCP 查询以密钥绑定用户的行列权限执行；明文密钥仅创建时展示一次，平台只存 SHA-256。
      </template>
    </AdminCard>

    <AdminCard title="接入说明">
      <div class="docs">
        <p><b>接口地址</b>：<code>POST /api/v1/mcp</code>（请求头：<code>X-API-Key: 你的密钥</code>）</p>
        <p>支持 JSON-RPC 2.0 方法：<code>initialize</code>、<code>tools/list</code>、<code>tools/call</code></p>
        <p>工具：<code>iqp_query</code>（问数，走完整链路：意图 → 双通道路由 → 权限 → 总结）、<code>iqp_list_metrics</code>（指标目录）</p>
        <CodeBlock copyable :code="CURL_SAMPLE" />
        <p>Dify / n8n / Cursor 等外部智能体：以自定义工具方式接入上述接口地址，鉴权用请求头传密钥。</p>
      </div>
    </AdminCard>

    <FormDialog v-model="dialog" title="新建密钥" width="480px" :loading="saving" confirm-text="创建" @confirm="save">
      <el-form label-width="90px">
        <el-form-item label="名称" required>
          <AppInput v-model="form.name" placeholder="用途备注，如：Dify 集成" maxlength="128" />
        </el-form-item>
        <el-form-item label="绑定用户" required>
          <AppSelect v-model="form.userId" :options="userOptions" filterable width="100%"
            placeholder="按该用户的权限执行 MCP 查询" />
        </el-form-item>
      </el-form>
    </FormDialog>

    <FormDialog v-model="keyDialog" title="密钥创建成功" width="520px">
      <div class="error-note mb8">请立即复制保存，明文仅此一次展示：</div>
      <AppInput :model-value="createdKey" readonly class="mono">
        <template #append>
          <AppButton @click="copyKey">复制</AppButton>
        </template>
      </AppInput>
      <template #footer>
        <AppButton type="primary" @click="keyDialog = false">我已保存</AppButton>
      </template>
    </FormDialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { listApiKeys, createApiKey, revokeApiKey, deleteApiKey } from '@/api'
import { useUsersAndRoles } from '@/composables/useUsersAndRoles'
import { confirmAction, confirmDelete } from '@/utils/confirm'
import AdminCard from '@/components/common/AdminCard.vue'
import FormDialog from '@/components/common/FormDialog.vue'
import CodeBlock from '@/components/common/CodeBlock.vue'
import { AppButton, AppInput, AppSelect, DataTable, TableAction, StatusTag } from '@/components/base'

const CURL_SAMPLE = `curl -X POST /api/v1/mcp \\
  -H "Content-Type: application/json" \\
  -H "X-API-Key: iqp-xxxxxxxx" \\
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"iqp_query","arguments":{"question":"近30天各区域销售额"}}}'`

const STATUS_MAP = {
  1: { text: '启用', type: 'success' },
  0: { text: '已吊销', type: 'danger' }
}

const { users, ensureLoaded: loadUsers, userLabel } = useUsersAndRoles()
const list = ref([])
const dialog = ref(false)
const saving = ref(false)
const keyDialog = ref(false)
const createdKey = ref('')
const form = reactive({ name: '', userId: null })

const columns = [
  { prop: 'id', label: '编号', width: 60 },
  { prop: 'name', label: '名称', minWidth: 140 },
  { key: 'keyPrefix', label: '密钥前缀', width: 120, slot: 'keyPrefix' },
  { key: 'user', label: '绑定用户', minWidth: 120, slot: 'user', showOverflowTooltip: true },
  { key: 'status', label: '状态', width: 100, slot: 'status' },
  { key: 'lastUsedAt', label: '最近使用', minWidth: 160, slot: 'lastUsedAt', showOverflowTooltip: true }
]

const userOptions = computed(() =>
  users.value.map(u => ({ label: u.username, value: u.id }))
)

onMounted(load)

async function load() {
  list.value = (await listApiKeys()) || []
  await loadUsers()
}

function openCreate() {
  form.name = ''
  form.userId = null
  dialog.value = true
}

async function save() {
  if (!form.name.trim()) { ElMessage.warning('请填写名称'); return }
  if (!form.userId) { ElMessage.warning('请选择绑定用户'); return }
  saving.value = true
  try {
    const created = await createApiKey({ name: form.name.trim(), userId: form.userId })
    dialog.value = false
    createdKey.value = created.apiKey
    keyDialog.value = true
    await load()
  } finally {
    saving.value = false
  }
}

async function copyKey() {
  await navigator.clipboard.writeText(createdKey.value)
  ElMessage.success('已复制')
}

async function revoke(row) {
  const ok = await confirmAction(`确定吊销 Key「${row.name}」？吊销后调用立即 401`, '吊销确认', '吊销')
  if (!ok) return
  await revokeApiKey(row.id)
  ElMessage.success('已吊销')
  await load()
}

async function remove(row) {
  const ok = await confirmDelete(`确定删除 Key「${row.name}」？`)
  if (!ok) return
  await deleteApiKey(row.id)
  ElMessage.success('已删除')
  await load()
}
</script>
