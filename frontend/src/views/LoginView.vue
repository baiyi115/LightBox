<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index'
import { isAxiosError } from 'axios'
import { useAuthStore } from '@/stores/auth'
import { register as registerApi } from '@/api/auth'
import { isHandledError } from '@/utils/handledError'

const router = useRouter()
const route = useRoute()
const authStore = useAuthStore()

const mode = ref<'login' | 'register'>('login')
const loading = ref(false)
const passwordVisible = ref(false)

const form = reactive({
  username: '',
  password: '',
  email: '',
})

function switchMode(next: 'login' | 'register') {
  mode.value = next
}

async function submit() {
  if (!form.username || !form.password) {
    ElMessage.warning('请输入用户名和密码')
    return
  }
  if (mode.value === 'register' && !form.email) {
    ElMessage.warning('请输入邮箱')
    return
  }

  loading.value = true
  try {
    if (mode.value === 'register') {
      await registerApi({
        username: form.username,
        password: form.password,
        email: form.email,
      })
      ElMessage.success('注册成功，请登录')
      mode.value = 'login'
    } else {
      await authStore.login(form.username, form.password)
      ElMessage.success('登录成功')
      const redirect = typeof route.query.redirect === 'string' && route.query.redirect.startsWith('/')
        ? route.query.redirect
        : '/'
      await router.replace(redirect)
    }
  } catch (err: unknown) {
    // http interceptor already shows business/network errors
    if (isHandledError(err)) {
      return
    }
    const message = isAxiosError(err)
      ? (err.response?.data as { message?: string } | undefined)?.message || err.message
      : err instanceof Error
        ? err.message
        : '操作失败'
    ElMessage.error(message || '操作失败')
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <div class="login-card">
      <div class="login-brand">
        <img class="login-brand__logo" src="/favicon.svg" width="48" height="48" alt="LightBox" />
        <h1>拾光 LightBox</h1>
        <p>个人 Markdown 知识库</p>
      </div>

      <div class="login-tabs">
        <button type="button" :class="{ active: mode === 'login' }" @click="switchMode('login')">登录</button>
        <button type="button" :class="{ active: mode === 'register' }" @click="switchMode('register')">注册</button>
      </div>

      <form class="login-form" @submit.prevent="submit">
        <label>
          <span>用户名</span>
          <input v-model="form.username" name="username" placeholder="输入用户名" autocomplete="username" />
        </label>
        <label>
          <span>密码</span>
          <div class="password-field">
            <input
              v-model="form.password"
              name="password"
              :type="passwordVisible ? 'text' : 'password'"
              placeholder="输入密码"
              :autocomplete="mode === 'login' ? 'current-password' : 'new-password'"
            />
            <button type="button" :aria-label="passwordVisible ? '隐藏密码' : '显示密码'" @click="passwordVisible = !passwordVisible">
              {{ passwordVisible ? '隐藏' : '显示' }}
            </button>
          </div>
        </label>
        <label v-if="mode === 'register'">
          <span>邮箱</span>
          <input
            v-model="form.email"
            name="email"
            type="email"
            placeholder="输入邮箱"
            autocomplete="email"
          />
        </label>
        <button class="submit-btn" type="submit" :disabled="loading">
          {{ loading ? '处理中…' : mode === 'login' ? '登录' : '注册' }}
        </button>
      </form>
      <router-link class="demo-link" to="/demo">无需注册，试用演示</router-link>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  padding: 24px;
  background: var(--lb-app-bg);
}

.login-card {
  width: 360px;
  padding: 40px 32px;
  border: 1px solid var(--lb-border);
  background: var(--lb-surface);
  border-radius: var(--lb-radius-lg);
  box-shadow: var(--lb-shadow-soft);
}

.login-brand {
  text-align: center;
  margin-bottom: 28px;
}

.login-brand__logo {
  display: block;
  width: 48px;
  height: 48px;
  margin: 0 auto 12px;
  border-radius: var(--lb-radius-lg);
  box-shadow: 0 6px 16px rgba(47, 111, 237, 0.18);
}

.login-brand h1 {
  font-size: 22px;
  font-weight: 700;
  color: var(--lb-text-strong);
}

.login-brand p {
  margin-top: 6px;
  font-size: 13px;
  color: var(--lb-text-muted);
}

.login-tabs {
  display: flex;
  margin-bottom: 20px;
  border-bottom: 1px solid var(--lb-border);
}

.login-tabs button {
  flex: 1;
  padding: 10px;
  background: none;
  border: none;
  font-size: 14px;
  color: var(--lb-text-muted);
  cursor: pointer;
  border-bottom: 2px solid transparent;
}

.login-tabs button.active {
  color: var(--lb-text-strong);
  font-weight: 600;
  border-bottom-color: var(--lb-text-strong);
}

.demo-link {
  display: block;
  margin-top: 18px;
  text-align: center;
  color: var(--lb-accent);
  text-decoration: none;
  font-size: 13px;
}

.login-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.login-form label {
  display: grid;
  gap: 6px;
}

.login-form label > span {
  color: var(--lb-text);
  font-size: 12px;
  font-weight: 650;
}

.login-form input {
  width: 100%;
  min-height: 42px;
  padding: 10px 12px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-sm);
  font-size: 14px;
  outline: none;
  transition: border-color var(--lb-motion-fast), box-shadow var(--lb-motion-fast);
}

.password-field {
  position: relative;
}

.password-field input {
  padding-right: 56px;
}

.password-field button {
  position: absolute;
  top: 5px;
  right: 5px;
  bottom: 5px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  padding: 0 8px;
  color: var(--lb-text-muted);
  font-size: 11px;
  cursor: pointer;
}

.password-field button:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.login-form input:focus,
.login-form input:focus-visible {
  outline: 0;
  border-color: var(--lb-border-focus);
  box-shadow: 0 0 0 3px var(--lb-accent-ring);
}

.submit-btn {
  margin-top: 8px;
  padding: 10px;
  background: var(--lb-inverse-bg);
  color: var(--lb-inverse-text);
  border: none;
  border-radius: var(--lb-radius-sm);
  font-size: 14px;
  cursor: pointer;
  transition: opacity var(--lb-motion-fast);
}

@media (max-width: 480px) {
  .login-card {
    width: 100%;
    padding: 30px 22px;
  }

  .login-form input {
    font-size: 16px;
  }
}

.submit-btn:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
</style>
