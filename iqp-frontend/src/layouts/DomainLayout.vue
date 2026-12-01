<template>
  <div class="domain-layout">
    <aside class="domain-side">
      <div class="domain-side-title">
        <el-icon v-if="domain?.icon"><component :is="domain.icon" /></el-icon>
        <span>{{ domain?.name }}</span>
      </div>
      <el-menu :default-active="route.path" class="domain-menu" @select="onSelect">
        <template v-for="group in menuTree" :key="group.id">
          <el-sub-menu v-if="group.children?.length" :index="String(group.id)">
            <template #title>{{ group.name }}</template>
            <el-menu-item v-for="item in group.children" :key="item.id" :index="item.path">
              <el-icon v-if="item.icon"><component :is="item.icon" /></el-icon>
              <span>{{ item.name }}</span>
            </el-menu-item>
          </el-sub-menu>
          <el-menu-item v-else :index="group.path">
            <el-icon v-if="group.icon"><component :is="group.icon" /></el-icon>
            <span>{{ group.name }}</span>
          </el-menu-item>
        </template>
      </el-menu>
    </aside>
    <section class="domain-main">
      <div class="page-scroll domain-scroll">
        <router-view />
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useMenuStore } from '@/store/menu'

const route = useRoute()
const router = useRouter()
const menuStore = useMenuStore()

const domain = computed(() => {
  const prefix = '/' + (route.path.split('/')[1] || '')
  return menuStore.menus.find((m) => m.path === prefix)
})

const menuTree = computed(() => {
  const base = domain.value?.path || ('/' + (route.path.split('/')[1] || ''))
  const resolve = (nodes) => (nodes || []).map((n) => ({
    ...n,
    path: n.path && !n.path.startsWith('/') ? base + '/' + n.path : n.path,
    children: resolve(n.children)
  }))
  return resolve(domain.value?.children || [])
})

function onSelect(index) {
  if (index && !index.startsWith('/')) {
    const base = domain.value?.path || ('/' + (route.path.split('/')[1] || ''))
    router.push(base + '/' + index)
  } else if (index) {
    router.push(index)
  }
}
</script>
