<template>
  <div class="login-page">
    <el-card class="login-card">
      <div class="login-brand">
        <img class="login-logo-img" src="/logo.png" alt="智能问数平台" />
        <h2 class="login-title">智能问数平台</h2>
        <p class="login-sub">用自然语言，直接查询业务数据</p>
      </div>
      <el-form :model="form" @submit.prevent="doLogin">
        <el-form-item>
          <AppInput v-model="form.username" placeholder="用户名" prefix-icon="User" />
        </el-form-item>
        <el-form-item>
          <AppInput v-model="form.password" type="password" placeholder="密码" prefix-icon="Lock" show-password />
        </el-form-item>
        <AppButton type="primary" size="large" native-type="submit" class="login-btn" :loading="loading" @click="doLogin">
          登 录
        </AppButton>
      </el-form>
    </el-card>
  </div>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { login } from '@/api'
import { useUserStore } from '@/store/user'
import { useMenuStore } from '@/store/menu'
import { AppButton, AppInput } from '@/components/base'

const router = useRouter()
const userStore = useUserStore()
const menuStore = useMenuStore()
const form = reactive({ username: 'admin', password: '' })
const loading = ref(false)

async function doLogin() {
  if (!form.username || !form.password) {
    ElMessage.warning('请输入用户名和密码')
    return
  }
  loading.value = true
  try {
    const data = await login(form.username, form.password)
    userStore.setLogin(data)
    menuStore.clear()
    ElMessage.success('登录成功')
    router.push('/chat')
  } catch (e) {
    // 错误提示已由拦截器统一处理
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  min-height: 100vh;
  min-height: 100dvh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--color-slate-mist);
  padding: 16px;
}

.login-card {
  width: 400px;
  max-width: 100%;
  --el-card-padding: 32px;
}

.login-brand {
  text-align: center;
  margin-bottom: 24px;
}

.login-logo-img {
  width: 56px;
  height: 56px;
  border-radius: 14px;
  margin-bottom: 16px;
}

.login-title {
  margin: 0;
  font-size: 24px;
  font-weight: 600;
  color: var(--color-text);
}

.login-sub {
  margin: 8px 0 0;
  font-size: 14px;
  color: var(--color-slate);
}

.login-btn {
  width: 100%;
  margin-top: 8px;
}

@media (max-width: 480px) {
  .login-page {
    padding: 12px;
  }

  .login-card {
    --el-card-padding: 20px;
  }
}
</style>
