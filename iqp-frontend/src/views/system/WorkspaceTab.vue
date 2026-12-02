<template>
  <div>
    <AdminCard title="工作空间"
      note="工作空间用于数据源隔离：用户归属某空间后，仅可见「共享（无归属）」与「同空间」的数据源；ADMIN 角色不受限">
      <template #actions>
        <AppButton type="primary" @click="openDialog()">＋ 新建工作空间</AppButton>
      </template>
      <DataTable :data="list" :columns="columns" :actions-width="230">
        <template #actions="{ row }">
          <TableAction @click="openMembers(row)">成员管理</TableAction>
          <TableAction @click="openDialog(row)">编辑</TableAction>
          <TableAction type="danger" @click="remove(row)">删除</TableAction>
        </template>
      </DataTable>
    </AdminCard>

    <FormDialog v-model="dialog" :title="form.id ? '编辑工作空间' : '新建工作空间'" width="440px" :loading="saving" @confirm="save">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="72px">
        <el-form-item label="名称" prop="name"><AppInput v-model="form.name" /></el-form-item>
        <el-form-item label="编码" prop="code"><AppInput v-model="form.code" placeholder="如 sales-dept" /></el-form-item>
        <el-form-item label="说明"><AppInput v-model="form.description" /></el-form-item>
      </el-form>
    </FormDialog>

    <el-dialog v-model="memberDialog" :title="`成员管理 → ${current?.name || ''}`" width="640px">
      <div class="member-add-row">
        <el-select v-model="addUserIds" multiple filterable placeholder="选择用户加入本空间（可多选）" style="flex:1">
          <el-option v-for="u in candidates" :key="u.id" :value="u.id"
            :label="`${u.nickname || u.username}（${u.username}）`" />
        </el-select>
        <el-button type="primary" :disabled="!addUserIds.length" @click="addMembers">加入</el-button>
      </div>
      <DataTable :data="members" :columns="memberColumns" :max-height="360" :actions-width="90" row-key="userId">
        <template #actions="{ row }">
          <TableAction type="danger" @click="removeMember(row)">移除</TableAction>
        </template>
      </DataTable>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listWorkspaces, createWorkspace, updateWorkspace, deleteWorkspace,
  listWorkspaceMembers, addWorkspaceMembers, removeWorkspaceMember, listUsersAndRoles
} from '@/api'
import { confirmDelete } from '@/utils/confirm'
import AdminCard from '@/components/common/AdminCard.vue'
import FormDialog from '@/components/common/FormDialog.vue'
import { AppButton, AppInput, DataTable, TableAction } from '@/components/base'

const list = ref([])
const users = ref([])
const dialog = ref(false)
const saving = ref(false)
const formRef = ref(null)
const memberDialog = ref(false)
const current = ref(null)
const members = ref([])
const addUserIds = ref([])

const columns = [
  { prop: 'id', label: '编号', width: 64, align: 'center' },
  { prop: 'name', label: '名称', minWidth: 140 },
  { prop: 'code', label: '编码', minWidth: 110 },
  { prop: 'description', label: '说明', minWidth: 180, showOverflowTooltip: true }
]

const memberColumns = [
  { prop: 'userId', label: '用户编号', width: 80, align: 'center' },
  { prop: 'username', label: '用户名', minWidth: 110 },
  { prop: 'nickname', label: '昵称', minWidth: 110 },
  { prop: 'department', label: '部门', minWidth: 100 }
]

const emptyForm = () => ({ id: null, name: '', code: '', description: '' })
const form = ref(emptyForm())

const rules = {
  name: [{ required: true, message: '请输入名称', trigger: 'blur' }],
  code: [
    { required: true, message: '请输入编码', trigger: 'blur' },
    { pattern: /^[a-zA-Z0-9_-]{2,64}$/, message: '编码仅允许字母/数字/中划线/下划线', trigger: 'blur' }
  ]
}

const candidates = computed(() => {
  const memberIds = new Set(members.value.map((m) => m.userId))
  return users.value.filter((u) => !memberIds.has(u.id))
})

async function load() {
  const [ws, ur] = await Promise.all([listWorkspaces(), listUsersAndRoles()])
  list.value = ws
  users.value = ur.users || []
}

onMounted(load)

function openDialog(row) {
  form.value = row ? { ...emptyForm(), ...row } : emptyForm()
  dialog.value = true
}

async function save() {
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    const { id, ...body } = form.value
    if (id) await updateWorkspace(id, body)
    else await createWorkspace(body)
    ElMessage.success('保存成功')
    dialog.value = false
    await load()
  } finally { saving.value = false }
}

async function remove(row) {
  const ok = await confirmDelete(
    `确认删除工作空间「${row.name}」？成员与数据源的归属将被清空（数据源回退为全空间共享）。`
  )
  if (!ok) return
  await deleteWorkspace(row.id)
  ElMessage.success('已删除')
  await load()
}

async function openMembers(row) {
  current.value = row
  addUserIds.value = []
  memberDialog.value = true
  await loadMembers()
}

async function loadMembers() {
  const data = await listWorkspaceMembers(current.value.id, { page: 1, size: 100 })
  members.value = data.records || []
}

async function addMembers() {
  const added = await addWorkspaceMembers(current.value.id, addUserIds.value)
  ElMessage.success(`已加入 ${added} 名成员`)
  addUserIds.value = []
  await loadMembers()
  await load()
}

async function removeMember(row) {
  await ElMessageBox.confirm(
    `确认将「${row.nickname || row.username}」移出本空间？`,
    '提示', { type: 'warning' })
  await removeWorkspaceMember(current.value.id, row.userId)
  ElMessage.success('已移除')
  await loadMembers()
  await load()
}
</script>

<style scoped>
.member-add-row { display: flex; gap: 8px; margin-bottom: 12px; }
</style>
