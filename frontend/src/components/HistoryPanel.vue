<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { Clock, Close, Refresh, RefreshLeft } from '@element-plus/icons-vue'
import { getHistory, listHistories, restoreHistory } from '@/api/note'
import { confirmAction } from '@/composables/useConfirm'
import { useWorkspaceStore } from '@/stores/workspace'
import type { NoteRevision } from '@/types/api'

const props = defineProps<{ noteId: number | null }>()
const emit = defineEmits<{ close: []; restored: [] }>()

const workspace = useWorkspaceStore()
const { activeNote } = storeToRefs(workspace)

const loading = ref(false)
const revisions = ref<NoteRevision[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = 20
const selected = ref<NoteRevision | null>(null)
const detailLoading = ref(false)
const loadFailed = ref(false)

const currentVersionNo = computed(() => {
  return Math.max(revisions.value[0]?.versionNo ?? 0, total.value) + 1
})

const currentSummary = computed(() => cleanSummary(activeNote.value?.contentMd || activeNote.value?.contentPlain) || '空白内容')
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize)))

onMounted(() => {
  void load()
})

watch(
  () => props.noteId,
  () => {
    pageNum.value = 1
    selected.value = null
    void load()
  },
)

async function load() {
  if (props.noteId == null) return
  loading.value = true
  loadFailed.value = false
  try {
    const page = await listHistories(props.noteId, pageNum.value, pageSize)
    revisions.value = page.records
    total.value = page.total
    selected.value = null
  } catch {
    loadFailed.value = true
    revisions.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

async function changePage(nextPage: number) {
  const normalizedPage = Math.min(Math.max(nextPage, 1), totalPages.value)
  if (normalizedPage === pageNum.value) return
  pageNum.value = normalizedPage
  await load()
}

async function viewDetail(revision: NoteRevision) {
  if (props.noteId == null) return
  if (selected.value?.id === revision.id && selected.value.contentMd != null) {
    selected.value = null
    return
  }
  selected.value = revision
  detailLoading.value = true
  try {
    selected.value = await getHistory(props.noteId, revision.id)
  } catch {
    if (selected.value?.id === revision.id) {
      selected.value = null
    }
  } finally {
    detailLoading.value = false
  }
}

async function restore(revision: NoteRevision) {
  if (props.noteId == null) return
  const confirmed = await confirmAction({
    title: `确认恢复到版本 ${revision.versionNo}？`,
    message: '恢复后会创建一个新的版本，当前内容不会被删除。',
    confirmText: '确认恢复',
  })
  if (!confirmed) return
  try {
    await restoreHistory(props.noteId, revision.id)
    emit('restored')
  } catch {
    // The HTTP layer already shows the backend error message.
  }
}

function formatTime(value: string) {
  return value ? value.replace('T', ' ').slice(0, 16) : ''
}

function cleanSummary(value?: string | null) {
  const cleaned = cleanText(value)
  return cleaned.length > 80 ? `${cleaned.slice(0, 80)}...` : cleaned
}

function cleanPreview(revision: NoteRevision) {
  return cleanText(revision.contentPlain || revision.contentMd || revision.excerpt) || '空白内容'
}

function cleanText(value?: string | null) {
  if (!value) return ''
  const normalized = value
    .replace(/\r\n/g, '\n')
    .replace(/```[\w-]*\n?([\s\S]*?)```/g, (_, code: string) => summarizeCodeBlock(code))
    .split('\n')
    .filter((line) => !/^\s*\|?(?:\s*:?-{3,}:?\s*\|)+\s*$/.test(line))
    .map(cleanLine)
    .join(' ')
  return normalized
    .replace(/!\[[^\]]*]\([^)]*\)/g, '图片')
    .replace(/\[([^\]]+)]\([^)]*\)/g, '$1')
    .replace(/<[^>]+>/g, ' ')
    .replace(/\|{2,}/g, ' ')
    .replace(/[>#*_`~]/g, ' ')
    .replace(/-{3,}/g, ' ')
    .replace(/[=]{3,}/g, ' ')
    .replace(/[＿_]{3,}/g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
}

function cleanLine(line: string) {
  const trimmed = line.trim()
  if (!trimmed) return ''
  if (!trimmed.includes('|')) return trimmed
  return trimmed
    .replace(/^\|+|\|+$/g, '')
    .split('|')
    .map((cell) => cell.trim())
    .filter(Boolean)
    .join(' ')
}

function summarizeCodeBlock(code: string) {
  const firstLine = code
    .split('\n')
    .map((line) => line.trim())
    .find(Boolean)
  return firstLine ? `代码块 ${firstLine}` : '代码块'
}
</script>

<template>
  <section class="history-panel" aria-label="历史版本">
    <header class="panel-header">
      <div>
        <h2>历史版本</h2>
        <p v-if="total">{{ total }} 个版本</p>
      </div>
      <div class="panel-actions">
        <button type="button" class="text-action" aria-label="刷新历史版本" @click="load">
          <el-icon><Refresh /></el-icon>
          刷新
        </button>
        <button type="button" class="icon-action" aria-label="关闭历史版本" @click="emit('close')">
          <el-icon><Close /></el-icon>
        </button>
      </div>
    </header>

    <div v-loading="loading" class="panel-body lb-scroll">
      <p class="history-hint">连续编辑会合并为一个编辑会话。</p>
      <div v-if="!loading && loadFailed" class="history-empty">
        <p>历史版本加载失败</p>
        <button type="button" @click="load">重试</button>
      </div>

      <div v-else-if="!loading && !activeNote && revisions.length === 0" class="history-empty">
        <p>暂无历史版本</p>
      </div>

      <div v-else class="revision-list">
        <article v-if="activeNote" class="revision-item current-version">
          <div class="revision-card">
            <div class="revision-main">
              <div class="revision-title">
                <span>版本 {{ currentVersionNo }}</span>
                <em class="current-tag">当前版本</em>
                <strong>{{ activeNote.title || '无标题' }}</strong>
              </div>
              <p>{{ currentSummary }}</p>
              <small>
                <el-icon><Clock /></el-icon>
                {{ formatTime(activeNote.updatedAt) }}
              </small>
            </div>
          </div>
        </article>

        <article
          v-for="rev in revisions"
          :key="rev.id"
          class="revision-item"
          :class="{ active: selected?.id === rev.id }"
        >
          <div class="revision-card">
            <div class="revision-main">
              <div class="revision-title">
                <span>版本 {{ rev.versionNo }}</span>
                <strong>{{ rev.title || '无标题' }}</strong>
              </div>
              <p>{{ cleanSummary(rev.excerpt) || '空白内容' }}</p>
              <small>
                <el-icon><Clock /></el-icon>
                {{ formatTime(rev.createdAt) }}
              </small>
            </div>
            <div class="revision-actions">
              <button type="button" @click="viewDetail(rev)">
                {{ selected?.id === rev.id ? '收起' : '预览' }}
              </button>
            </div>
          </div>

          <div v-if="selected?.id === rev.id" v-loading="detailLoading" class="revision-preview">
            <h3>版本 {{ selected.versionNo }} · 内容预览</h3>
            <p class="revision-preview__text">
              {{ selected.contentMd == null ? '正在加载内容...' : cleanPreview(selected) }}
            </p>
            <div class="preview-actions">
              <button type="button" class="restore-action" @click="restore(selected)">
                <el-icon><RefreshLeft /></el-icon>
                恢复到此版本
              </button>
            </div>
          </div>
        </article>
      </div>

      <nav v-if="totalPages > 1" class="history-pager" aria-label="历史版本分页">
        <button type="button" :disabled="pageNum <= 1 || loading" @click="changePage(pageNum - 1)">上一页</button>
        <span>{{ pageNum }} / {{ totalPages }}</span>
        <button type="button" :disabled="pageNum >= totalPages || loading" @click="changePage(pageNum + 1)">下一页</button>
      </nav>
    </div>
  </section>
</template>

<style scoped>
.history-panel {
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  border: 1px solid var(--lb-border-light);
  border-radius: 22px;
  background: var(--lb-floating-panel-bg);
  -webkit-backdrop-filter: var(--lb-floating-panel-blur);
  backdrop-filter: var(--lb-floating-panel-blur);
  box-shadow: var(--lb-floating-panel-shadow-strong);
  overflow: hidden;
  contain: layout;
}

.panel-header {
  height: 64px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 0 20px;
  border-bottom: 1px solid var(--lb-border-light);
}

.panel-header h2,
.panel-header p,
.history-empty p,
.revision-card p,
.revision-preview h3 {
  margin: 0;
}

.panel-header h2 {
  color: var(--lb-text-strong);
  font-size: 16px;
  font-weight: 600;
}

.panel-header p {
  margin-top: 4px;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.panel-actions {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.text-action,
.icon-action {
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
}

.text-action {
  padding: 0 9px;
  font-size: 13px;
}

.icon-action {
  width: 32px;
}

.text-action:hover,
.icon-action:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.panel-body {
  height: calc(100% - 64px);
  overflow-y: auto;
  padding: 20px;
}

.history-hint {
  margin: 0 0 14px;
  color: var(--lb-text-muted);
  font-size: 13px;
  line-height: 1.5;
}

.history-empty {
  display: grid;
  place-items: center;
  gap: 10px;
  min-height: 160px;
  color: var(--lb-text-muted);
  font-size: 13px;
}

.history-empty button,
.revision-actions button {
  min-height: 30px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface-hover);
  color: var(--lb-text);
  padding: 0 10px;
  cursor: pointer;
}

.revision-list {
  display: grid;
  gap: 10px;
}

.revision-item {
  border: 1px solid transparent;
  border-radius: 14px;
  background: transparent;
  overflow: hidden;
  transition:
    background-color 0.16s ease,
    border-color 0.16s ease,
    box-shadow 0.16s ease;
}

.revision-item.active {
  border-color: var(--lb-border-light);
  background: var(--lb-surface-hover);
  box-shadow: none;
}

.revision-item:hover {
  border-color: var(--lb-border-light);
  background: var(--lb-surface-hover);
}

.revision-card {
  position: relative;
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 12px;
  padding: 16px;
}

.revision-main {
  min-width: 0;
}

.revision-title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.revision-title span {
  flex-shrink: 0;
  color: var(--lb-text-strong);
  font-size: 13px;
  font-weight: 600;
}

.current-tag {
  flex-shrink: 0;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--lb-surface-hover);
  color: var(--lb-text-muted);
  font-size: 12px;
  font-style: normal;
}

.revision-title strong {
  overflow: hidden;
  color: var(--lb-text-strong);
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.revision-card p {
  margin-top: 5px;
  color: var(--lb-text-muted);
  display: -webkit-box;
  font-size: 12px;
  line-height: 1.5;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  overflow: hidden;
}

.revision-card small {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-top: 7px;
  color: var(--lb-text-faint);
  font-size: 11px;
}

.revision-actions {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 6px;
}

.history-pager {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  margin-top: 12px;
}

.history-pager button {
  min-height: 30px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-muted);
  padding: 0 9px;
  cursor: pointer;
}

.history-pager button:hover:not(:disabled) {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.history-pager button:disabled {
  opacity: 0.42;
  cursor: not-allowed;
}

.history-pager span {
  min-width: 52px;
  color: var(--lb-text-faint);
  font-size: 12px;
  text-align: center;
}

.revision-preview {
  margin: 0 16px 16px;
  padding: 12px;
  border: 1px solid var(--lb-border-light);
  border-radius: 12px;
  background: var(--lb-surface);
}

.revision-preview h3 {
  margin-bottom: 8px;
  color: var(--lb-text-muted);
  font-size: 13px;
}

.revision-preview__text {
  max-height: 260px;
  margin: 0;
  overflow: auto;
  color: var(--lb-text-strong);
  font-size: 13px;
  line-height: 1.7;
  white-space: normal;
  word-break: break-word;
}

.preview-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}

.restore-action {
  min-height: 32px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
  padding: 0 10px;
  cursor: pointer;
}
</style>
