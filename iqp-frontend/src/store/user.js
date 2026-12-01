import { defineStore } from 'pinia'

export const useUserStore = defineStore('user', {
  state: () => ({
    token: localStorage.getItem('iqp_token') || '',
    nickname: localStorage.getItem('iqp_nickname') || '',
    username: localStorage.getItem('iqp_username') || '',
    roles: JSON.parse(localStorage.getItem('iqp_roles') || '[]')
  }),
  getters: {
    isLoggedIn: (s) => !!s.token,
    isAdmin: (s) => s.roles.includes('ADMIN')
  },
  actions: {
    setLogin(payload) {
      this.token = payload.token
      this.nickname = payload.nickname || ''
      this.username = payload.username || ''
      this.roles = payload.roles || []
      localStorage.setItem('iqp_token', this.token)
      localStorage.setItem('iqp_nickname', this.nickname)
      localStorage.setItem('iqp_username', this.username)
      localStorage.setItem('iqp_roles', JSON.stringify(this.roles))
    },
    clear() {
      this.token = ''
      this.nickname = ''
      this.username = ''
      this.roles = []
      localStorage.removeItem('iqp_token')
      localStorage.removeItem('iqp_nickname')
      localStorage.removeItem('iqp_username')
      localStorage.removeItem('iqp_roles')
    }
  }
})
