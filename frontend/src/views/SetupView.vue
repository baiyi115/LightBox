<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Eye, EyeOff, Loader2 } from '@lucide/vue'
import { toast } from '@/utils/toast'
import { createInitialAdmin } from '@/api/setup'
import { invalidateSetupStatusCache } from '@/router'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'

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
    toast.warning('请填写所有字段')
    return
  }
  if (form.password.length < 12) {
    toast.warning('密码长度至少 12 位')
    return
  }
  if (form.password !== form.confirmPassword) {
    toast.warning('两次输入的密码不一致')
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
    toast.success('管理员创建成功，请登录')
    await router.replace({ name: 'login' })
  } catch (err: any) {
    toast.error(err?.message ?? '创建失败')
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="flex min-h-screen items-center justify-center bg-app px-6 py-16">
    <div class="w-full max-w-[340px]">
      <div class="mb-9 flex flex-col items-center text-center">
        <img
          class="mb-4 h-11 w-11 rounded-[12px] shadow-[0_8px_20px_rgba(47,111,237,0.18)]"
          src="/favicon.svg"
          width="44"
          height="44"
          alt="LightBox"
        />
        <h1 class="text-[22px] leading-[1.3] font-semibold tracking-[-0.01em] text-text-strong">初始化管理员</h1>
        <p class="mt-1.5 text-[13px] text-text-muted">首次部署，请创建系统管理员账号</p>
      </div>

      <form class="flex flex-col gap-4" @submit.prevent="submit">
        <div class="grid gap-1.5">
          <Label for="username" class="text-[12px] font-medium text-text">用户名</Label>
          <Input
            id="username"
            v-model="form.username"
            name="username"
            placeholder="输入用户名"
            autocomplete="username"
            class="h-[42px] rounded-sm border-border bg-surface px-3 text-[14px] shadow-none placeholder:text-text-faint focus-visible:border-border-focus focus-visible:ring-[3px] focus-visible:ring-[var(--lb-accent-ring)]"
          />
        </div>

        <div class="grid gap-1.5">
          <Label for="email" class="text-[12px] font-medium text-text">邮箱</Label>
          <Input
            id="email"
            v-model="form.email"
            name="email"
            type="email"
            placeholder="输入邮箱"
            autocomplete="email"
            class="h-[42px] rounded-sm border-border bg-surface px-3 text-[14px] shadow-none placeholder:text-text-faint focus-visible:border-border-focus focus-visible:ring-[3px] focus-visible:ring-[var(--lb-accent-ring)]"
          />
        </div>

        <div class="grid gap-1.5">
          <Label for="password" class="text-[12px] font-medium text-text">密码</Label>
          <div class="relative">
            <Input
              id="password"
              v-model="form.password"
              name="password"
              :type="passwordVisible ? 'text' : 'password'"
              placeholder="至少 12 位密码"
              autocomplete="new-password"
              class="h-[42px] rounded-sm border-border bg-surface px-3 pr-11 text-[14px] shadow-none placeholder:text-text-faint focus-visible:border-border-focus focus-visible:ring-[3px] focus-visible:ring-[var(--lb-accent-ring)]"
            />
            <button
              type="button"
              class="absolute top-1/2 right-1 flex h-8 w-8 -translate-y-1/2 cursor-pointer appearance-none items-center justify-center rounded-sm border-0 bg-transparent text-text-muted transition-colors duration-150 hover:bg-surface-hover hover:text-text-strong"
              :aria-label="passwordVisible ? '隐藏密码' : '显示密码'"
              :aria-pressed="passwordVisible"
              @click="passwordVisible = !passwordVisible"
            >
              <component :is="passwordVisible ? EyeOff : Eye" class="size-4" />
            </button>
          </div>
        </div>

        <div class="grid gap-1.5">
          <Label for="confirmPassword" class="text-[12px] font-medium text-text">确认密码</Label>
          <div class="relative">
            <Input
              id="confirmPassword"
              v-model="form.confirmPassword"
              name="confirmPassword"
              :type="confirmPasswordVisible ? 'text' : 'password'"
              placeholder="再次输入密码"
              autocomplete="new-password"
              class="h-[42px] rounded-sm border-border bg-surface px-3 pr-11 text-[14px] shadow-none placeholder:text-text-faint focus-visible:border-border-focus focus-visible:ring-[3px] focus-visible:ring-[var(--lb-accent-ring)]"
            />
            <button
              type="button"
              class="absolute top-1/2 right-1 flex h-8 w-8 -translate-y-1/2 cursor-pointer appearance-none items-center justify-center rounded-sm border-0 bg-transparent text-text-muted transition-colors duration-150 hover:bg-surface-hover hover:text-text-strong"
              :aria-label="confirmPasswordVisible ? '隐藏密码' : '显示密码'"
              :aria-pressed="confirmPasswordVisible"
              @click="confirmPasswordVisible = !confirmPasswordVisible"
            >
              <component :is="confirmPasswordVisible ? EyeOff : Eye" class="size-4" />
            </button>
          </div>
        </div>

        <Button
          type="submit"
          size="lg"
          :disabled="loading"
          class="mt-2 h-[42px] w-full rounded-sm text-[14px] font-medium shadow-none transition-opacity"
        >
          <Loader2 v-if="loading" class="size-4 animate-spin" />
          {{ loading ? '创建中…' : '创建管理员' }}
        </Button>
      </form>
    </div>
  </div>
</template>
