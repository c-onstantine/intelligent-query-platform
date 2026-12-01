import { ref } from 'vue'
import { listDataSources } from '@/api'

// 数据源列表全局共享单例：一处刷新，所有页面/Tab 的下拉框同步更新
const dataSources = ref([])
let pending = null

export function useDataSources() {
  // 强制刷新（数据源增删改后调用）
  async function refresh() {
    dataSources.value = (await listDataSources()) || []
  }

  // 首次使用时惰性加载；已有数据或正在加载时不重复请求
  async function ensureLoaded() {
    if (dataSources.value.length || pending) return pending
    pending = refresh().finally(() => { pending = null })
    return pending
  }

  function nameOf(id, fallback) {
    if (!id) return null
    const ds = dataSources.value.find((d) => d.id === id)
    return ds ? ds.name : (fallback ?? `数据源#${id}`)
  }

  return { dataSources, refresh, ensureLoaded, nameOf }
}