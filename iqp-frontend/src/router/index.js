import { createRouter, createWebHistory } from 'vue-router'
import { useUserStore } from '@/store/user'
import { useMenuStore } from '@/store/menu'

const routes = [
  { path: '/login', name: 'Login', component: () => import('@/views/auth/Login.vue'), meta: { public: true } },
  {
    path: '/share/:token',
    name: 'Share',
    component: () => import('@/views/share/ShareView.vue'),
    meta: { public: true }
  },
  { path: '/', redirect: '/chat' },
  { path: '/chat', name: 'Chat', component: () => import('@/views/chat/Chat.vue') },
  {
    path: '/data',
    component: () => import('@/layouts/DomainLayout.vue'),
    children: [
      { path: '', redirect: '/data/datasource' },
      { path: 'datasource', component: () => import('@/views/data/DataSourceTab.vue') },
      { path: 'table', component: () => import('@/views/data/TableTab.vue') },
      { path: 'model', component: () => import('@/views/data/SemanticModelTab.vue') },
      { path: 'metric', component: () => import('@/views/data/MetricTab.vue') },
      { path: 'terminology', component: () => import('@/views/data/TerminologyTab.vue') },
      { path: 'sql-example', component: () => import('@/views/data/SqlExampleTab.vue') },
      { path: 'eval', component: () => import('@/views/data/EvalTab.vue') }
    ]
  },
  {
    path: '/system',
    component: () => import('@/layouts/DomainLayout.vue'),
    children: [
      { path: '', redirect: '/system/user' },
      { path: 'user', component: () => import('@/views/system/UserTab.vue') },
      { path: 'role', component: () => import('@/views/system/RoleTab.vue') },
      { path: 'workspace', component: () => import('@/views/system/WorkspaceTab.vue') },
      { path: 'permission', component: () => import('@/views/system/PermissionTab.vue') },
      { path: 'mcp', component: () => import('@/views/system/McpTab.vue') },
      { path: 'config', component: () => import('@/views/system/ConfigTab.vue') }
    ]
  },
  {
    path: '/ops',
    component: () => import('@/layouts/DomainLayout.vue'),
    children: [
      { path: '', redirect: '/ops/dashboard' },
      { path: 'dashboard', component: () => import('@/views/ops/DashboardTab.vue') },
      { path: 'log', component: () => import('@/views/ops/LlmLogTab.vue') }
    ]
  },
  { path: '/admin', name: 'AdminRedirect', component: () => import('@/views/chat/Chat.vue') }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach(async (to) => {
  const user = useUserStore()
  if (to.meta.public) return true
  if (!user.isLoggedIn) return '/login'
  const menuStore = useMenuStore()
  await menuStore.load()
  if (to.path === '/admin' || to.path === '/') {
    return menuStore.firstPath
  }
  if (!menuStore.has(to.path)) {
    return menuStore.has('/chat') ? '/chat' : false
  }
  return true
})

export default router
