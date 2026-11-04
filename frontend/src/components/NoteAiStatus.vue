<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { getNoteDetail, getNoteTasks, retryNoteTask, regenerateNoteAi, type NoteTask } from '@/api/note'
import { useRuntimeContextStore } from '@/stores/runtimeContext'
import { formatTime } from '@/utils/formatTime'
const props = defineProps<{ noteId: number; version?: number | null; flushPendingSave?: () => Promise<boolean | undefined> }>()
const runtime = useRuntimeContextStore()
const summary = ref(''), stale = ref(false), generatedAt = ref(''), error = ref('')
const tasks = ref<NoteTask[]>([]), busy = ref(false)
let generation = 0, timer: ReturnType<typeof setTimeout> | undefined
const taskNames: Record<string, string> = { AI_SUMMARY: '摘要', AI_TAGS: '自动标签', VECTOR_INDEX: '语义索引' }
const labels: Record<string, string> = { PENDING: '等待处理', RUNNING: '生成中', RETRY_WAIT: '等待重试', DEAD: '失败', SUCCEEDED: '已完成', SKIPPED: '已跳过' }
async function load() {
  const current = ++generation, id = props.noteId
  if (timer) clearTimeout(timer)
  try {
    const [note, jobs] = await Promise.all([getNoteDetail(id), getNoteTasks(id)])
    if (current !== generation || props.noteId !== id) return
    summary.value = note.summary || ''; stale.value = !!note.summaryStale; generatedAt.value = note.summaryGeneratedAt || ''
    tasks.value = jobs; error.value = ''
    if (jobs.some(task => ['PENDING', 'RUNNING', 'RETRY_WAIT'].includes(task.status))) timer = setTimeout(() => { void load() }, 5000)
  } catch { if (current === generation) error.value = '暂时无法读取生成状态，请稍后刷新。' }
}
async function retry(task?: NoteTask) {
  if (busy.value || runtime.isIsolated) return
  busy.value = true
  try {
    if (await props.flushPendingSave?.() === false) return
    if (task) await retryNoteTask(props.noteId, task.id)
    else await regenerateNoteAi(props.noteId)
    await load()
  } catch { error.value = '操作未完成，请检查配置或稍后重试。' }
  finally { busy.value = false }
}
watch(() => [props.noteId, props.version] as const, () => { summary.value = ''; generatedAt.value = ''; stale.value = false; error.value = ''; tasks.value = []; void load() }, { immediate: true })
onBeforeUnmount(() => { generation++; if (timer) clearTimeout(timer) })
</script>
<template>
  <section class="ai-status" aria-label="AI 摘要与任务">
    <header><h3>AI 摘要</h3><button type="button" :disabled="busy || runtime.isIsolated" @click="retry()">重新生成</button></header>
    <small v-if="runtime.isIsolated">演示与模板工作区使用已有摘要，不生成后台 AI 任务。</small>
    <p v-if="summary" class="summary">{{ summary }}</p><p v-else>暂无摘要。启用 AI 后可生成。</p>
    <small v-if="generatedAt">{{ formatTime(generatedAt) }} · {{ stale ? '正文已变化，停止编辑片刻后自动更新' : '对应当前正文' }}</small>
    <p v-if="error" role="status">{{ error }} <button type="button" @click="load">刷新</button></p>
    <ul v-if="tasks.length" aria-label="最近生成任务"><li v-for="task in tasks.slice(0, 6)" :key="task.id">
      <span>{{ taskNames[task.taskType] || '笔记处理' }} · {{ labels[task.status] || task.status }}</span>
      <button v-if="['DEAD', 'RETRY_WAIT'].includes(task.status)" type="button" :disabled="busy || runtime.isIsolated" @click="retry(task)">重试</button>
      <small v-if="task.status === 'SKIPPED'">内容未变化或已再次修改、笔记已删除或 AI 未启用时，任务会跳过。</small>
      <small v-if="task.status === 'DEAD'">处理失败（{{ task.attempts }}/{{ task.maxAttempts }} 次），请检查 AI 配置后重试。</small>
    </li></ul>
  </section>
</template>
<style scoped>
.ai-status { padding: 20px 0; border-bottom: 1px solid var(--border-color, #ddd); font-size: 13px; }
header { display: flex; align-items: center; justify-content: space-between; gap: 12px; } h3 { margin: 0; font-size: 13px; }
p { line-height: 1.7; white-space: pre-wrap; } small { opacity: .75; line-height: 1.6; }
button { color: inherit; background: transparent; border: 1px solid var(--border-color, #ccc); border-radius: 6px; padding: 4px 8px; cursor: pointer; }
button:disabled { opacity: .5; cursor: default; } ul { list-style: none; padding: 0; } li { display: flex; flex-wrap: wrap; gap: 8px; padding-top: 10px; } li small { width: 100%; }
</style>
