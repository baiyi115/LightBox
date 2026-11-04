<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { getVectorIndexStatus, rebuildVectorIndex } from '@/api/admin'
import type { VectorIndexStatus } from '@/types/api'
import { reportAsyncActionError } from '@/utils/asyncAction'

const REBUILD_BATCH_DELAY_MS = 2100

const status = ref<VectorIndexStatus | null>(null)
const busy = ref(false)
const queued = ref(0)
const error = ref('')

async function refresh() {
  try {
    status.value = await getVectorIndexStatus()
    error.value = ''
  } catch {
    error.value = '读取索引状态失败'
  }
}

async function rebuild() {
  if (busy.value) return
  busy.value = true
  queued.value = 0
  error.value = ''
  try {
    let afterId = 0
    let more = true
    while (more) {
      const result = await rebuildVectorIndex(afterId)
      queued.value += result.queued
      more = result.hasMore
      afterId = result.nextCursor
      // Keep the admin request rate below the server's per-minute budget.
      if (more) await new Promise((resolve) => setTimeout(resolve, REBUILD_BATCH_DELAY_MS))
    }
    await refresh()
  } catch (problem) {
    reportAsyncActionError(problem, '重建未完成')
    error.value = '未完成的笔记可再次提交重建，任务会合并。'
  } finally {
    busy.value = false
  }
}

onMounted(refresh)
</script>

<template>
  <section class="vector-maintenance" aria-label="语义索引维护">
    <h3>存量笔记索引</h3>
    <p class="vector-maintenance__hint">首次启用、切换模型或恢复备份后，请重建存量索引。任务在后台执行。</p>

    <p v-if="status" class="vector-maintenance__line">
      当前 {{ status.totalNotes }} 篇有效笔记 ·
      {{ status.available ? 'Embedding 已启用' : '请先启用 Embedding' }}
    </p>
    <p v-if="status" class="vector-maintenance__line">
      抽查 {{ status.sampledNotes }} 篇：{{ status.sampledIndexed }} 篇索引有效，
      {{ status.sampledMissingOrStale }} 篇缺失或过时。下方显示当前模型的重建任务数。
    </p>

    <div class="vector-maintenance__actions">
      <button
        type="button"
        class="vector-maintenance__btn vector-maintenance__btn--primary"
        :disabled="busy"
        @click="rebuild"
      >
        {{ busy ? `已提交 ${queued} 篇…` : '重建全部笔记索引' }}
      </button>
      <button type="button" class="vector-maintenance__btn" @click="refresh">刷新状态</button>
    </div>

    <p v-if="queued && !busy" class="vector-maintenance__line" role="status">
      本次已提交 {{ queued }} 篇，处理结果见下方。
    </p>

    <ul v-if="status?.tasks.length" class="vector-maintenance__tasks">
      <li v-for="task in status.tasks" :key="task.status">
        <span>{{ task.status }}</span>
        <strong>{{ task.task_count }}</strong>
      </li>
    </ul>

    <p v-if="error" class="vector-maintenance__error" role="status">{{ error }}</p>
  </section>
</template>

<style scoped>
.vector-maintenance {
  margin-top: 24px;
  padding: 18px;
  border: 1px solid var(--lb-border-soft);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface-subtle);
  font-size: 13px;
  line-height: 1.7;
}

.vector-maintenance h3 {
  margin: 0 0 6px;
  color: var(--lb-text-strong);
  font-size: 14px;
  font-weight: 650;
}

.vector-maintenance__hint,
.vector-maintenance__line {
  margin: 4px 0;
  color: var(--lb-text-muted);
}

.vector-maintenance__actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
}

.vector-maintenance__btn {
  min-height: 30px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-sm);
  background: transparent;
  padding: 4px 10px;
  color: var(--lb-text-muted);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}

.vector-maintenance__btn:hover:not(:disabled),
.vector-maintenance__btn:focus-visible:not(:disabled) {
  outline: 0;
  border-color: var(--lb-border-strong);
  color: var(--lb-text-strong);
  background: var(--lb-surface-hover);
}

.vector-maintenance__btn--primary {
  border-color: var(--lb-accent);
  color: var(--lb-accent);
}

.vector-maintenance__btn:disabled {
  opacity: 0.5;
  cursor: default;
}

.vector-maintenance__tasks {
  margin: 10px 0 0;
  padding: 0;
  list-style: none;
}

.vector-maintenance__tasks li {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 4px 0;
  border-top: 1px solid var(--lb-border-soft);
  color: var(--lb-text-muted);
}

.vector-maintenance__tasks li:first-child {
  border-top: 0;
}

.vector-maintenance__tasks strong {
  color: var(--lb-text);
  font-weight: 600;
}

.vector-maintenance__error {
  margin: 8px 0 0;
  color: var(--lb-danger);
}
</style>
