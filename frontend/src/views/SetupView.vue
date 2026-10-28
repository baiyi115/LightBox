<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index'
import { createInitialAdmin } from '@/api/setup'
import { invalidateSetupStatusCache } from '@/router'

const router = useRouter()

const loading = ref(false)
const passwordVisible = ref(false)
const confirmPasswordVisible = ref(false)

const form = reactive({
  username: '',
  email: '',
  password: '',
  confirmPassword: '',
})

async function submit() {
  if (!form.username || !form.email || !form.password || !form.confirmPassword) {
    ElMessage.warning('请填写所有字段')
    return
  }
  if (form.password.length < 12) {
    ElMessage.warning('密码长度至少 12 位')
    return
  }
  if (form.password !== form.confirmPassword) {
    ElMessage.warning('两次输入的密码不一致')
    return
  }

  loading.value = true
  try {
    await createInitialAdmin({
      username: form.username,
      email: form.email,
      password: form.password,
    })
    invalidateSetupStatusCache()
    ElMessage.success('管理员创建成功，请登录')
    await router.replace({ name: 'login' })
  } catch (err: any) {
    ElMessage.error(err?.message ?? '创建失败')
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
        <h1>初始化管理员</h1>
        <p>首次部署，请创建系统管理员账号</p>
      </div>

      <form class="login-form" @submit.prevent="submit">
        <label>
          <span>用户名</span>
          <input v-model="form.username" name="username" placeholder="输入用户名" autocomplete="username" />
        </label>
        <label>
          <span>邮箱</span>
          <input
            v-model="form.email"
            name="email"
            type="email"
            placeholder="输入邮箱"
            autocomplete="email"
          />
        </label>
        <label>
          <span>密码</span>
          <div class="password-field">
            <input
              v-model="form.password"
              name="password"
              :type="passwordVisible ? 'text' : 'password'"
              placeholder="至少 12 位密码"
              autocomplete="new-password"
            />
            <button type="button" :aria-label="passwordVisible ? '隐藏密码' : '显示密码'" @click="passwordVisible = !passwordVisible">
              {{ passwordVisible ? '隐藏' : '显示' }}
            </button>
          </div>
        </label>
        <label>
          <span>确认密码</span>
          <div class="password-field">
            <input
              v-model="form.confirmPassword"
              name="confirmPassword"
              :type="confirmPasswordVisible ? 'text' : 'password'"
              placeholder="再次输入密码"
              autocomplete="new-password"
            />
            <button type="button" :aria-label="confirmPasswordVisible ? '隐藏密码' : '显示密码'" @click="confirmPasswordVisible = !confirmPasswordVisible">
              {{ confirmPasswordVisible ? '隐藏' : '显示' }}
            </button>
          </div>
        </label>
        <button class="submit-btn" type="submit" :disabled="loading">
          {{ loading ? '创建中…' : '创建管理员' }}
        </button>
      </form>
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
