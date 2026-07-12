<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index'
import {
  createPreviewCode,
  createTemplateSession,
  listDemoReleases,
  publishDemoRelease,
  rollbackDemoRelease,
} from '@/api/admin'
import { useRuntimeContextStore } from '@/stores/runtimeContext'
import type { DemoPreviewCode, DemoRelease } from '@/types/api'
import { formatTime } from '@/utils/formatTime'

const router = useRouter()
const runtime = useRuntimeContextStore()
const releases = ref<DemoRelease[]>([])
const loading = ref(true)
const busy = ref(false)
const preview = ref<DemoPreviewCode | null>(null)
const previewUrl = ref('')

onMounted(async () => {
  await reload()
})

async function reload() {
  loading.value = true
  try {
    releases.value = await listDemoReleases()
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '加载发布历史失败')
  } finally {
    loading.value = false
  }
}

async function openTemplate() {
  busy.value = true
  try {
    const token = await createTemplateSession()
    runtime.enterTemplate(token.accessToken, { expiresAt: token.expiresAt })
    await router.push({ name: 'admin-template' })
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '打开模板失败')
  } finally {
    busy.value = false
  }
}

async function publish() {
  busy.value = true
  try {
    await publishDemoRelease()
    ElMessage.success('已发布新演示版本')
    await reload()
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '发布失败')
  } finally {
    busy.value = false
  }
}

async function rollback(id: number) {
  busy.value = true
  try {
    await rollbackDemoRelease(id)
    ElMessage.success('已回滚到该版本')
    await reload()
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '回滚失败')
  } finally {
    busy.value = false
  }
}

async function makePreviewCode() {
  busy.value = true
  try {
    preview.value = await createPreviewCode()
    const origin = window.location.origin
    previewUrl.value = `${origin}/demo?code=${encodeURIComponent(preview.value.code)}`
    ElMessage.success('预览码已生成')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '生成失败')
  } finally {
    busy.value = false
  }
}

async function copyPreviewUrl() {
  if (!previewUrl.value) return
  await navigator.clipboard.writeText(previewUrl.value)
  ElMessage.success('预览链接已复制')
}
</script>

<template>
  <div class="page">
    <header>
      <h1>内容与发布</h1>
      <p>编辑演示模板，发布不可变快照，生成管理员预览码。</p>
    </header>

    <section class="actions card">
      <button type="button" class="primary" :disabled="busy" @click="openTemplate">打开模板工作区</button>
      <button type="button" :disabled="busy" @click="publish">发布当前模板</button>
      <button type="button" :disabled="busy" @click="makePreviewCode">生成预览码</button>
    </section>

    <section v-if="preview" class="card">
      <h2>预览码</h2>
      <p class="mono">{{ preview.code }}</p>
      <p>过期：{{ formatTime(preview.expiresAt) }}</p>
      <p class="mono wrap">{{ previewUrl }}</p>
      <button type="button" @click="copyPreviewUrl">复制链接</button>
    </section>

    <section class="card">
      <h2>发布历史</h2>
      <div v-if="loading" class="state">加载中…</div>
      <table v-else-if="releases.length">
        <thead>
          <tr>
            <th>版本</th>
            <th>状态</th>
            <th>校验和</th>
            <th>发布时间</th>
            <th />
          </tr>
        </thead>
        <tbody>
          <tr v-for="item in releases" :key="item.id">
            <td>v{{ item.version }}</td>
            <td>{{ item.status }}</td>
            <td class="mono">{{ item.checksum?.slice(0, 12) }}…</td>
            <td>{{ item.publishedAt ? formatTime(item.publishedAt) : formatTime(item.createdAt) }}</td>
            <td>
              <button
                v-if="item.status !== 'PUBLISHED'"
                type="button"
                :disabled="busy"
                @click="rollback(item.id)"
              >
                回滚发布
              </button>
            </td>
          </tr>
        </tbody>
      </table>
      <div v-else class="state">暂无发布记录</div>
    </section>
  </div>
</template>

<style scoped>
.page {
  max-width: 960px;
}

header h1 {
  margin: 0 0 8px;
}

header p,
.state {
  color: var(--lb-text-muted);
}

.card {
  margin-top: 18px;
  padding: 18px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
}

.actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

button {
  height: 38px;
  padding: 0 14px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface);
  cursor: pointer;
}

button.primary {
  border: 0;
  background: var(--lb-accent);
  color: #fff;
  font-weight: 600;
}

.mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  word-break: break-all;
}

.wrap {
  white-space: pre-wrap;
}

table {
  width: 100%;
  border-collapse: collapse;
}

th,
td {
  padding: 10px 8px;
  border-bottom: 1px solid var(--lb-border);
  text-align: left;
  font-size: 14px;
}
</style>
