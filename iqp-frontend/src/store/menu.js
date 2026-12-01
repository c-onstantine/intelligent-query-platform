import { defineStore } from 'pinia'
import { getMenus } from '@/api'

function hasPath(menus, path) {
  return (menus || []).some((m) => m.path === path || hasPath(m.children, path))
}

export const useMenuStore = defineStore('menu', {
  state: () => ({
    menus: [],
    loaded: false
  }),
  getters: {
    topMenus: (s) => s.menus,
    firstPath: (s) => s.menus[0]?.path || '/chat'
  },
  actions: {
    async load(force = false) {
      if (this.loaded && !force) return
      this.menus = await getMenus()
      this.loaded = true
    },
    has(path) {
      return hasPath(this.menus, path)
    },
    clear() {
      this.menus = []
      this.loaded = false
    }
  }
})
