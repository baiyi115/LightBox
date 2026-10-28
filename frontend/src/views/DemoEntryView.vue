<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index'
import {
  createPublicDemoSession,
  exchangePreviewCode,
  getPublicDemoStatus,
} from '@/api/demo'
import { useRuntimeContextStore } from '@/stores/runtimeContext'
import type { PublicDemoStatus } from '@/types/api'

const router = useRouter()
const route = useRoute()
const runtime = useRuntimeContextStore()

const status = ref<PublicDemoStatus | null>(null)
const loading = ref(true)
const starting = ref(false)
const error = ref<string | null>(null)

onMounted(async () => {
  const previewCode = typeof route.query.code === 'string' ? route.query.code : null
  try {
    status.value = await getPublicDemoStatus()
    if (previewCode) {
      await startPreview(previewCode)
      return
    }
  } catch (err) {
    error.value = err instanceof Error ? err.message : '无法加载演示状态'
  } finally {
    loading.value = false
  }
})

async function startPublic() {
  if (!status.value?.available) {
    ElMessage.warning('演示暂不可用')
    return
  }
  starting.value = true
  try {
    const session = await createPublicDemoSession()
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
    ElMessage.error(err instanceof Error ? err.message : '创建演示会话失败')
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
  <div class="demo-entry">
    <div class="demo-card">
      <p class="eyebrow">LightBox Demo</p>
      <h1>{{ status?.title || '在线演示' }}</h1>
      <p class="notice">{{ status?.notice || '无需注册，进入独立临时工作区体验完整功能。' }}</p>

      <div v-if="loading" class="state">加载中…</div>
      <div v-else-if="error" class="state error">{{ error }}</div>
      <div v-else-if="!status?.available" class="state">演示暂未开放</div>
      <template v-else>
        <ul v-if="status.suggestedPrompts?.length" class="prompts">
          <li v-for="prompt in status.suggestedPrompts" :key="prompt">{{ prompt }}</li>
        </ul>
        <p class="meta">会话时长约 {{ status.sessionTtlMinutes }} 分钟 · 数据隔离 · 结束后自动清理</p>
        <button type="button" class="start-btn" :disabled="starting" @click="startPublic">
          {{ starting ? '准备中…' : '进入演示' }}
        </button>
      </template>

      <router-link class="back-link" to="/login">返回登录</router-link>
    </div>
  </div>
</template>

<style scoped>
.demo-entry {
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: 24px;
  background: var(--lb-app-bg);
}

.demo-card {
  width: min(480px, 100%);
  padding: 32px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  box-shadow: var(--lb-shadow-soft);
}

.eyebrow {
  margin: 0 0 8px;
  color: var(--lb-accent);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.06em;
  text-transform: uppercase;
}

h1 {
  margin: 0 0 12px;
  font-size: 28px;
  color: var(--lb-text-strong);
}

.notice,
.meta,
.state {
  color: var(--lb-text-muted);
  line-height: 1.6;
}

.state {
  margin: 20px 0;
}

.state.error {
  color: var(--lb-danger);
}

.prompts {
  margin: 20px 0;
  padding-left: 18px;
  color: var(--lb-text);
}

.start-btn {
  width: 100%;
  margin-top: 16px;
  height: 44px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: var(--lb-accent);
  color: #fff;
  font-weight: 600;
  cursor: pointer;
}

.start-btn:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.back-link {
  display: inline-block;
  margin-top: 18px;
  color: var(--lb-text-muted);
  text-decoration: none;
}
</style>
