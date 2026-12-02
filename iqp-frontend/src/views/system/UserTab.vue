<template>
  <div>
    <AdminCard title="用户管理"
      note="创建用户默认为普通用户（仅智能问数）；其他权限由 ADMIN 在「分配角色」中授权。不能禁用/修改自己。">
      <template #actions>
        <el-button type="primary" size="small" @click="openDialog()">＋ 新建用户</el-button>
      </template>
      <el-table :data="list" border>
        <el-table-column prop="id" label="编号" width="64" align="center" />
        <el-table-column prop="username" label="用户名" min-width="110" />
        <el-table-column prop="nickname" label="昵称" min-width="110" />
        <el-table-column label="角色" min-width="150">
          <template #default="{ row }">
            <el-tag v-for="r in row.roles" :key="r" size="small" class="role-tag">{{ r }}</el-tag>
            <span v-if="!row.roles?.length" class="muted">无</span>
          </template>
        </el-table-column>
        <el-table-column prop="department" label="部门" min-width="100" />
        <el-table-column label="状态" width="80" align="center">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'danger'" size="small">
              {{ row.status === 1 ? '启用' : '禁用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="创建时间" width="170" />
        <el-table-column label="操作" min-width="230" align="center">
          <template #default="{ row }">
            <div class="table-actions">
              <el-button link type="primary" size="small" @click="openRoles(row)">分配角色</el-button>
              <el-button link type="primary" size="small" @click="openDialog(row)">编辑</el-button>
              <el-button link type="warning" size="small" @click="resetPwd(row)">重置密码</el-button>
              <el-button link :type="row.status === 1 ? 'danger' : 'success'" size="small" @click="toggle(row)">
                {{ row.status === 1 ? '禁用' : '启用' }}
              </el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
      <div class="pager">
        <el-pagination background layout="total, prev, pager, next" :total="total"
          :page-size="size" :current-page="page" @current-change="onPage" />
      </div>
    </AdminCard>

    <FormDialog v-model="dialog" :title="form.id ? '编辑用户' : '新建用户'" width="440px" :loading="saving" @confirm="save">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="80px">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" :disabled="!!form.id" placeholder="3-32 位字母/数字/下划线" />
        </el-form-item>
        <el-form-item v-if="!form.id" label="初始密码" prop="password">
          <el-input v-model="form.password" type="password" show-password placeholder="6-64 位" />
        </el-form-item>
        <el-form-item label="昵称" prop="nickname"><el-input v-model="form.nickname" /></el-form-item>
        <el-form-item label="邮箱"><el-input v-model="form.email" /></el-form-item>
        <el-form-item label="部门"><el-input v-model="form.department" /></el-form-item>
      </el-form>
    </FormDialog>

    <FormDialog v-model="rolesDialog" title="分配角色" width="440px" :loading="saving" @confirm="saveRoles">
      <el-checkbox-group v-model="selectedRoleIds">
        <div v-for="r in roles" :key="r.id" class="role-line">
          <el-checkbox :value="r.id" :disabled="r.roleCode === 'ADMIN' && !currentRoles.includes('ADMIN')">
            {{ r.roleName }}（{{ r.roleCode }}）
          </el-checkbox>
        </div>
      </el-checkbox-group>
    </FormDialog>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listUsers, createUser, updateUser, updateUserStatus, resetUserPassword, assignUserRoles,
  listRoles
} from '@/api'
import AdminCard from '@/components/common/AdminCard.vue'
import FormDialog from '@/components/common/FormDialog.vue'

const list = ref([])
const roles = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const dialog = ref(false)
const rolesDialog = ref(false)
const saving = ref(false)
const formRef = ref(null)
const editingUser = ref(null)
const currentRoles = ref([])
const selectedRoleIds = ref([])

const emptyForm = () => ({
  id: null, username: '', password: '', nickname: '', email: '', department: ''
})
const form = ref(emptyForm())

const rules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { pattern: /^[a-zA-Z0-9_]{3,32}$/, message: '3-32 位字母/数字/下划线', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入初始密码', trigger: 'blur' },
    { min: 6, max: 64, message: '密码长度 6-64 位', trigger: 'blur' }
  ],
  nickname: [{ required: true, message: '请输入昵称', trigger: 'blur' }]
}

async function load() {
  const data = await listUsers({ page: page.value, size: size.value })
  list.value = data.records || []
  total.value = data.total || 0
}

onMounted(async () => {
  await load()
  roles.value = await listRoles()
})

function onPage(p) {
  page.value = p
  load()
}

function openDialog(row) {
  form.value = row
    ? { id: row.id, username: row.username, password: '', nickname: row.nickname, email: row.email, department: row.department }
    : emptyForm()
  dialog.value = true
}

async function save() {
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    if (form.value.id) {
      await updateUser(form.value.id, {
        nickname: form.value.nickname, email: form.value.email, department: form.value.department
      })
    } else {
      await createUser(form.value)
    }
    ElMessage.success('保存成功')
    dialog.value = false
    await load()
  } finally { saving.value = false }
}

function openRoles(row) {
  editingUser.value = row
  currentRoles.value = row.roles || []
  selectedRoleIds.value = roles.value
    .filter((r) => currentRoles.value.includes(r.roleCode))
    .map((r) => r.id)
  rolesDialog.value = true
}

async function saveRoles() {
  saving.value = true
  try {
    await assignUserRoles(editingUser.value.id, selectedRoleIds.value)
    ElMessage.success('角色已更新')
    rolesDialog.value = false
    await load()
  } finally { saving.value = false }
}

async function resetPwd(row) {
  const { value } = await ElMessageBox.prompt(`为「${row.nickname || row.username}」设置新密码：`, '重置密码', {
    inputPattern: /^.{6,64}$/, inputErrorMessage: '密码长度 6-64 位', inputType: 'password'
  })
  await resetUserPassword(row.id, value)
  ElMessage.success('密码已重置')
}

async function toggle(row) {
  await ElMessageBox.confirm(
    `确认${row.status === 1 ? '禁用' : '启用'}用户「${row.nickname || row.username}」？`,
    '提示', { type: 'warning' })
  await updateUserStatus(row.id, row.status === 1 ? 0 : 1)
  ElMessage.success('已更新')
  await load()
}
</script>

<style scoped>
.pager { display: flex; justify-content: flex-end; margin-top: 12px; }
.role-tag { margin-right: 4px; }
.role-line { padding: 4px 0; }
</style>
