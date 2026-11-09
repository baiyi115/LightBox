<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { Clock, FileText, Plus, Search, Sparkles, Star, Trash2, X } from '@lucide/vue'
import { searchNotes } from '@/api/search'
import { useEscapeLayer } from '@/composables/useEscapeLayer'
import { useFocusTrap } from '@/composables/useFocusTrap'
import { isComposingKey } from '@/utils/keyboard'
import type { NoteSearchItem, NoteSummary } from '@/types/api'
import { displayNoteTitle } from '@/utils/noteTitle'
import { formatShortTime } from '@/utils/formatTime'

const props = withDefaults(
  defineProps<{
    modelValue: boolean
    recentNotes?: NoteSummary[]
  }>(),
  {
    recentNotes: () => [],
  },
)
const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  /** Second argument is the search keyword, so the editor can jump to the hit. */
  (e: 'open-note', noteId: number, keyword?: string): void
  (e: 'new-note'): void
  (e: 'open-ai'): void
  (e: 'ask-ai', question: string): void
  (e: 'open-trash'): void
}>()

const visible = computed(() => props.modelValue)
const keyword = ref('')
const loading = ref(false)
const searched = ref(false)
const searchError = ref('')
const searchResults = ref<NoteSearchItem[]>([])
const inputRef = ref<HTMLInputElement | null>(null)
const dialogRef = ref<HTMLElement | null>(null)
const highlightedIndex = ref(-1)

let searchTimer: ReturnType<typeof setTimeout> | null = null
let searchController: AbortController | null = null
let searchSequence = 0

const recentNotes = computed(() => props.recentNotes.slice(0, 6))

useFocusTrap(dialogRef, () => props.modelValue)

watch(
  () => props.modelValue,
  (open) => {
    if (!open) {
      if (searchTimer) clearTimeout(searchTimer)
      searchTimer = null
      searchController?.abort()
      searchController = null
      searchSequence += 1
      loading.value = false
      return
    }
    keyword.value = ''
    searched.value = false
    searchError.value = ''
    searchResults.value = []
    highlightedIndex.value = -1
    void nextTick(() => inputRef.value?.focus())
  },
)

watch(keyword, (value) => {
  if (searchTimer) clearTimeout(searchTimer)
  searchController?.abort()
  const query = value.trim()
  if (!query) {
    loading.value = false
    searched.value = false
    searchError.value = ''
    searchResults.value = []
    highlightedIndex.value = -1
    return
  }
  searchTimer = setTimeout(() => void runSearch(query), 200)
})

onBeforeUnmount(() => {
  if (searchTimer) clearTimeout(searchTimer)
  searchController?.abort()
})

// Escape belongs to the topmost overlay: the palette closes itself and leaves
// whatever sits behind it (the agent panel, the mobile drawer) untouched.
useEscapeLayer(
  () => props.modelValue,
  () => close(),
)

function close() {
  emit('update:modelValue', false)
}

function openNote(noteId: number, searchKeyword?: string) {
  emit('open-note', noteId, searchKeyword)
  close()
}

async function runSearch(rawQuery?: string) {
  const query = (rawQuery ?? keyword.value).trim()
  if (!query) return
  if (searchTimer) clearTimeout(searchTimer)
  searchController?.abort()
  searchController = new AbortController()
  const sequence = ++searchSequence
  loading.value = true
  searched.value = false
  searchError.value = ''
  try {
    const page = await searchNotes(
      { keyword: query, pageNum: 1, pageSize: 20, includeTotal: false },
      searchController.signal,
    )
    if (sequence === searchSequence) searchResults.value = page.records
  } catch (error) {
    if ((error as Error)?.name !== 'CanceledError' && (error as Error)?.name !== 'AbortError') {
      searchError.value = '搜索失败，请检查网络后重试。'
    }
  } finally {
    if (sequence === searchSequence) {
      searched.value = true
      loading.value = false
    }
  }
}

function runCommand(name: 'new-note' | 'open-ai' | 'open-trash') {
  if (name === 'new-note') emit('new-note')
  else if (name === 'open-ai') emit('open-ai')
  else emit('open-trash')
  close()
}

// Questions are answered by the agent, which already has hybrid recall over the
// notes; the search box only hands the question over instead of calling a second
// answer pipeline of its own.
function askAgent() {
  const query = keyword.value.trim()
  if (!query) return
  emit('ask-ai', query)
  close()
}

function titleHighlightHtml(title: string) {
  return safeHighlightHtml(title || '')
}

const navigableItems = computed(() => {
  const notes = searchResults.value.map((item) => ({ kind: 'note' as const, id: item.noteId }))
  if (notes.length) return notes
  if (!searched.value && !keyword.value.trim()) {
    const cmds: Array<{ kind: 'command'; id: 'new-note' | 'open-ai' | 'open-trash' }> = [
      { kind: 'command', id: 'new-note' },
      { kind: 'command', id: 'open-ai' },
      { kind: 'command', id: 'open-trash' },
    ]
    const recents = recentNotes.value.map((note) => ({ kind: 'note' as const, id: note.id }))
    return [...cmds, ...recents]
  }
  return []
})

// Combobox state for assistive tech: the palette exposes the result list as a
// listbox and points at the highlighted option instead of leaving the arrow-key
// selection purely visual.
const hasResultList = computed(() => searchResults.value.length > 0)
const activeDescendant = computed(() =>
  hasResultList.value && highlightedIndex.value >= 0 ? `search-option-${highlightedIndex.value}` : undefined,
)

const resultAnnouncement = computed(() => {
  if (loading.value) return '正在搜索'
  if (searchError.value) return '搜索失败'
  if (!searched.value) return ''
  return searchResults.value.length ? `找到 ${searchResults.value.length} 条结果` : '没有找到相关笔记'
})

function onSearchKeydown(event: KeyboardEvent) {
  // Enter commits an IME candidate and the arrows move through the candidate
  // page, so the palette must not claim either key until composition ends.
  if (isComposingKey(event)) return
  if ((event.ctrlKey || event.metaKey) && event.key === 'Enter') {
    event.preventDefault()
    askAgent()
    return
  }
  const items = navigableItems.value
  if (!items.length) {
    if (event.key === 'Enter') void runSearch()
    return
  }
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    highlightedIndex.value = (highlightedIndex.value + 1) % items.length
    return
  }
  if (event.key === 'ArrowUp') {
    event.preventDefault()
    highlightedIndex.value = highlightedIndex.value <= 0 ? items.length - 1 : highlightedIndex.value - 1
    return
  }
  if (event.key === 'Enter') {
    event.preventDefault()
    const idx = highlightedIndex.value >= 0 ? highlightedIndex.value : 0
    const item = items[idx]
    if (!item) return
    if (item.kind === 'note') openNote(item.id, keyword.value)
    else runCommand(item.id)
  }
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
  return value.replace(
    /[&<>"']/g,
    (char) =>
      ({
        '&': '&amp;',
        '<': '&lt;',
        '>': '&gt;',
        '"': '&quot;',
        "'": '&#39;',
      })[char] || char,
  )
}
</script>

<template>
  <Teleport to="body">
    <div v-if="visible" class="search-mask" @click.self="close">
      <section
        ref="dialogRef"
        class="search-dialog"
        role="dialog"
        aria-modal="true"
        aria-label="搜索知识库"
        tabindex="-1"
      >
        <header class="search-dialog__header">
          <Search :size="16" />
          <input
            ref="inputRef"
            v-model="keyword"
            name="search-notes"
            type="search"
            autocomplete="off"
            role="combobox"
            aria-label="搜索笔记"
            aria-autocomplete="list"
            :aria-expanded="hasResultList ? 'true' : 'false'"
            aria-controls="search-result-list"
            :aria-activedescendant="activeDescendant"
            placeholder="搜索页面、段落和关键词…"
            @keydown="onSearchKeydown"
          />
          <kbd>Enter</kbd>
          <button type="button" aria-label="关闭搜索" @click="close">
            <X :size="16" />
          </button>
        </header>

        <div class="search-dialog__body lb-scroll">
          <p class="lb-sr-only" role="status" aria-live="polite">{{ resultAnnouncement }}</p>
          <!-- AI RAG Ask Card / Quick Trigger -->
          <div v-if="keyword.trim()" class="search-ai-container">
            <button type="button" class="ai-trigger-btn" @click="askAgent">
              <Sparkles class="ai-spark-icon" :size="15" />
              <span class="ai-trigger-text">
                向 AI 提问：“<strong>{{ keyword.trim() }}</strong
                >”
              </span>
              <kbd class="ai-trigger-kbd">Ctrl ↵</kbd>
            </button>
          </div>

          <div v-if="loading" class="search-status lb-loading-state">
            <span class="lb-loading-dots" aria-hidden="true"><span /><span /><span /></span>
            <p>正在搜索知识库…</p>
          </div>
          <div v-else-if="searchError" class="search-status lb-error-state" role="status">
            <strong>搜索失败</strong>
            <p>{{ searchError }}</p>
            <button type="button" class="lb-error-state__action lb-error-state__action--ghost" @click="runSearch()">
              重试
            </button>
          </div>
          <div v-else-if="searchResults.length" class="search-groups">
            <section v-if="searchResults.length">
              <div class="command-section__label">页面</div>
              <ul id="search-result-list" class="search-results" role="listbox" aria-label="搜索结果">
                <li v-for="(item, index) in searchResults" :key="item.noteId">
                  <button
                    :id="`search-option-${index}`"
                    type="button"
                    class="search-result"
                    role="option"
                    :aria-selected="highlightedIndex === index ? 'true' : 'false'"
                    :class="{ 'is-active': highlightedIndex === index }"
                    @mouseenter="highlightedIndex = index"
                    @click="openNote(item.noteId, keyword)"
                  >
                    <span class="search-result__mark" aria-hidden="true">
                      <span v-if="item.icon">{{ item.icon }}</span>
                      <FileText v-else :size="15" />
                    </span>
                    <span class="search-result__body">
                      <span class="search-result__title" v-html="titleHighlightHtml(item.title)" />
                      <span v-if="item.path || item.updatedAt" class="search-result__meta">
                        <span v-if="item.path" class="search-result__path">{{ item.path }}</span>
                        <span v-if="item.updatedAt">{{ formatShortTime(item.updatedAt) }}</span>
                      </span>
                      <span class="search-result__excerpt" v-html="safeHighlightHtml(item.highlight)" />
                    </span>
                  </button>
                </li>
              </ul>
            </section>
          </div>
          <div v-else-if="searched" class="search-status lb-empty-state lb-empty-state--compact">
            <strong>没有找到相关笔记</strong>
            <p>换个关键词试试，或直接新建页面。</p>
          </div>
          <div v-else class="command-home">
            <section class="command-section">
              <div class="command-section__label">快速操作</div>
              <button
                id="search-option-0"
                type="button"
                :class="{ 'is-active': highlightedIndex === 0 }"
                @click="runCommand('new-note')"
              >
                <Plus :size="15" /><span>新建页面</span><kbd>Ctrl N</kbd>
              </button>
              <button
                id="search-option-1"
                type="button"
                :class="{ 'is-active': highlightedIndex === 1 }"
                @click="runCommand('open-ai')"
              >
                <Sparkles :size="15" /><span>打开 LightBox AI</span><kbd>Ctrl ⇧ A</kbd>
              </button>
              <button
                id="search-option-2"
                type="button"
                :class="{ 'is-active': highlightedIndex === 2 }"
                @click="runCommand('open-trash')"
              >
                <Trash2 :size="15" /><span>打开回收站</span>
              </button>
            </section>
            <section v-if="recentNotes.length" class="command-section">
              <div class="command-section__label"><Clock :size="15" />最近页面</div>
              <button
                v-for="(note, index) in recentNotes"
                :id="`search-option-${3 + index}`"
                :key="note.id"
                type="button"
                :class="{ 'is-active': highlightedIndex === 3 + index }"
                @click="openNote(note.id)"
              >
                <span class="search-result__mark" aria-hidden="true">
                  <Star v-if="note.pinned" :size="15" fill="currentColor" />
                  <Clock v-else :size="15" />
                </span>
                <span>{{ displayNoteTitle(note.title, '未命名笔记') }}</span>
                <small>{{ formatShortTime(note.updatedAt) }}</small>
              </button>
            </section>
          </div>
        </div>
      </section>
    </div>
  </Teleport>
</template>

<style scoped>
.search-mask {
  position: fixed;
  inset: 0;
  z-index: var(--lb-z-overlay);
  display: flex;
  justify-content: center;
  align-items: flex-start;
  padding-top: 12vh;
  background: var(--lb-backdrop);
}

.search-dialog {
  width: min(640px, calc(100vw - 32px));
  max-height: min(620px, 72vh);
  max-height: min(620px, 72dvh);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--lb-border-strong);
  border-radius: var(--lb-radius-xl);
  background: var(--lb-surface);
  box-shadow: 0 18px 48px rgba(25, 26, 28, 0.18);
}

.search-dialog__header {
  height: 56px;
  display: flex;
  align-items: center;
  gap: var(--lb-space-2);
  padding: 0 var(--lb-space-4);
  border-bottom: 1px solid var(--lb-border);
  color: var(--lb-text-muted);
  transition: border-color var(--lb-motion-fast);
}

/* The field is the dialog's whole purpose and opened focused, so the underline
   carries the focus state instead of a box ring around a borderless input. */
.search-dialog__header:focus-within {
  border-bottom-color: var(--lb-accent);
}

.search-dialog__header input {
  min-width: 0;
  flex: 1;
  border: 0;
  outline: 0;
  background: transparent;
  color: var(--lb-text-strong);
  font: inherit;
  font-size: 15px;
}

/* The dialog has its own close button; the native search clear icon would sit
   next to it and read as a second, competing X. */
.search-dialog__header input::-webkit-search-cancel-button {
  display: none;
}

.search-dialog__header button {
  width: 36px;
  height: 36px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-lg);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
}

.search-dialog__header button:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

kbd {
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface-subtle);
  padding: 2px 6px;
  color: var(--lb-text-muted);
  font: inherit;
  font-size: 12px;
}

.search-dialog__body {
  min-height: 220px;
  overflow: auto;
  padding: 8px;
}

.search-results {
  margin: 0;
  padding: 0;
  list-style: none;
}

.search-groups {
  display: grid;
  gap: 8px;
}

.search-result {
  width: 100%;
  display: grid;
  grid-template-columns: 22px minmax(0, 1fr);
  align-items: flex-start;
  gap: 8px;
  border: 0;
  border-radius: var(--lb-radius-lg);
  background: transparent;
  padding: 8px 10px;
  text-align: left;
  cursor: pointer;
}

.search-result__mark {
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  color: var(--lb-text-faint);
  font-size: 15px;
  line-height: 1;
}

.search-result__body {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.search-results button.is-active,
.command-section > button.is-active {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.search-results button:hover,
.search-results button:focus-visible {
  background: var(--lb-surface-hover);
}

.search-result__title {
  color: var(--lb-text-strong);
  font-size: 13px;
  font-weight: 600;
}

.search-result__meta {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--lb-text-faint);
  font-size: 12px;
}

.search-result__path {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.search-result__excerpt {
  display: -webkit-box;
  overflow: hidden;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 1.55;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

:deep(em) {
  border-radius: var(--lb-radius-sm);
  background: var(--lb-yellow-bg);
  color: inherit;
  font-style: normal;
}

.search-status {
  min-height: 210px;
}

.search-status.lb-empty-state--compact {
  min-height: 160px;
}

.command-home {
  display: grid;
  gap: 12px;
}

.command-section__label {
  min-height: 26px;
  display: flex;
  align-items: center;
  gap: 5px;
  padding: 0 10px;
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.03em;
}

.command-section > button {
  width: 100%;
  min-height: 36px;
  display: grid;
  grid-template-columns: 20px minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px;
  border: 0;
  border-radius: var(--lb-radius-lg);
  background: transparent;
  padding: 0 10px;
  color: var(--lb-text);
  font-size: 13px;
  text-align: left;
  cursor: pointer;
}

.command-section > button:hover,
.command-section > button:focus-visible {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.command-section > button small,
.command-section > button kbd {
  color: var(--lb-text-muted);
  font-size: 12px;
}

/* Ask the agent about this query */
.search-ai-container {
  padding: 8px 10px 12px;
  border-bottom: 1px solid var(--lb-border);
  margin-bottom: 8px;
}

.search-ai-trigger {
  display: flex;
}

.ai-trigger-btn {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface-subtle);
  color: var(--lb-text);
  font-size: 13px;
  cursor: pointer;
  text-align: left;
  transition:
    background-color var(--lb-motion-fast),
    border-color var(--lb-motion-fast);
}

.ai-trigger-btn:hover {
  background: var(--lb-surface-hover);
  border-color: var(--lb-border-strong);
}

.ai-spark-icon {
  color: var(--lb-accent);
  font-size: 16px;
  flex-shrink: 0;
}

.ai-trigger-text {
  flex: 1;
  color: var(--lb-text);
}

.ai-trigger-text strong {
  color: var(--lb-text-strong);
}

.ai-trigger-kbd {
  font-size: 12px;
  padding: 2px 6px;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface);
  border: 1px solid var(--lb-border);
  color: var(--lb-text-muted);
}

@media (max-width: 640px) {
  .search-mask {
    padding-top: 8px;
  }

  .search-dialog {
    width: calc(100vw - 16px);
    max-height: calc(100vh - 16px);
    max-height: calc(100dvh - 16px);
  }

  .search-dialog__header input {
    font-size: 16px;
  }

  kbd {
    display: none;
  }
}

@media (pointer: coarse) {
  .search-result,
  .command-section > button {
    min-height: 48px;
  }
}
</style>
