import axios from 'axios'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/store/user'
import { useMenuStore } from '@/store/menu'

const http = axios.create({
  baseURL: '/api/v1',
  timeout: 60000
})

// 请求拦截：自动注入 token
http.interceptors.request.use((config) => {
  const userStore = useUserStore()
  if (userStore.token) {
    config.headers.Authorization = 'Bearer ' + userStore.token
  }
  return config
})

function clearAuth() {
  useUserStore().clear()
  useMenuStore().clear()
}

// 响应拦截：统一解包 R{code,message,data}；401 跳登录
http.interceptors.response.use(
  (resp) => {
    const body = resp.data
    if (body && typeof body === 'object' && 'code' in body) {
      if (body.code === 0) {
        return body.data
      }
      if (body.code === 401) {
        clearAuth()
        if (window.location.pathname !== '/login') {
          window.location.href = '/login'
        }
        return Promise.reject(new Error(body.message || '登录已过期'))
      }
      ElMessage.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message || 'biz error'))
    }
    return body
  },
  (err) => {
    const status = err.response && err.response.status
    const respBody = err.response && err.response.data
    if (status === 401) {
      clearAuth()
      ElMessage.error((respBody && respBody.message) || '登录已过期，请重新登录')
      if (window.location.pathname !== '/login') {
        window.location.href = '/login'
      }
    } else if (respBody && respBody.message) {
      ElMessage.error(respBody.message)
    }
    return Promise.reject(err)
  }
)

export default http
