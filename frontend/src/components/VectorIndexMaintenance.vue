<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { request } from '@/api/http'
import { reportAsyncActionError } from '@/utils/asyncAction'
const status = ref<{ available: boolean; totalNotes: number; sampledNotes: number; sampledIndexed: number; sampledMissingOrStale: number; tasks: { status: string; task_count: number }[] } | null>(null)
const busy = ref(false), queued = ref(0), error = ref('')
async function refresh() { try { status.value = await request({ url: '/admin/ai/index', method: 'get' }) } catch { error.value = '读取索引状态失败' } }
async function rebuild() {
  if (busy.value) return
  busy.value = true; queued.value = 0; error.value = ''
  try {
    let afterId = 0, more = true
    while (more) {
      const result = await request<{ queued: number; nextCursor: number; hasMore: boolean }>({ url: '/admin/ai/index/rebuild', method: 'post', params: { afterId } })
      queued.value += result.queued; more = result.hasMore; afterId = result.nextCursor
      if (more) await new Promise(resolve => setTimeout(resolve, 2100))
    }
    await refresh()
  } catch (problem) { reportAsyncActionError(problem, '重建未完成'); error.value = '未完成的笔记可再次提交重建，任务会合并。' }
  finally { busy.value = false }
}
onMounted(refresh)
</script>
<template>
  <section class="maintenance" aria-label="语义索引维护"><h3>存量笔记索引</h3>
    <p>首次启用、切换模型或恢复备份后，请重建存量索引。任务在后台执行。</p>
    <p v-if="status">当前 {{ status.totalNotes }} 篇有效笔记 · {{ status.available ? 'Embedding 已启用' : '请先启用 Embedding' }}</p>
    <p v-if="status">抽查 {{ status.sampledNotes }} 篇：{{ status.sampledIndexed }} 篇索引有效，{{ status.sampledMissingOrStale }} 篇缺失或过时。下方显示当前模型的重建任务数。</p>
    <button type="button" :disabled="busy" @click="rebuild">{{ busy ? `已提交 ${queued} 篇…` : '重建全部笔记索引' }}</button>
    <button type="button" @click="refresh">刷新状态</button>
    <p v-if="queued && !busy" role="status">本次已提交 {{ queued }} 篇，处理结果见下方。</p>
    <ul v-if="status"><li v-for="task in status.tasks" :key="task.status">{{ task.status }}：{{ task.task_count }}</li></ul>
    <p v-if="error" role="status">{{ error }}</p>
  </section>
</template>
<style scoped>.maintenance { margin-top: 24px; padding: 20px; border: 1px solid var(--border-color, #ddd); border-radius: 8px; font-size: 13px; line-height: 1.7; } h3 { margin-top: 0; font-size: 14px; } button { margin-right: 12px; padding: 7px 12px; color: inherit; background: transparent; border: 1px solid var(--border-color, #ccc); border-radius: 6px; cursor: pointer; } button:disabled { opacity: .5; }</style>
