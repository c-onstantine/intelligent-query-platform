<template>
  <div class="app-shell">
    <header class="topbar">
      <router-link to="/chat" class="brand">
        <img class="brand-logo" src="/logo.png" alt="智能问数平台" />
        <span class="brand-name">智能问数平台</span>
      </router-link>
      <nav class="topnav">
        <router-link
          v-for="m in menuStore.menus"
          :key="m.id"
          :to="m.path"
          class="topnav-link"
          :class="{ active: activeMenu === m.path }"
        >
          {{ m.name }}
        </router-link>
      </nav>
      <div class="topbar-right">
        <span v-if="userStore.nickname" class="topbar-user">{{ userStore.nickname }}</span>
        <AppButton v-if="userStore.token" link size="default" @click="logout">退出登录</AppButton>
      </div>
    </header>
    <main class="app-main">
      <router-view />
    </main>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/store/user'
import { useMenuStore } from '@/store/menu'
import { AppButton } from '@/components/base'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const menuStore = useMenuStore()

const activeMenu = computed(() => {
  const prefix = '/' + (route.path.split('/')[1] || '')
  return menuStore.menus.some((m) => m.path === prefix) ? prefix : '/chat'
})

function logout() {
  userStore.clear()
  menuStore.clear()
  router.push('/login')
}
</script>
