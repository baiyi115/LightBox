<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index'
import { getDemoMetrics, revokeAllDemoSessions } from '@/api/admin'
import type { DemoMetrics } from '@/types/api'

const metrics = ref<DemoMetrics | null>(null)
const loading = ref(true)
const busy = ref(false)

onMounted(async () => {
  await reload()
})

async function reload() {
  loading.value = true
  try {
    metrics.value = await getDemoMetrics()
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '加载指标失败')
  } finally {
    loading.value = false
  }
}

async function revokeAll() {
  busy.value = true
  try {
    const result = await revokeAllDemoSessions()
    ElMessage.success(`已吊销 ${result.revoked} 个会话`)
    await reload()
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '吊销失败')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="page">
    <header class="row between">
      <div>
        <h1>运行指标</h1>
        <p>活跃会话与 AI 配额使用情况。</p>
      </div>
      <div class="actions">
        <button type="button" :disabled="loading || busy" @click="reload">刷新</button>
        <button type="button" class="danger" :disabled="busy" @click="revokeAll">吊销全部会话</button>
      </div>
    </header>

    <div v-if="loading" class="state">加载中…</div>
    <div v-else-if="metrics" class="grid">
      <article class="card">
        <span>演示开关</span>
        <strong>{{ metrics.enabled ? '开启' : '关闭' }}</strong>
      </article>
      <article class="card">
        <span>已发布版本 ID</span>
        <strong>{{ metrics.publishedReleaseId ?? '—' }}</strong>
      </article>
      <article class="card">
        <span>活跃会话</span>
        <strong>{{ metrics.activeSessions }} / {{ metrics.maxActiveSessions }}</strong>
      </article>
      <article class="card">
        <span>公开会话</span>
        <strong>{{ metrics.publicSessions }}</strong>
      </article>
      <article class="card">
        <span>预览会话</span>
        <strong>{{ metrics.previewSessions }}</strong>
      </article>
      <article class="card">
        <span>今日 AI 用量</span>
        <strong>{{ metrics.dailyAiUsed }} / {{ metrics.dailyAiQuota }}</strong>
      </article>
    </div>
  </div>
</template>

<style scoped>
.page {
  max-width: 960px;
}

.row.between {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  align-items: flex-start;
}

header h1 {
  margin: 0 0 8px;
}

header p,
.state {
  color: var(--lb-text-muted);
}

.actions {
  display: flex;
  gap: 8px;
}

button {
  height: 36px;
  padding: 0 12px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface);
  cursor: pointer;
}

button.danger {
  color: var(--lb-danger);
}

.grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
  margin-top: 20px;
}

.card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 18px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
}

.card span {
  color: var(--lb-text-muted);
  font-size: 13px;
}

.card strong {
  font-size: 24px;
  color: var(--lb-text-strong);
}

@media (max-width: 900px) {
  .grid {
    grid-template-columns: 1fr;
  }
}
</style>
