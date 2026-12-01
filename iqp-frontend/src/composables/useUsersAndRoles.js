import { ref } from 'vue'
import { listUsersAndRoles } from '@/api'

// 用户/角色列表全局共享单例（权限绑定、MCP Key、工作空间成员共用一份）
const users = ref([])
const roles = ref([])
let pending = null

export function useUsersAndRoles() {
  // 强制刷新（成员归属变更后调用）
  async function refresh() {
    pending = (async () => {
      const ur = (await listUsersAndRoles()) || {}
      users.value = ur.users || []
      roles.value = ur.roles || []
    })().finally(() => { pending = null })
    return pending
  }

  async function ensureLoaded() {
    if (users.value.length || pending) return pending
    return refresh()
  }

  function userLabel(id) {
    const u = users.value.find((x) => x.id === id)
    return u ? (u.nickname || u.username) : `#${id}`
  }

  function roleName(id) {
    const r = roles.value.find((x) => x.id === id)
    return r ? r.roleName : `#${id}`
  }

  return { users, roles, refresh, ensureLoaded, userLabel, roleName }
}