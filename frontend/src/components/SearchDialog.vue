<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import {
  Clock,
  Close,
  Cpu,
  Delete,
  Document,
  FolderOpened,
  Loading,
  MagicStick,
  Plus,
  Right,
  Search,
  StarFilled,
} from '@element-plus/icons-vue'
import { askAi, searchNotes } from '@/api/search'
import { useFocusTrap } from '@/composables/useFocusTrap'
import type { AiSearchAnswer, FolderTreeNode, NoteSearchItem, NoteSummary } from '@/types/api'
import { displayNoteTitle } from '@/utils/noteTitle'
import { formatShortTime } from '@/utils/formatTime'
import AgentMarkdown from '@/components/AgentMarkdown.vue'

const props = withDefaults(defineProps<{
  modelValue: boolean
  recentNotes?: NoteSummary[]
  folders?: FolderTreeNode[]
}>(), {
  recentNotes: () => [],
  folders: () => [],
})
const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'open-note', noteId: number): void
  (e: 'open-folder', folderId: number): void
  (e: 'new-note'): void
  (e: 'open-ai'): void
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

const aiLoading = ref(false)
const aiAnswer = ref<AiSearchAnswer | null>(null)
const aiError = ref('')

let searchTimer: ReturnType<typeof setTimeout> | null = null
let searchController: AbortController | null = null
let searchSequence = 0

const recentNotes = computed(() => props.recentNotes.slice(0, 6))
const folderResults = computed(() => {
  const query = keyword.value.trim().toLocaleLowerCase()
  if (!query) return []
  return flattenFolders(props.folders)
    .filter((folder) => folder.path.toLocaleLowerCase().includes(query))
    .slice(0, 8)
})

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
      aiLoading.value = false
      aiAnswer.value = null
      aiError.value = ''
      return
    }
    keyword.value = ''
    searched.value = false
    searchError.value = ''
    searchResults.value = []
    highlightedIndex.value = -1
    aiLoading.value = false
    aiAnswer.value = null
    aiError.value = ''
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
    aiLoading.value = false
    aiAnswer.value = null
    aiError.value = ''
    return
  }
  searchTimer = setTimeout(() => void runSearch(query), 200)
})

onBeforeUnmount(() => {
  if (searchTimer) clearTimeout(searchTimer)
  searchController?.abort()
})

function close() {
  emit('update:modelValue', false)
}

function openNote(noteId: number) {
  emit('open-note', noteId)
  close()
}

function openFolder(folderId: number) {
  emit('open-folder', folderId)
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
    const page = await searchNotes({ keyword: query, pageNum: 1, pageSize: 20 }, searchController.signal)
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

function flattenFolders(nodes: FolderTreeNode[], parentPath = ''): Array<{ id: number; name: string; path: string }> {
  return nodes.flatMap((folder) => {
    const path = parentPath ? `${parentPath} / ${folder.name}` : folder.name
    return [{ id: folder.id, name: folder.name, path }, ...flattenFolders(folder.children || [], path)]
  })
}

function runCommand(name: 'new-note' | 'open-ai' | 'open-trash') {
  if (name === 'new-note') emit('new-note')
  else if (name === 'open-ai') emit('open-ai')
  else emit('open-trash')
  close()
}

async function triggerAiAsk() {
  const query = keyword.value.trim()
  if (!query || aiLoading.value) return
  aiLoading.value = true
  aiError.value = ''
  aiAnswer.value = null
  try {
    const res = await askAi(query)
    aiAnswer.value = res
  } catch (err) {
    aiError.value = err instanceof Error ? err.message : 'AI 知识库检索问答失败，请稍后重试。'
  } finally {
    aiLoading.value = false
  }
}

function continueToAgent() {
  emit('open-ai')
  close()
}

function titleHighlightHtml(title: string) {
  return safeHighlightHtml(title || '')
}

const navigableItems = computed(() => {
  const notes = searchResults.value.map((item) => ({ kind: 'note' as const, id: item.noteId }))
  const folders = folderResults.value.map((folder) => ({ kind: 'folder' as const, id: folder.id }))
  if (notes.length || folders.length) return [...notes, ...folders]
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

function onSearchKeydown(event: KeyboardEvent) {
  if ((event.ctrlKey || event.metaKey) && event.key === 'Enter') {
    event.preventDefault()
    void triggerAiAsk()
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
    if (item.kind === 'note') openNote(item.id)
    else if (item.kind === 'folder') openFolder(item.id)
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
  return value.replace(/[&<>"']/g, (char) => ({
    '&': '&amp;',
    '<': '&lt;',
    '>': '&gt;',
    '"': '&quot;',
    "'": '&#39;',
  })[char] || char)
}
</script>

<template>
  <Teleport to="body">
    <div v-if="visible" class="search-mask" @click.self="close" @keydown.esc.stop.prevent="close">
      <section ref="dialogRef" class="search-dialog" role="dialog" aria-modal="true" aria-label="搜索知识库" tabindex="-1">
        <header class="search-dialog__header">
          <el-icon><Search /></el-icon>
          <input
            ref="inputRef"
            v-model="keyword"
            name="search-notes"
            type="search"
            autocomplete="off"
            aria-label="搜索笔记"
            placeholder="搜索页面、段落和关键词…"
            @keydown="onSearchKeydown"
          />
          <kbd>Enter</kbd>
          <button type="button" aria-label="关闭搜索" @click="close">
            <el-icon><Close /></el-icon>
          </button>
        </header>

        <div class="search-dialog__body lb-scroll">
          <!-- AI RAG Ask Card / Quick Trigger -->
          <div v-if="keyword.trim()" class="search-ai-container">
            <!-- Loading State -->
            <div v-if="aiLoading" class="search-ai-card is-loading">
              <div class="search-ai-card__head">
                <div class="search-ai-title">
                  <el-icon class="is-spinning"><Loading /></el-icon>
                  <span>正在执行向量语义检索与知识库 RAG 总结…</span>
                </div>
              </div>
            </div>

            <!-- AI Answer State -->
            <div v-else-if="aiAnswer" class="search-ai-card">
              <div class="search-ai-card__head">
                <div class="search-ai-title">
                  <el-icon class="ai-spark-icon"><Cpu /></el-icon>
                  <strong>知识库 AI 检索总结</strong>
                </div>
                <button type="button" class="search-ai-clear" @click="aiAnswer = null">收起</button>
              </div>

              <div class="search-ai-card__body">
                <AgentMarkdown
                  :content="aiAnswer.answer"
                  :sources="aiAnswer.references"
                  @open-note="openNote"
                />
              </div>

              <!-- References list -->
              <div v-if="aiAnswer.references?.length" class="search-ai-sources">
                <span class="sources-label">引用知识库笔记:</span>
                <div class="sources-list">
                  <button
                    v-for="source in aiAnswer.references"
                    :key="source.index"
                    type="button"
                    class="source-pill"
                    :title="source.excerpt ? `${source.title}\n${source.excerpt}` : source.title"
                    @click="openNote(source.noteId)"
                  >
                    <span class="source-index">[{{ source.index }}]</span>
                    <span class="source-title">{{ source.title }}</span>
                  </button>
                </div>
              </div>

              <div class="search-ai-card__foot">
                <button type="button" class="continue-agent-btn" @click="continueToAgent">
                  <span>在 AI 助手侧栏中继续讨论</span>
                  <el-icon><Right /></el-icon>
                </button>
              </div>
            </div>

            <!-- Error State -->
            <div v-else-if="aiError" class="search-ai-error">
              <span>{{ aiError }}</span>
              <button type="button" @click="triggerAiAsk">重试</button>
            </div>

            <!-- Trigger Button -->
            <div v-else class="search-ai-trigger">
              <button type="button" class="ai-trigger-btn" @click="triggerAiAsk">
                <el-icon class="ai-spark-icon"><MagicStick /></el-icon>
                <span class="ai-trigger-text">
                  向 AI 提问：“<strong>{{ keyword.trim() }}</strong>”
                </span>
                <kbd class="ai-trigger-kbd">Ctrl ↵</kbd>
              </button>
            </div>
          </div>

          <div v-if="loading" class="search-status lb-loading-state">
            <span class="lb-loading-dots" aria-hidden="true"><span /><span /><span /></span>
            <p>正在搜索知识库…</p>
          </div>
          <div v-else-if="searchError" class="search-status lb-error-state" role="status">
            <strong>搜索失败</strong>
            <p>{{ searchError }}</p>
            <button type="button" class="lb-error-state__action lb-error-state__action--ghost" @click="runSearch()">重试</button>
          </div>
          <div v-else-if="searchResults.length || folderResults.length" class="search-groups">
            <section v-if="searchResults.length">
              <div class="command-section__label">页面</div>
              <ul class="search-results">
                <li v-for="(item, index) in searchResults" :key="item.noteId">
                  <button
                    type="button"
                    class="search-result"
                    :class="{ 'is-active': highlightedIndex === index }"
                    @mouseenter="highlightedIndex = index"
                    @click="openNote(item.noteId)"
                  >
                    <span class="search-result__mark" aria-hidden="true"><el-icon><Document /></el-icon></span>
                    <span class="search-result__body">
                      <span class="search-result__title" v-html="titleHighlightHtml(item.title)" />
                      <span class="search-result__excerpt" v-html="safeHighlightHtml(item.highlight)" />
                    </span>
                  </button>
                </li>
              </ul>
            </section>
            <section v-if="folderResults.length" class="folder-results">
              <div class="command-section__label">文件夹</div>
              <button
                v-for="(folder, folderIndex) in folderResults"
                :key="folder.id"
                type="button"
                :class="{ 'is-active': highlightedIndex === searchResults.length + folderIndex }"
                @mouseenter="highlightedIndex = searchResults.length + folderIndex"
                @click="openFolder(folder.id)"
              >
                <el-icon><FolderOpened /></el-icon>
                <span><strong>{{ folder.name }}</strong><small>{{ folder.path }}</small></span>
              </button>
            </section>
          </div>
          <div v-else-if="searched" class="search-status lb-empty-state lb-empty-state--compact">
            <strong>没有找到相关笔记</strong>
            <p>换个关键词试试，或直接新建页面。</p>
          </div>
          <div v-else class="command-home">
            <section class="command-section">
              <div class="command-section__label">快速操作</div>
              <button type="button" @click="runCommand('new-note')">
                <el-icon><Plus /></el-icon><span>新建页面</span><kbd>Ctrl N</kbd>
              </button>
              <button type="button" @click="runCommand('open-ai')">
                <el-icon><MagicStick /></el-icon><span>打开 LightBox AI</span><kbd>Ctrl ⇧ A</kbd>
              </button>
              <button type="button" @click="runCommand('open-trash')">
                <el-icon><Delete /></el-icon><span>打开回收站</span>
              </button>
            </section>
            <section v-if="recentNotes.length" class="command-section">
              <div class="command-section__label"><el-icon><Clock /></el-icon>最近页面</div>
              <button
                v-for="note in recentNotes"
                :key="note.id"
                type="button"
                @click="openNote(note.id)"
              >
                <span class="search-result__mark" aria-hidden="true">
                  <el-icon v-if="note.pinned"><StarFilled /></el-icon>
                  <el-icon v-else><Clock /></el-icon>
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
  background: rgba(30, 31, 33, 0.28);
}

.search-dialog {
  width: min(680px, calc(100vw - 32px));
  max-height: min(620px, 72vh);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--lb-border-strong);
  border-radius: var(--lb-radius-lg);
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
  font-size: 11px;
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
  padding: 10px 12px;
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
.folder-results > button.is-active,
.command-section > button.is-active {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.search-results button:hover,
.search-results button:focus-visible {
  outline: 0;
  background: var(--lb-surface-hover);
}

.search-result__title {
  color: var(--lb-text-strong);
  font-size: 14px;
  font-weight: 650;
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

.folder-results > button {
  width: 100%;
  min-height: 44px;
  display: grid;
  grid-template-columns: 20px minmax(0, 1fr);
  align-items: center;
  gap: 8px;
  border: 0;
  border-radius: var(--lb-radius-lg);
  background: transparent;
  padding: 6px 12px;
  color: var(--lb-text-muted);
  text-align: left;
  cursor: pointer;
}

.folder-results > button:hover,
.folder-results > button:focus-visible {
  outline: 0;
  background: var(--lb-surface-hover);
}

.folder-results > button span {
  min-width: 0;
  display: grid;
  gap: 2px;
}

.folder-results strong {
  color: var(--lb-text-strong);
  font-size: 13px;
}

.folder-results small {
  overflow: hidden;
  color: var(--lb-text-muted);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.command-home {
  display: grid;
  gap: 12px;
}

.command-section__label {
  min-height: 28px;
  display: flex;
  align-items: center;
  gap: 5px;
  padding: 0 9px;
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.04em;
}

.command-section > button {
  width: 100%;
  min-height: 40px;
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
  outline: 0;
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.command-section > button small,
.command-section > button kbd {
  color: var(--lb-text-muted);
  font-size: 12px;
}

/* AI RAG Container & Card */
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
  border: 1px dashed var(--lb-accent, #10b981);
  border-radius: var(--lb-radius-md);
  background: rgba(16, 185, 129, 0.05);
  color: var(--lb-text);
  font-size: 13.5px;
  cursor: pointer;
  text-align: left;
  transition: all 0.15s ease;
}

.ai-trigger-btn:hover {
  background: rgba(16, 185, 129, 0.12);
  border-color: var(--lb-accent-strong, #059669);
}

.ai-spark-icon {
  color: var(--lb-accent, #10b981);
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
  font-size: 11px;
  padding: 2px 6px;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface);
  border: 1px solid var(--lb-border);
  color: var(--lb-text-muted);
}

.search-ai-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 12px 14px;
  border: 1px solid rgba(16, 185, 129, 0.35);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.04);
}

.search-ai-card.is-loading {
  padding: 14px;
  color: var(--lb-text-muted);
  font-size: 13.5px;
}

.search-ai-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.search-ai-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13.5px;
  color: var(--lb-text-strong);
}

.search-ai-clear {
  border: none;
  background: none;
  color: var(--lb-text-muted);
  font-size: 12px;
  cursor: pointer;
  padding: 2px 6px;
  border-radius: var(--lb-radius-sm);
}

.search-ai-clear:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text);
}

.search-ai-card__body {
  font-size: 13.5px;
  line-height: 1.6;
  color: var(--lb-text);
  max-height: 220px;
  overflow-y: auto;
}

.search-ai-sources {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding-top: 8px;
  border-top: 1px solid var(--lb-border);
}

.sources-label {
  font-size: 11.5px;
  font-weight: 500;
  color: var(--lb-text-muted);
}

.sources-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.source-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 8px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface-subtle);
  color: var(--lb-text);
  font-size: 12px;
  cursor: pointer;
  text-decoration: none;
  transition: all 0.15s ease;
  max-width: 220px;
}

.source-pill:hover {
  background: var(--lb-surface-hover);
  border-color: var(--lb-accent);
}

.source-index {
  color: var(--lb-accent-strong);
  font-weight: 600;
  font-family: monospace;
}

.source-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.search-ai-card__foot {
  display: flex;
  justify-content: flex-end;
  padding-top: 6px;
}

.continue-agent-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: none;
  background: transparent;
  color: var(--lb-accent-strong, #059669);
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
}

.continue-agent-btn:hover {
  text-decoration: underline;
}

.search-ai-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8px 12px;
  border-radius: var(--lb-radius-md);
  background: var(--lb-danger-soft, #fff0ed);
  color: var(--lb-danger, #b42318);
  font-size: 12.5px;
}

.search-ai-error button {
  border: none;
  background: none;
  color: inherit;
  font-weight: 600;
  cursor: pointer;
  text-decoration: underline;
}

.is-spinning {
  animation: spin 1s linear infinite;
}

@keyframes spin {
  from { transform: rotate(0deg); }
  to { transform: rotate(360deg); }
}

@media (max-width: 640px) {
  .search-mask {
    padding-top: 8px;
  }

  .search-dialog {
    width: calc(100vw - 16px);
    max-height: calc(100vh - 16px);
  }

  .search-dialog__header input {
    font-size: 16px;
  }

  kbd {
    display: none;
  }
}
</style>
