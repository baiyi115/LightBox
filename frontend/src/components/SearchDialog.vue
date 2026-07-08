<script setup lang="ts">
import { ref, nextTick, watch, computed } from 'vue'
import { ChatDotRound, Close, Search } from '@element-plus/icons-vue'
import { searchNotes, askAi } from '@/api/search'
import type { NoteSearchItem, AiSearchAnswer } from '@/types/api'

const props = withDefaults(defineProps<{ modelValue: boolean; initialMode?: 'search' | 'ai' }>(), {
  initialMode: 'search',
})
const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'open-note', noteId: number): void
}>()

const visible = computed(() => props.modelValue)

const mode = ref<'search' | 'ai'>('search')
const keyword = ref('')
const loading = ref(false)

const searchResults = ref<NoteSearchItem[]>([])
const searched = ref(false)

const aiAnswer = ref<AiSearchAnswer | null>(null)
const aiError = ref('')

const inputRef = ref<HTMLInputElement | null>(null)

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      reset()
      mode.value = props.initialMode
      keyword.value = ''
      nextTick(() => inputRef.value?.focus())
    }
  },
)

function close() {
  emit('update:modelValue', false)
}

function onDialogKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    close()
  }
}

function reset() {
  searchResults.value = []
  searched.value = false
  aiAnswer.value = null
  aiError.value = ''
}

async function run() {
  const q = keyword.value.trim()
  if (!q || loading.value) return
  loading.value = true
  reset()
  try {
    if (mode.value === 'search') {
      const page = await searchNotes({ keyword: q, pageNum: 1, pageSize: 20 })
      searchResults.value = page.records
      searched.value = true
    } else {
      aiAnswer.value = await askAi(q)
    }
  } catch (err: any) {
    if (mode.value === 'ai') {
      aiError.value = err?.message || 'AI 问答失败'
    } else {
      searched.value = true
    }
  } finally {
    loading.value = false
  }
}

function switchMode(next: 'search' | 'ai') {
  mode.value = next
  reset()
}

function openNote(noteId: number) {
  emit('open-note', noteId)
  close()
}

function safeHighlightHtml(value: string) {
  return value
    .split(/(<\/?em>)/gi)
    .map((part) => {
      if (/^<em>$/i.test(part)) return '<em>'
      if (/^<\/em>$/i.test(part)) return '</em>'
      return escapeHtml(part)
    })
    .join('')
}

function escapeHtml(value: string) {
  return value.replace(/[&<>"']/g, (char) => {
    const entities: Record<string, string> = {
      '&': '&amp;',
      '<': '&lt;',
      '>': '&gt;',
      '"': '&quot;',
      "'": '&#39;',
    }
    return entities[char]
  })
}
</script>

<template>
  <Teleport to="body">
    <div v-if="visible" class="mask" @click.self="close" @keydown="onDialogKeydown">
      <section class="dialog" role="dialog" aria-modal="true" aria-label="搜索和 AI 问答">
        <div class="tabs">
          <button type="button" :class="{ active: mode === 'search' }" @click="switchMode('search')">
            <el-icon><Search /></el-icon>
            全文搜索
          </button>
          <button type="button" :class="{ active: mode === 'ai' }" @click="switchMode('ai')">
            <el-icon><ChatDotRound /></el-icon>
            AI 问答
          </button>
          <span class="spacer" />
          <button type="button" class="close" aria-label="关闭搜索" @click="close">
            <el-icon><Close /></el-icon>
          </button>
        </div>

        <div class="search-bar">
          <input
            ref="inputRef"
            v-model="keyword"
            :placeholder="mode === 'search' ? '按标题和正文搜索关键词…' : '用一句话向你的笔记提问…'"
            @keyup.enter="run"
          />
          <button type="button" class="run" :disabled="loading" @click="run">
            {{ loading ? '…' : (mode === 'search' ? '搜索' : '提问') }}
          </button>
        </div>

        <div class="body lb-scroll">
          <template v-if="mode === 'search'">
            <ul v-if="searchResults.length" class="results">
              <li v-for="item in searchResults" :key="item.noteId" @click="openNote(item.noteId)">
                <div class="r-title" v-html="safeHighlightHtml(item.title)" />
                <div class="r-highlight" v-html="safeHighlightHtml(item.highlight)" />
              </li>
            </ul>
            <p v-else-if="searched && !loading" class="empty">没有找到相关笔记</p>
            <p v-else class="hint">搜索你的页面、段落和关键字</p>
          </template>

          <template v-else>
            <div v-if="aiAnswer" class="ai-answer">
              <p class="answer-text">{{ aiAnswer.answer }}</p>
              <div v-if="aiAnswer.references?.length" class="refs">
                <div class="refs-title">引用来源</div>
                <div
                  v-for="ref in aiAnswer.references"
                  :key="ref.index"
                  class="ref-item"
                  @click="openNote(ref.noteId)"
                >
                  <span class="ref-index">[{{ ref.index }}]</span>
                  <span class="ref-note">
                    <span class="ref-note-title">{{ ref.title }}</span>
                    <span class="ref-note-excerpt">{{ ref.excerpt }}</span>
                  </span>
                </div>
              </div>
            </div>
            <p v-else-if="aiError" class="error">{{ aiError }}</p>
            <p v-else class="hint">Ask LightBox</p>
          </template>
        </div>
      </section>
    </div>
  </Teleport>
</template>

<style scoped>
.mask {
  position: fixed;
  inset: 0;
  z-index: var(--lb-z-overlay);
  display: flex;
  justify-content: center;
  align-items: flex-start;
  padding-top: 12vh;
  background: rgba(43, 45, 48, 0.22);
  -webkit-backdrop-filter: blur(4px);
  backdrop-filter: blur(4px);
}
.dialog {
  width: 660px;
  max-width: 92vw;
  max-height: 70vh;
  display: flex;
  flex-direction: column;
  border: 1px solid var(--lb-glass-border);
  border-radius: 18px;
  background: var(--lb-glass-bg);
  -webkit-backdrop-filter: var(--lb-glass-blur);
  backdrop-filter: var(--lb-glass-blur);
  box-shadow: var(--lb-shadow-popover);
  overflow: hidden;
  animation: dialog-in var(--lb-motion-pop);
  contain: layout;
  will-change: opacity, transform;
}
.tabs {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 10px 12px;
  border-bottom: 1px solid var(--lb-border);
}
.tabs button {
  min-height: 32px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: none;
  background: transparent;
  padding: 0 11px;
  border-radius: var(--lb-radius-md);
  font-size: 13px;
  color: var(--lb-text-muted);
  cursor: pointer;
  transition:
    background-color 0.15s ease,
    color 0.15s ease;
}
.tabs button.active {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
  font-weight: 600;
}
.tabs .spacer {
  flex: 1;
}
.tabs .close {
  width: 32px;
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: var(--lb-text-muted);
}
.search-bar {
  display: flex;
  gap: 8px;
  padding: 14px;
}
.search-bar input {
  flex: 1;
  border: 1px solid var(--lb-border);
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.72);
  padding: 10px 12px;
  font-size: 15px;
  outline: none;
}
.search-bar input:focus {
  border-color: var(--lb-border-strong);
}
.search-bar .run {
  border: none;
  background: var(--lb-text-strong);
  color: #fff;
  padding: 0 18px;
  border-radius: 14px;
  cursor: pointer;
  font-size: 14px;
  transition: opacity 0.15s ease;
}
.search-bar .run:disabled {
  opacity: 0.5;
  cursor: default;
}
.body {
  overflow-y: auto;
  padding: 0 14px 16px;
}
.results {
  list-style: none;
  margin: 0;
  padding: 0;
}
.results li {
  padding: 10px 12px;
  border-radius: var(--lb-radius-md);
  cursor: pointer;
}
.results li:hover {
  background: var(--lb-surface-hover);
}
.r-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--lb-text-strong);
  margin-bottom: 2px;
}
.r-highlight {
  font-size: 13px;
  color: var(--lb-text-muted);
  line-height: 1.5;
}
.r-title :deep(em),
.r-highlight :deep(em) {
  background: var(--lb-accent-soft);
  color: var(--lb-accent-strong);
  font-style: normal;
  border-radius: 2px;
}
.hint,
.empty,
.error {
  font-size: 13px;
  color: var(--lb-text-muted);
  padding: 20px 12px;
  text-align: center;
}
.error {
  color: var(--lb-danger);
}
.ai-answer {
  padding: 8px 4px;
}
.answer-text {
  font-size: 15px;
  line-height: 1.7;
  color: var(--lb-text-strong);
  white-space: pre-wrap;
  margin-bottom: 16px;
}
.refs-title {
  font-size: 12px;
  color: var(--lb-text-muted);
  margin-bottom: 8px;
}
.ref-item {
  display: flex;
  gap: 8px;
  padding: 8px 10px;
  border-radius: var(--lb-radius-md);
  cursor: pointer;
}
.ref-item:hover {
  background: var(--lb-surface-hover);
}
.ref-index {
  color: var(--lb-accent);
  font-size: 13px;
  flex-shrink: 0;
}
.ref-note {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.ref-note-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--lb-text-strong);
}
.ref-note-excerpt {
  font-size: 12px;
  color: var(--lb-text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

@keyframes dialog-in {
  from {
    opacity: 0;
    transform: translateY(10px) scale(0.985);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}
</style>
