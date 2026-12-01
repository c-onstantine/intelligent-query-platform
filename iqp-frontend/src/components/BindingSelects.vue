<template>
  <div class="binding-selects">
    <AppSelect
      :model-value="userId"
      :options="userOptions"
      placeholder="绑定用户（优先）"
      filterable
      :disabled="disabled"
      @update:model-value="emit('update:userId', $event)"
    />
    <AppSelect
      :model-value="roleId"
      :options="roleOptions"
      placeholder="或绑定角色"
      filterable
      :disabled="disabled"
      @update:model-value="emit('update:roleId', $event)"
    />
  </div>
</template>

<script setup>
import { computed, onMounted } from 'vue'
import { useUsersAndRoles } from '@/composables/useUsersAndRoles'
import { AppSelect } from '@/components/base'

defineProps({
  userId: { type: Number, default: null },
  roleId: { type: Number, default: null },
  disabled: { type: Boolean, default: false }
})

const emit = defineEmits(['update:userId', 'update:roleId'])
const { users, roles, ensureLoaded } = useUsersAndRoles()

const userOptions = computed(() =>
  users.value.map(u => ({ label: u.nickname || u.username, value: u.id }))
)
const roleOptions = computed(() =>
  roles.value.map(r => ({ label: r.roleName, value: r.id }))
)

onMounted(() => { ensureLoaded() })
</script>

<style scoped>
.binding-selects {
  display: flex;
  gap: 8px;
  width: 100%;
}

.binding-selects .el-select {
  flex: 1;
  min-width: 0;
}
</style>
