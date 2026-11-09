<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Eye, EyeOff, Loader2 } from '@lucide/vue'
import { toast } from '@/utils/toast'
import { isAxiosError } from 'axios'
import { useAuthStore } from '@/stores/auth'
import { register as registerApi } from '@/api/auth'
import { isHandledError } from '@/utils/handledError'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'

const router = useRouter()
const route = useRoute()
const authStore = useAuthStore()

const mode = ref<'login' | 'register'>('login')
const loading = ref(false)
const passwordVisible = ref(false)

const tabs = [
  { value: 'login' as const, label: '登录' },
  { value: 'register' as const, label: '注册' },
]

const form = reactive({
  username: '',
  password: '',
  email: '',
})

const errors = reactive({
  username: '',
  password: '',
  email: '',
})

// Errors live next to their field and the first one takes focus, instead of a
// toast that vanishes before the user can read it.
function validate(): boolean {
  errors.username = form.username.trim() ? '' : '请输入用户名'
  errors.password = form.password ? '' : '请输入密码'
  errors.email = mode.value === 'register' && !form.email.trim() ? '请输入邮箱' : ''
  const firstInvalid = (['username', 'password', 'email'] as const).find((field) => errors[field])
  if (!firstInvalid) return true
  document.getElementById(firstInvalid)?.focus()
  return false
}

function switchMode(next: 'login' | 'register') {
  mode.value = next
}

async function submit() {
  if (!validate()) return

  loading.value = true
  try {
    if (mode.value === 'register') {
      await registerApi({
        username: form.username,
        password: form.password,
        email: form.email,
      })
      toast.success('注册成功，请登录')
      mode.value = 'login'
    } else {
      await authStore.login(form.username, form.password)
      toast.success('登录成功')
      const redirect =
        typeof route.query.redirect === 'string' && route.query.redirect.startsWith('/') ? route.query.redirect : '/'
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
    toast.error(message || '操作失败')
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="flex min-h-dvh items-center justify-center bg-app px-6 py-16">
    <div class="w-full max-w-[340px]">
      <div class="mb-9 flex flex-col items-center text-center">
        <img
          class="mb-4 h-11 w-11 rounded-[12px] shadow-[0_8px_20px_rgba(47,111,237,0.18)]"
          src="/favicon.svg"
          width="44"
          height="44"
          alt="LightBox"
        />
        <h1 class="text-[22px] leading-[1.3] font-semibold tracking-[-0.01em] text-text-strong text-balance">
          拾光 LightBox
        </h1>
        <p class="mt-1.5 text-[13px] text-text-muted">个人 Markdown 知识库</p>
      </div>

      <div class="mb-6 flex border-b border-border">
        <button
          v-for="tab in tabs"
          :key="tab.value"
          type="button"
          class="-mb-px flex-1 cursor-pointer appearance-none border-0 border-b-2 bg-transparent px-1 pt-1 pb-2.5 text-[14px] transition-colors duration-150"
          :class="
            mode === tab.value
              ? 'border-text-strong font-medium text-text-strong'
              : 'border-transparent text-text-muted hover:text-text'
          "
          @click="switchMode(tab.value)"
        >
          {{ tab.label }}
        </button>
      </div>

      <form class="flex flex-col gap-4" @submit.prevent="submit">
        <div class="grid gap-1.5">
          <Label for="username" class="text-[12px] font-medium text-text">用户名</Label>
          <Input
            id="username"
            v-model="form.username"
            name="username"
            placeholder="输入用户名…"
            autocomplete="username"
            spellcheck="false"
            :aria-invalid="Boolean(errors.username)"
            aria-describedby="username-error"
            class="h-[42px] rounded-sm border-border bg-surface px-3 text-[14px] shadow-none placeholder:text-text-faint focus-visible:border-border-focus focus-visible:ring-[3px] focus-visible:ring-[var(--lb-accent-ring)] max-sm:text-[16px]"
            :class="{ 'border-destructive': errors.username }"
            @input="errors.username = ''"
          />
          <p v-if="errors.username" id="username-error" class="m-0 text-[12px] text-destructive" role="alert">
            {{ errors.username }}
          </p>
        </div>

        <div class="grid gap-1.5">
          <Label for="password" class="text-[12px] font-medium text-text">密码</Label>
          <div class="relative">
            <Input
              id="password"
              v-model="form.password"
              name="password"
              :type="passwordVisible ? 'text' : 'password'"
              placeholder="输入密码"
              :autocomplete="mode === 'login' ? 'current-password' : 'new-password'"
              :aria-invalid="Boolean(errors.password)"
              aria-describedby="password-error"
              class="h-[42px] rounded-sm border-border bg-surface px-3 pr-11 text-[14px] shadow-none placeholder:text-text-faint focus-visible:border-border-focus focus-visible:ring-[3px] focus-visible:ring-[var(--lb-accent-ring)] max-sm:text-[16px]"
              :class="{ 'border-destructive': errors.password }"
              @input="errors.password = ''"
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
          <p v-if="errors.password" id="password-error" class="m-0 text-[12px] text-destructive" role="alert">
            {{ errors.password }}
          </p>
        </div>

        <div v-if="mode === 'register'" class="grid gap-1.5">
          <Label for="email" class="text-[12px] font-medium text-text">邮箱</Label>
          <Input
            id="email"
            v-model="form.email"
            name="email"
            type="email"
            placeholder="输入邮箱…"
            autocomplete="email"
            spellcheck="false"
            :aria-invalid="Boolean(errors.email)"
            aria-describedby="email-error"
            class="h-[42px] rounded-sm border-border bg-surface px-3 text-[14px] shadow-none placeholder:text-text-faint focus-visible:border-border-focus focus-visible:ring-[3px] focus-visible:ring-[var(--lb-accent-ring)] max-sm:text-[16px]"
            :class="{ 'border-destructive': errors.email }"
            @input="errors.email = ''"
          />
          <p v-if="errors.email" id="email-error" class="m-0 text-[12px] text-destructive" role="alert">
            {{ errors.email }}
          </p>
        </div>

        <Button
          type="submit"
          size="lg"
          :disabled="loading"
          class="mt-2 h-[42px] w-full rounded-sm text-[14px] font-medium shadow-none transition-opacity"
        >
          <Loader2 v-if="loading" class="size-4 animate-spin" />
          {{ loading ? '处理中…' : mode === 'login' ? '登录' : '注册' }}
        </Button>
      </form>

      <div class="mt-6 text-center">
        <router-link
          class="text-[13px] text-accent-brand underline-offset-2 transition-colors duration-150 hover:text-accent-brand-strong hover:underline"
          to="/demo"
        >
          无需注册，试用演示
        </router-link>
      </div>
    </div>
  </div>
</template>
