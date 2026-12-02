<template>
  <div>
    <AdminCard title="角色权限"
      note="预置角色不可删除；ADMIN 恒拥有全部权限无需配置；自定义角色通过勾选菜单授权，菜单同时是该模块接口的调用权限。">
      <template #actions>
        <el-button type="primary" size="small" @click="openCreate">＋ 新建角色</el-button>
      </template>
      <el-table :data="list" border>
        <el-table-column prop="id" label="编号" width="64" align="center" />
        <el-table-column prop="roleName" label="角色名" min-width="130" />
        <el-table-column prop="roleCode" label="角色编码" min-width="150" />
        <el-table-column label="类型" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="row.preset ? 'primary' : 'info'" size="small">{{ row.preset ? '预置' : '自定义' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="userCount" label="用户数" width="90" align="center" />
        <el-table-column label="操作" min-width="180" align="center">
          <template #default="{ row }">
            <div class="table-actions">
              <el-button link type="primary" size="small" @click="openMenus(row)"
                :disabled="row.roleCode === 'ADMIN'">配置菜单</el-button>
              <el-button link type="primary" size="small" @click="openRename(row)"
                :disabled="row.roleCode === 'ADMIN'">改名</el-button>
              <el-button link type="danger" size="small" @click="remove(row)"
                :disabled="row.preset">删除</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </AdminCard>

    <el-dialog v-model="menuDialog" :title="`配置菜单 → ${current?.roleName || ''}`" width="420px">
      <el-tree ref="treeRef" :data="menuTree" node-key="id" show-checkbox default-expand-all
        :props="{ label: 'name', children: 'children' }" />
      <template #footer>
        <el-button @click="menuDialog = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveMenus">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listRoles, createRole, updateRole, deleteRole,
  getRoleMenus, updateRoleMenus, getRoleMenuTree
} from '@/api'
import AdminCard from '@/components/common/AdminCard.vue'

const list = ref([])
const menuTree = ref([])
const menuDialog = ref(false)
const saving = ref(false)
const current = ref(null)
const treeRef = ref(null)

async function load() {
  list.value = await listRoles()
}

onMounted(load)

async function openMenus(row) {
  current.value = row
  if (!menuTree.value.length) {
    menuTree.value = await getRoleMenuTree()
  }
  const checked = await getRoleMenus(row.id)
  menuDialog.value = true
  requestAnimationFrame(() => {
    const leafIds = collectLeafIds(menuTree.value)
    treeRef.value.setCheckedKeys((checked || []).filter((id) => leafIds.has(id)))
  })
}

function collectLeafIds(nodes) {
  const ids = new Set()
  const walk = (arr) => (arr || []).forEach((n) => {
    if (n.children?.length) walk(n.children)
    else ids.add(n.id)
  })
  walk(nodes)
  return ids
}

async function saveMenus() {
  saving.value = true
  try {
    const checked = treeRef.value.getCheckedKeys()
    const half = treeRef.value.getHalfCheckedKeys()
    await updateRoleMenus(current.value.id, [...checked, ...half])
    ElMessage.success('菜单权限已更新')
    menuDialog.value = false
  } finally { saving.value = false }
}

async function openCreate() {
  const { value } = await ElMessageBox.prompt('输入角色名：', '新建角色', {
    inputPattern: /^.{1,64}$/, inputErrorMessage: '角色名不能为空且最长 64 字符'
  })
  await createRole({ roleName: value })
  ElMessage.success('角色已创建，请继续配置菜单')
  await load()
}

async function openRename(row) {
  const { value } = await ElMessageBox.prompt(`修改「${row.roleName}」的角色名：`, '角色改名', {
    inputValue: row.roleName,
    inputPattern: /^.{1,64}$/, inputErrorMessage: '角色名不能为空且最长 64 字符'
  })
  await updateRole(row.id, { roleName: value })
  ElMessage.success('已更新')
  await load()
}

async function remove(row) {
  await ElMessageBox.confirm(
    `确认删除角色「${row.roleName}」？已关联用户或被数据权限引用时将被拦截。`,
    '提示', { type: 'warning' })
  await deleteRole(row.id)
  ElMessage.success('已删除')
  await load()
}
</script>
