<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, Loader2, Sparkles } from '@lucide/vue'
import { toast } from '@/utils/toast'
import { isHandledError } from '@/utils/handledError'
import { createPublicDemoSession, exchangePreviewCode, getPublicDemoStatus } from '@/api/demo'
import { useRuntimeContextStore } from '@/stores/runtimeContext'
import { Button } from '@/components/ui/button'
import type { PublicDemoStatus } from '@/types/api'

const router = useRouter()
const route = useRoute()
const runtime = useRuntimeContextStore()

const status = ref<PublicDemoStatus | null>(null)
const loading = ref(true)
const starting = ref(false)
const warmingUp = ref(false)
const error = ref<string | null>(null)
let warmUpTimer: number | null = null

onMounted(async () => {
  const previewCode = typeof route.query.code === 'string' ? route.query.code : null
  try {
    applyStatus(await getPublicDemoStatus())
    if (previewCode) {
      await startPreview(previewCode)
      return
    }
    if (warmingUp.value) watchWarmUp()
  } catch {
    // The request layer already surfaced the transport error.
    error.value = '无法加载演示状态，请稍后重试'
  } finally {
    loading.value = false
  }
})

onUnmounted(stopWatching)

function applyStatus(next: PublicDemoStatus) {
  status.value = next
  warmingUp.value = Boolean(next.warmingUp)
}

function watchWarmUp() {
  if (warmUpTimer != null) return
  warmUpTimer = window.setInterval(async () => {
    try {
      applyStatus(await getPublicDemoStatus())
    } catch {
      // The request layer already surfaced the failure; keep polling.
    }
    if (!warmingUp.value || !status.value?.available) {
      stopWatching()
    }
  }, 4000)
}

function stopWatching() {
  if (warmUpTimer != null) {
    window.clearInterval(warmUpTimer)
    warmUpTimer = null
  }
}

async function startPublic() {
  if (!status.value?.available) {
    toast.warning('演示暂不可用')
    return
  }
  if (warmingUp.value) {
    toast.info('演示环境正在预热，通常需要 1～2 分钟')
    watchWarmUp()
    return
  }
  starting.value = true
  try {
    const session = await createPublicDemoSession()
    stopWatching()
    runtime.enterDemo(session, {
      notice: status.value.notice,
      title: status.value.title,
    })
    const noteId = session.defaultNoteId
    if (noteId != null) {
      await router.replace({ name: 'demo-workspace-note', params: { noteId } })
    } else {
      await router.replace({ name: 'demo-workspace' })
    }
  } catch (err) {
    if (!isHandledError(err)) {
      toast.error(err instanceof Error ? err.message : '创建演示会话失败')
    }
    // An empty pool answers 503; switch to the warming state instead of leaving
    // the visitor on a button that will keep failing.
    try {
      applyStatus(await getPublicDemoStatus())
      if (warmingUp.value) watchWarmUp()
    } catch {
      // Ignore: the original failure is already visible.
    }
  } finally {
    starting.value = false
  }
}

async function startPreview(code: string) {
  starting.value = true
  try {
    const session = await exchangePreviewCode(code)
    runtime.enterDemo(session, {
      notice: '管理员预览会话',
      title: '演示预览',
    })
    const noteId = session.defaultNoteId
    if (noteId != null) {
      await router.replace({ name: 'demo-workspace-note', params: { noteId } })
    } else {
      await router.replace({ name: 'demo-workspace' })
    }
  } catch (err) {
    error.value = err instanceof Error ? err.message : '预览码无效或已过期'
  } finally {
    starting.value = false
  }
}
</script>

<template>
  <div class="flex min-h-screen items-center justify-center bg-app px-6 py-16">
    <div class="w-full max-w-[500px]">
      <div class="mb-10 flex flex-col items-start">
        <span
          class="mb-4 inline-flex items-center gap-1.5 rounded-full bg-accent-brand-soft px-2.5 py-1 text-[11px] font-medium tracking-[0.04em] text-accent-brand uppercase"
        >
          <Sparkles class="size-3" />
          LightBox Demo
        </span>
        <h1 class="text-[30px] leading-[1.2] font-semibold tracking-[-0.02em] text-text-strong">
          {{ status?.title || '在线演示' }}
        </h1>
        <p class="mt-3 text-[14px] leading-[1.7] text-text-muted">
          {{ status?.notice || '无需注册，进入独立临时工作区体验完整功能。' }}
        </p>
      </div>

      <div v-if="loading" class="flex items-center gap-2 text-[13px] text-text-muted">
        <Loader2 class="size-4 animate-spin" />
        加载中…
      </div>

      <div
        v-else-if="error"
        class="rounded-md border border-border bg-danger-soft px-4 py-3 text-[13px] text-destructive"
      >
        {{ error }}
      </div>

      <div
        v-else-if="!status?.available"
        class="rounded-md border border-border bg-surface-subtle px-4 py-3 text-[13px] text-text-muted"
      >
        演示暂未开放
      </div>

      <template v-else>
        <ul v-if="status.suggestedPrompts?.length" class="mb-6 flex list-none flex-col gap-2.5 pl-0">
          <li
            v-for="prompt in status.suggestedPrompts"
            :key="prompt"
            class="flex items-start gap-2.5 text-[14px] leading-[1.6] text-text"
          >
            <span class="mt-[9px] size-1 shrink-0 rounded-full bg-text-faint" />
            {{ prompt }}
          </li>
        </ul>

        <p class="mb-5 text-[12px] text-text-faint">
          会话时长约 {{ status.sessionTtlMinutes }} 分钟 · 数据隔离 · 结束后自动清理
        </p>

        <p
          v-if="warmingUp"
          class="mb-4 rounded-md border border-border-soft bg-surface-subtle px-3.5 py-2.5 text-[13px] leading-[1.6] text-text-muted"
        >
          演示环境正在预热，通常需要 1～2 分钟；页面会自动更新状态，无需刷新。
        </p>

        <Button
          type="button"
          size="lg"
          :disabled="starting || warmingUp"
          class="h-11 w-full rounded-sm text-[14px] font-medium shadow-none"
          @click="startPublic"
        >
          <Loader2 v-if="starting" class="size-4 animate-spin" />
          {{ starting ? '正在进入…' : warmingUp ? '环境预热中…' : '进入演示' }}
        </Button>
      </template>

      <router-link
        class="mt-8 inline-flex items-center gap-1.5 text-[13px] text-text-muted transition-colors duration-150 hover:text-text-strong"
        to="/login"
      >
        <ArrowLeft class="size-3.5" />
        返回登录
      </router-link>
    </div>
  </div>
</template>
