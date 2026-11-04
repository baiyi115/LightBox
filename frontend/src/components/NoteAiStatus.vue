<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { getNoteAiStatus, regenerateNoteAi, retryNoteTask, type NoteAiStatus, type NoteTask } from '@/api/note'
import { useRuntimeContextStore } from '@/stores/runtimeContext'
import { formatTime } from '@/utils/formatTime'

const props = defineProps<{
  noteId: number
  version?: number | null
  flushPendingSave?: () => Promise<boolean | undefined>
}>()

const runtime = useRuntimeContextStore()
const POLL_INTERVAL_MS = 5000
const SAVE_DEBOUNCE_MS = 300
const ACTIVE_STATUSES = new Set(['PENDING', 'RUNNING', 'RETRY_WAIT'])

const status = ref<NoteAiStatus | null>(null)
const error = ref('')
const busy = ref(false)
let generation = 0
let pollTimer: ReturnType<typeof setTimeout> | undefined
let debounceTimer: ReturnType<typeof setTimeout> | undefined

const taskNames: Record<string, string> = {
  AI_SUMMARY: '摘要',
  AI_TAGS: '自动标签',
  VECTOR_INDEX: '语义索引',
}

const statusLabels: Record<string, string> = {
  PENDING: '等待处理',
  RUNNING: '生成中',
  RETRY_WAIT: '等待重试',
  DEAD: '失败',
  SUCCEEDED: '已完成',
  SKIPPED: '已跳过',
}

// The endpoint returns recent rows newest-first, so a note that was edited
// after a successful run carries both the old SUCCEEDED task and a fresh
// PENDING one. The panel reports the current state of each kind of task, not
// a run log, so keep only the newest row per type.
const tasks = computed(() => {
  const latest = new Map<string, NoteTask>()
  for (const task of status.value?.tasks ?? []) {
    if (!latest.has(task.taskType)) latest.set(task.taskType, task)
  }
  return [...latest.values()]
})

function hasActiveTasks(list: NoteTask[]) {
  return list.some((task) => ACTIVE_STATUSES.has(task.status))
}

function clearPoll() {
  if (!pollTimer) return
  clearTimeout(pollTimer)
  pollTimer = undefined
}

async function load() {
  const current = ++generation
  const id = props.noteId
  clearPoll()
  try {
    const next = await getNoteAiStatus(id)
    if (current !== generation || props.noteId !== id) return
    status.value = next
    error.value = ''
    if (hasActiveTasks(next.tasks) && !document.hidden) {
      pollTimer = setTimeout(() => void load(), POLL_INTERVAL_MS)
    }
  } catch {
    if (current === generation) {
      error.value = '暂时无法读取生成状态，请稍后刷新。'
    }
  }
}

function scheduleLoad(delay = SAVE_DEBOUNCE_MS) {
  if (debounceTimer) clearTimeout(debounceTimer)
  debounceTimer = setTimeout(() => {
    debounceTimer = undefined
    void load()
  }, delay)
}

async function retry(task?: NoteTask) {
  if (busy.value || runtime.isIsolated) return
  busy.value = true
  try {
    if ((await props.flushPendingSave?.()) === false) return
    if (task) {
      await retryNoteTask(props.noteId, task.id)
    } else {
      await regenerateNoteAi(props.noteId)
    }
    await load()
  } catch {
    error.value = '操作未完成，请检查配置或稍后重试。'
  } finally {
    busy.value = false
  }
}

function onVisibilityChange() {
  if (document.hidden) {
    clearPoll()
    return
  }
  if (hasActiveTasks(tasks.value)) void load()
}

watch(
  () => props.noteId,
  () => {
    status.value = null
    error.value = ''
    scheduleLoad(0)
  },
  { immediate: true },
)

// Version only changes after a save; keep the last summary visible while the
// debounced refresh runs instead of blanking the panel on every autosave.
watch(
  () => props.version,
  () => scheduleLoad(),
)

onMounted(() => document.addEventListener('visibilitychange', onVisibilityChange))
onBeforeUnmount(() => {
  generation += 1
  clearPoll()
  if (debounceTimer) clearTimeout(debounceTimer)
  document.removeEventListener('visibilitychange', onVisibilityChange)
})
</script>

<template>
  <section class="ai-status" aria-label="AI 摘要与任务">
    <header class="ai-status__header">
      <h3>AI 摘要</h3>
      <button type="button" class="ai-status__action" :disabled="busy || runtime.isIsolated" @click="retry()">
        重新生成
      </button>
    </header>

    <p v-if="runtime.isIsolated" class="ai-status__hint">演示与模板工作区使用已有摘要，不生成后台 AI 任务。</p>

    <p v-if="status?.summary" class="ai-status__summary">{{ status.summary }}</p>
    <p v-else class="ai-status__summary ai-status__summary--empty">暂无摘要。启用 AI 后可生成。</p>

    <p v-if="status?.summaryGeneratedAt" class="ai-status__meta">
      {{ formatTime(status.summaryGeneratedAt) }} ·
      {{ status.summaryStale ? '正文已变化，停止编辑片刻后自动更新' : '对应当前正文' }}
    </p>

    <div v-if="error" class="ai-status__error" role="status">
      <span>{{ error }}</span>
      <button type="button" class="ai-status__link" @click="load">刷新</button>
    </div>

    <ul v-if="tasks.length" class="ai-status__tasks" aria-label="各类生成任务的最新状态">
      <li v-for="task in tasks" :key="task.id" class="ai-status__task">
        <div class="ai-status__task-head">
          <span class="ai-status__task-name">{{ taskNames[task.taskType] || '笔记处理' }}</span>
          <span class="ai-status__badge" :class="`ai-status__badge--${task.status.toLowerCase()}`">
            {{ statusLabels[task.status] || task.status }}
          </span>
          <button
            v-if="['DEAD', 'RETRY_WAIT'].includes(task.status)"
            type="button"
            class="ai-status__action"
            :disabled="busy || runtime.isIsolated"
            @click="retry(task)"
          >
            重试
          </button>
        </div>
        <small v-if="task.status === 'SKIPPED'" class="ai-status__note">
          内容未变化或已再次修改、笔记已删除或 AI 未启用时，任务会跳过。
        </small>
        <small v-if="task.status === 'DEAD'" class="ai-status__note">
          处理失败（{{ task.attempts }}/{{ task.maxAttempts }} 次），请检查 AI 配置后重试。
        </small>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.ai-status {
  margin-top: 22px;
  padding: 0;
  font-size: 13px;
}

.ai-status__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.ai-status__header h3 {
  margin: 0;
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.01em;
}

.ai-status__action {
  min-height: 26px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  padding: 2px 7px;
  color: var(--lb-text-muted);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}

.ai-status__action:hover:not(:disabled),
.ai-status__action:focus-visible:not(:disabled) {
  outline: 0;
  color: var(--lb-text-strong);
  background: var(--lb-surface-hover);
}

.ai-status__action:disabled {
  opacity: 0.5;
  cursor: default;
}

.ai-status__hint,
.ai-status__note {
  color: var(--lb-text-faint);
  font-size: 11px;
  line-height: 1.6;
}

.ai-status__summary {
  margin: 10px 0 0;
  color: var(--lb-text);
  line-height: 1.7;
  white-space: pre-wrap;
}

.ai-status__summary--empty {
  color: var(--lb-text-faint);
}

.ai-status__meta {
  margin: 6px 0 0;
  color: var(--lb-text-faint);
  font-size: 11px;
}

.ai-status__error {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
  color: var(--lb-danger);
  font-size: 12px;
}

.ai-status__link {
  border: 0;
  background: transparent;
  padding: 0;
  color: var(--lb-accent);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}

.ai-status__tasks {
  margin: 10px 0 0;
  padding: 0;
  list-style: none;
}

.ai-status__task {
  padding: 8px 0;
  border-top: 1px solid var(--lb-border-soft);
}

.ai-status__task:first-child {
  border-top: 0;
}

.ai-status__task-head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.ai-status__task-name {
  flex: 1;
  min-width: 0;
  color: var(--lb-text);
}

.ai-status__badge {
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface-hover);
  padding: 1px 7px;
  color: var(--lb-text-muted);
  font-size: 11px;
  font-weight: 500;
}

.ai-status__badge--dead {
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
}

.ai-status__badge--running {
  background: var(--lb-accent-soft, var(--lb-surface-hover));
  color: var(--lb-accent-strong, var(--lb-accent));
}

.ai-status__badge--succeeded {
  background: var(--lb-green-bg);
  color: var(--lb-green-text);
}

.ai-status__note {
  display: block;
  margin-top: 4px;
}
</style>
