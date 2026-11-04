<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { toast } from '@/utils/toast'
import {
  Calendar,
  Clock,
  CollectionTag,
  CopyDocument,
  Document,
  Download,
  Close,
  ArrowRight,
  Star,
  StarFilled,
} from '@element-plus/icons-vue'
import NoteAiStatus from './NoteAiStatus.vue'
import { exportNoteMarkdown, listNoteBacklinks } from '@/api/note'
import { bindNoteTags } from '@/api/tag'
import { confirmAction } from '@/composables/useConfirm'
import { useWorkspaceStore } from '@/stores/workspace'
import { reportAsyncActionError, runAsyncAction } from '@/utils/asyncAction'
import { copyText } from '@/utils/clipboard'
import { saveBlob } from '@/utils/download'
import { formatTime } from '@/utils/formatTime'
import { collectNoteSubtreeIds, findNoteNode, findNotePath } from '@/utils/noteTree'
import { buildPublicShareUrl, compactShareUrl as compactPublicShareUrl } from '@/utils/shareUrl'
import type { NoteBacklink, NoteTreeNode } from '@/types/api'

const emit = defineEmits<{
  close: []
  history: []
  manageTags: []
  navigate: [headingIndex: number]
}>()

const props = defineProps<{
  flushPendingSave?: () => Promise<boolean | undefined>
  focusSection?: 'share' | null
  focusRequest?: number
}>()

const workspace = useWorkspaceStore()
const { activeNote, activeShare, shareLoading } = storeToRefs(workspace)
const locationPickerOpen = ref(false)
const locationSaving = ref(false)
const backlinks = ref<NoteBacklink[]>([])
const backlinksLoading = ref(false)
const outline = computed(() => buildOutline(activeNote.value?.contentMd ?? ''))
let backlinkSeq = 0
const tagPickerOpen = ref(false)
const tagSaving = ref(false)
const shareSectionEl = ref<HTMLElement>()
const shareSectionFocused = ref(false)
let shareFocusTimer: ReturnType<typeof setTimeout> | null = null

interface LocationOption {
  id: number | null
  title: string
  depth: number
}

const locationPath = computed(() => {
  if (!activeNote.value) return '顶层页面'
  const path = findNotePath(workspace.noteTree, activeNote.value.id)
  const parents = path.slice(0, -1)
  return parents.length ? parents.map((page) => page.title || '未命名页面').join(' / ') : '顶层页面'
})

/** A page cannot be moved under itself or any of its descendants. */
const locationOptions = computed<LocationOption[]>(() => {
  if (!activeNote.value) return []
  const node = findNoteNode(workspace.noteTree, activeNote.value.id)
  const blocked = node ? collectNoteSubtreeIds(node) : new Set<number>()
  return [{ id: null, title: '顶层页面', depth: 0 }, ...flattenLocations(workspace.noteTree, blocked)]
})

interface OutlineItem {
  level: number
  text: string
}

/** Headings outside fenced code blocks, in document order. */
function buildOutline(contentMd: string): OutlineItem[] {
  const items: OutlineItem[] = []
  let fenced = false
  for (const line of contentMd.split('\n')) {
    if (/^\s*(```|~~~)/.test(line)) {
      fenced = !fenced
      continue
    }
    if (fenced) continue
    const match = line.match(/^(#{1,6})\s+(.+?)\s*#*\s*$/)
    if (!match) continue
    const text = match[2].replace(/[*_`~]/g, '').trim()
    if (text) items.push({ level: match[1].length, text })
  }
  return items
}

function flattenLocations(nodes: NoteTreeNode[], blocked: Set<number>, depth = 0): LocationOption[] {
  return nodes.flatMap((node) =>
    blocked.has(node.id)
      ? []
      : [
          { id: node.id, title: node.title || '未命名页面', depth },
          ...flattenLocations(node.children ?? [], blocked, depth + 1),
        ],
  )
}

const displayShareUrl = computed(() => {
  if (!activeShare.value?.enabled) return ''
  return buildPublicShareUrl(activeShare.value.token)
})

const compactShareUrl = computed(() => {
  return compactPublicShareUrl(displayShareUrl.value)
})

const shareExpiresAt = ref('')
watch(
  () => [activeNote.value?.id, activeShare.value?.expiresAt] as const,
  () => {
    shareExpiresAt.value = activeShare.value?.expiresAt?.slice(0, 16) || ''
  },
  { immediate: true },
)

const selectedTagIds = computed(() => new Set(activeNote.value?.tags?.map((tag) => tag.id) ?? []))

watch(
  () => activeNote.value?.id,
  (noteId) => {
    void loadBacklinks(noteId)
  },
  { immediate: true },
)

watch(
  () => [props.focusSection, props.focusRequest] as const,
  ([section]) => {
    if (section === 'share') {
      void focusShareSection()
    }
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  if (shareFocusTimer) {
    clearTimeout(shareFocusTimer)
  }
})

async function exportMarkdown() {
  const note = activeNote.value
  if (!note) return
  try {
    const blob = await exportNoteMarkdown(note.id)
    const base = (note.title || '未命名页面').replace(/[\\/:*?"<>|]/g, '-').trim() || '未命名页面'
    saveBlob(blob, `${base}.md`)
    toast.success('已导出 Markdown')
  } catch {
    toast.error('导出失败')
  }
}

async function loadBacklinks(noteId?: number | null) {
  const seq = ++backlinkSeq
  if (noteId == null) {
    backlinks.value = []
    return
  }
  backlinksLoading.value = true
  try {
    const result = await listNoteBacklinks(noteId)
    if (seq === backlinkSeq) backlinks.value = result
  } catch {
    if (seq === backlinkSeq) backlinks.value = []
  } finally {
    if (seq === backlinkSeq) backlinksLoading.value = false
  }
}

function togglePin() {
  runAsyncAction(async () => {
    if (!activeNote.value) return
    await workspace.toggleNotePinned(activeNote.value.id, !activeNote.value.pinned)
  }, '置顶状态更新失败')
}

async function focusShareSection() {
  await nextTick()
  shareSectionEl.value?.scrollIntoView({ block: 'center', behavior: 'smooth' })
  shareSectionFocused.value = true
  if (shareFocusTimer) {
    clearTimeout(shareFocusTimer)
  }
  shareFocusTimer = setTimeout(() => {
    shareSectionFocused.value = false
    shareFocusTimer = null
  }, 1200)
}

function toggleLocationPicker() {
  if (!activeNote.value || locationSaving.value) return
  locationPickerOpen.value = !locationPickerOpen.value
  tagPickerOpen.value = false
}

async function selectLocation(parentId: number | null) {
  if (!activeNote.value || locationSaving.value) return
  if ((activeNote.value.parentId ?? null) === parentId) {
    locationPickerOpen.value = false
    return
  }

  const note = activeNote.value
  locationSaving.value = true
  try {
    await workspace.moveNote(note.id, parentId)
    locationPickerOpen.value = false
    toast.success(parentId == null ? '已移到顶层页面' : '已移动页面')
  } catch (error) {
    reportAsyncActionError(error, '移动页面失败')
  } finally {
    locationSaving.value = false
  }
}

function toggleTagPicker() {
  if (!activeNote.value || tagSaving.value) return
  tagPickerOpen.value = !tagPickerOpen.value
  locationPickerOpen.value = false
}

function toggleTagSelection(tagId: number) {
  runAsyncAction(async () => {
    if (!activeNote.value || tagSaving.value) return
    const nextTagIds = new Set(selectedTagIds.value)
    if (nextTagIds.has(tagId)) {
      nextTagIds.delete(tagId)
    } else {
      nextTagIds.add(tagId)
    }
    await saveTagSelection([...nextTagIds])
  }, '标签更新失败')
}

function clearNoteTags() {
  runAsyncAction(async () => {
    if (!activeNote.value || tagSaving.value || selectedTagIds.value.size === 0) return
    await saveTagSelection([])
  }, '标签更新失败')
}

async function saveTagSelection(tagIds: number[]) {
  if (!activeNote.value) return
  const flushed = await props.flushPendingSave?.()
  if (flushed === false || !activeNote.value) return

  const noteId = activeNote.value.id
  tagSaving.value = true
  try {
    await bindNoteTags(noteId, tagIds)
    await Promise.all([workspace.reloadActiveNote(), workspace.loadNotes(false, { activate: false })])
    toast.success('标签已更新')
  } catch (error) {
    reportAsyncActionError(error, '标签更新失败')
  } finally {
    tagSaving.value = false
  }
}

function enableShare() {
  runAsyncAction(async () => {
    if (!activeNote.value) return
    await workspace.enableActiveShare(shareExpiresAt.value || null)
    toast.success('分享链接已开启')
  }, '开启分享失败')
}

function disableShare() {
  runAsyncAction(async () => {
    if (!activeNote.value) return
    const confirmed = await confirmAction({
      title: '关闭公开分享？',
      message: '关闭后，已有链接将无法访问该页面。',
      confirmText: '关闭公开分享',
      tone: 'danger',
    })
    if (!confirmed) return
    await workspace.disableActiveShare()
    toast.success('分享链接已关闭')
  }, '关闭分享失败')
}

function copyShareLink() {
  runAsyncAction(async () => {
    if (!displayShareUrl.value) return
    await copyText(displayShareUrl.value)
    toast.success('已复制分享链接')
  }, '复制分享链接失败')
}
</script>

<template>
  <aside class="note-inspector">
    <header class="panel-header lb-side-panel-header">
      <h2>页面属性</h2>
      <div class="panel-actions lb-side-panel-actions">
        <button
          v-if="activeNote"
          type="button"
          class="icon-action lb-side-panel-icon"
          :aria-label="activeNote.pinned ? '取消置顶' : '置顶'"
          @click="togglePin"
        >
          <el-icon>
            <StarFilled v-if="activeNote.pinned" />
            <Star v-else />
          </el-icon>
        </button>
        <button
          v-if="activeNote"
          type="button"
          class="icon-action lb-side-panel-icon"
          aria-label="导出 Markdown"
          title="导出 Markdown"
          @click="exportMarkdown"
        >
          <el-icon><Download /></el-icon>
        </button>
        <button type="button" class="icon-action lb-side-panel-icon" aria-label="关闭页面属性" @click="emit('close')">
          <el-icon><Close /></el-icon>
        </button>
      </div>
    </header>

    <div class="panel-body lb-scroll">
      <template v-if="activeNote">
        <section class="property-section">
          <h3>基础信息</h3>
          <button
            type="button"
            class="property-row property-row--editable"
            :disabled="locationSaving"
            @click="toggleLocationPicker"
          >
            <span class="property-label">
              <el-icon><Document /></el-icon>
              位置
            </span>
            <span class="property-value">
              {{ locationPath }}
              <el-icon><ArrowRight /></el-icon>
            </span>
          </button>
          <div v-if="locationPickerOpen" class="location-picker">
            <button
              v-for="option in locationOptions"
              :key="option.id ?? 'root'"
              type="button"
              class="location-option"
              :class="{ 'location-option--active': (activeNote.parentId ?? null) === option.id }"
              :style="{ paddingLeft: `${10 + option.depth * 14}px` }"
              @click="selectLocation(option.id)"
            >
              <el-icon><Document /></el-icon>
              <span>{{ option.title }}</span>
            </button>
          </div>
          <button
            type="button"
            class="property-row property-row--editable"
            :disabled="tagSaving"
            @click="toggleTagPicker"
          >
            <span class="property-label">
              <el-icon><CollectionTag /></el-icon>
              标签
            </span>
            <span class="property-value">
              {{ activeNote.tags.length ? activeNote.tags.map((tag) => tag.name).join('、') : '添加标签' }}
              <el-icon><ArrowRight /></el-icon>
            </span>
          </button>
          <div v-if="tagPickerOpen" class="tag-picker">
            <p v-if="workspace.tags.length === 0" class="picker-empty">还没有标签</p>
            <button
              v-for="tag in workspace.tags"
              :key="tag.id"
              type="button"
              class="tag-option"
              :class="{ 'tag-option--active': selectedTagIds.has(tag.id) }"
              @click="toggleTagSelection(tag.id)"
            >
              <span class="tag-dot" :style="{ background: tag.color || '#8f959e' }" />
              <span>{{ tag.name }}</span>
              <small v-if="selectedTagIds.has(tag.id)">已选</small>
            </button>
            <div class="tag-picker-actions">
              <button type="button" @click="emit('manageTags')">管理标签</button>
              <button type="button" :disabled="selectedTagIds.size === 0 || tagSaving" @click="clearNoteTags">
                清空
              </button>
            </div>
          </div>
        </section>

        <section v-if="outline.length" class="property-section">
          <h3>大纲</h3>
          <div class="outline-list">
            <button
              v-for="(item, index) in outline"
              :key="`${index}-${item.text}`"
              type="button"
              class="outline-row"
              :style="{ paddingLeft: `${8 + (item.level - 1) * 12}px` }"
              @click="emit('navigate', index)"
            >
              {{ item.text }}
            </button>
          </div>
        </section>

        <section class="property-section">
          <h3>链接到此页</h3>
          <div v-loading="backlinksLoading" class="backlink-list">
            <button
              v-for="backlink in backlinks"
              :key="backlink.id"
              type="button"
              class="backlink-row"
              @click="workspace.selectNote(backlink.id)"
            >
              <el-icon><Document /></el-icon>
              <span>{{ backlink.title || '未命名页面' }}</span>
              <small>{{ formatTime(backlink.updatedAt) }}</small>
            </button>
            <p v-if="!backlinksLoading && backlinks.length === 0" class="backlink-empty">还没有页面链接到这里</p>
          </div>
        </section>

        <section class="property-section">
          <h3>时间信息</h3>
          <div class="property-row property-row--readonly">
            <span class="property-label">
              <el-icon><Calendar /></el-icon>
              创建时间
            </span>
            <span class="property-value property-value--muted">{{ formatTime(activeNote.createdAt) }}</span>
          </div>
          <div class="property-row property-row--readonly">
            <span class="property-label">
              <el-icon><Clock /></el-icon>
              更新时间
            </span>
            <span class="property-value property-value--muted">{{ formatTime(activeNote.updatedAt) }}</span>
          </div>
        </section>

        <NoteAiStatus
          :note-id="activeNote.id"
          :version="activeNote.version"
          :flush-pending-save="props.flushPendingSave"
        />

        <section
          ref="shareSectionEl"
          class="property-section property-section--share"
          :class="{ 'property-section--focused': shareSectionFocused }"
        >
          <h3>公开分享</h3>
          <div v-loading="shareLoading" class="share-card">
            <div class="share-setting-row">
              <div class="share-setting-copy">
                <strong>任何获得链接的人可查看</strong>
                <p>
                  {{
                    displayShareUrl
                      ? '已开启，任何获得链接的人都不能修改这篇笔记。'
                      : '开启后，任何拥有链接的人都可以只读访问这篇笔记。'
                  }}
                </p>
              </div>
              <button
                type="button"
                class="share-switch"
                :class="{ 'share-switch--on': displayShareUrl }"
                role="switch"
                :aria-checked="displayShareUrl ? 'true' : 'false'"
                :aria-label="displayShareUrl ? '关闭公开分享' : '开启公开分享'"
                @click="displayShareUrl ? disableShare() : enableShare()"
              >
                <span class="share-switch__thumb" />
              </button>
            </div>

            <div class="share-expiry">
              <label for="share-expiry-input">分享有效期</label>
              <input
                id="share-expiry-input"
                v-model="shareExpiresAt"
                :disabled="!!displayShareUrl"
                type="datetime-local"
                aria-describedby="share-expiry-hint"
              />
              <small id="share-expiry-hint">
                {{
                  displayShareUrl
                    ? activeShare?.expiresAt
                      ? `到期：${formatTime(activeShare.expiresAt)}；修改有效期请先关闭再开启。`
                      : '长期有效；修改有效期请先关闭再开启。'
                    : '留空表示长期有效。'
                }}
              </small>
            </div>

            <template v-if="displayShareUrl">
              <div class="share-link-row">
                <span>分享链接</span>
                <button type="button" class="share-url" :title="displayShareUrl" @click="copyShareLink">
                  {{ compactShareUrl }}
                </button>
              </div>
              <div class="share-actions">
                <button type="button" @click="copyShareLink">
                  <el-icon><CopyDocument /></el-icon>
                  复制链接
                </button>
              </div>
              <div class="share-danger">
                <span>危险操作</span>
                <button type="button" class="danger" @click="disableShare">关闭公开分享</button>
              </div>
            </template>
          </div>
        </section>

        <section class="property-section">
          <h3>版本历史</h3>
          <button type="button" class="history-entry" @click="emit('history')">
            <span>
              <strong>查看历史版本</strong>
              <small>查看和恢复此页面的历史编辑记录</small>
            </span>
            <el-icon><ArrowRight /></el-icon>
          </button>
        </section>
      </template>

      <div v-else class="inspector-empty">选择一篇笔记查看属性</div>
    </div>
  </aside>
</template>

<style scoped>
.note-inspector {
  width: 100%;
  height: 100%;
  border: 0;
  border-radius: 0;
  background: var(--lb-surface);
  overflow: hidden;
  contain: layout;
}

.panel-header {
  height: var(--lb-panel-header-height);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 12px;
  border-bottom: 1px solid var(--lb-border-light);
}

.panel-header h2 {
  margin: 0;
  color: var(--lb-text-strong);
  font-size: 14px;
  font-weight: 600;
}

.panel-actions {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.panel-body {
  height: calc(100% - var(--lb-panel-header-height));
  overflow-y: auto;
  padding: 12px;
}

.icon-action {
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
  font-size: 15px;
  transition:
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.icon-action:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.icon-action:active {
  transform: scale(0.94);
}

.property-section + .property-section,
.ai-status + .property-section {
  margin-top: 22px;
}

.property-section h3 {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 8px;
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.01em;
}

.property-section--share {
  border-radius: var(--lb-radius-lg);
  transition:
    background-color 0.18s ease,
    box-shadow 0.18s ease;
}

.property-section--focused {
  background: color-mix(in srgb, var(--lb-green-bg) 70%, transparent);
  box-shadow: 0 0 0 8px color-mix(in srgb, var(--lb-green-bg) 52%, transparent);
}

.property-row {
  width: 100%;
  min-height: 34px;
  display: grid;
  grid-template-columns: 84px minmax(0, 1fr);
  align-items: center;
  gap: 12px;
  padding: 4px 8px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: var(--lb-text);
  font-size: 13px;
  text-align: left;
}

.property-row--editable {
  cursor: pointer;
}

.property-row--editable:disabled {
  cursor: wait;
  opacity: 0.72;
}

.property-row--editable:hover {
  background: var(--lb-app-bg);
}

.property-row--editable:disabled:hover {
  background: transparent;
}

.property-label,
.property-value {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  font-size: 13px;
}

.property-label {
  color: var(--lb-text-muted);
}

.property-label .el-icon,
.property-value .el-icon,
.property-section h3 .el-icon {
  font-size: 15px;
}

.property-value {
  justify-content: flex-end;
  color: var(--lb-text-strong);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.property-value--muted {
  color: var(--lb-text-muted);
}

.location-picker,
.tag-picker {
  display: grid;
  gap: 2px;
  margin: 4px 0 8px;
  padding: 6px;
  border: 1px solid var(--lb-border-soft);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-panel-bg);
}

.location-option,
.tag-option {
  min-height: 32px;
  display: flex;
  align-items: center;
  gap: 8px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: var(--lb-text);
  text-align: left;
  cursor: pointer;
}

.location-option:hover,
.location-option--active,
.tag-option:hover,
.tag-option--active {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.location-option--active,
.tag-option--active {
  font-weight: 600;
}

.location-option span,
.tag-option span {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tag-dot {
  width: 10px;
  height: 10px;
  flex-shrink: 0;
  border-radius: 999px;
}

.tag-option small {
  margin-left: auto;
  color: var(--lb-green-text);
  font-size: 12px;
  font-weight: 500;
}

.tag-picker-actions {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  margin-top: 4px;
  padding-top: 6px;
  border-top: 1px solid var(--lb-border-soft);
}

.tag-picker-actions button {
  min-height: 28px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-muted);
  padding: 0 8px;
  cursor: pointer;
}

.tag-picker-actions button:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.tag-picker-actions button:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.picker-empty {
  margin: 6px 8px;
  color: var(--lb-text-faint);
  font-size: 12px;
}

.outline-list {
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.outline-row {
  width: 100%;
  min-height: 28px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  padding: 3px 8px;
  color: var(--lb-text-muted);
  font: inherit;
  font-size: 12px;
  line-height: 1.4;
  text-align: left;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;
}

.outline-row:hover,
.outline-row:focus-visible {
  outline: 0;
  background: var(--lb-app-bg);
  color: var(--lb-text-strong);
}

.backlink-list {
  min-height: 34px;
}

.backlink-row {
  width: 100%;
  min-height: 34px;
  display: grid;
  grid-template-columns: 16px minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  padding: 4px 8px;
  color: var(--lb-text);
  text-align: left;
  cursor: pointer;
}

.backlink-row:hover {
  background: var(--lb-app-bg);
  color: var(--lb-text-strong);
}

.backlink-row span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
}

.backlink-row small {
  color: var(--lb-text-faint);
  font-size: 11px;
}

.backlink-empty {
  margin: 2px 8px;
  color: var(--lb-text-faint);
  font-size: 12px;
}

.share-card {
  display: flex;
  flex-direction: column;
  gap: 14px;
  margin-top: 2px;
  padding: 12px;
  border: 1px solid var(--lb-border-soft);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-panel-bg);
}

.share-setting-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 12px;
}

.share-setting-copy strong {
  display: block;
  color: var(--lb-text-strong);
  font-size: 13px;
  font-weight: 600;
}

.share-setting-copy p {
  margin: 3px 0 0;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 1.55;
}

.share-expiry {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding-top: 12px;
  border-top: 1px solid var(--lb-border-soft);
}

.share-expiry label {
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 500;
}

.share-expiry input {
  width: 100%;
  min-height: 32px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface);
  padding: 0 10px;
  color: var(--lb-text);
  font: inherit;
  font-size: 12px;
  transition:
    border-color var(--lb-motion-fast),
    box-shadow var(--lb-motion-fast);
}

.share-expiry input:hover:not(:disabled) {
  border-color: var(--lb-border-strong);
}

.share-expiry input:focus-visible {
  outline: 0;
  border-color: var(--lb-accent);
  box-shadow: 0 0 0 3px var(--lb-accent-ring);
}

.share-expiry input:disabled {
  opacity: 0.72;
  cursor: default;
}

.share-expiry input::-webkit-calendar-picker-indicator {
  opacity: 0.55;
  cursor: pointer;
}

.share-expiry small {
  color: var(--lb-text-faint);
  font-size: 11px;
  line-height: 1.5;
}

.share-switch {
  position: relative;
  width: 34px;
  height: 20px;
  flex: 0 0 auto;
  border: 0;
  border-radius: 999px;
  background: var(--lb-border-strong);
  padding: 0;
  cursor: pointer;
  transition: background-color var(--lb-motion-fast);
}

.share-switch:focus-visible {
  outline: 2px solid color-mix(in srgb, var(--lb-accent) 70%, white);
  outline-offset: 2px;
}

.share-switch--on {
  background: var(--lb-accent);
}

.share-switch__thumb {
  position: absolute;
  top: 2px;
  left: 2px;
  width: 16px;
  height: 16px;
  border-radius: 50%;
  background: #ffffff;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.22);
  transition: transform var(--lb-motion-fast);
}

.share-switch--on .share-switch__thumb {
  transform: translateX(14px);
}

.share-link-row {
  display: grid;
  grid-template-columns: 64px minmax(0, 1fr);
  align-items: center;
  gap: 10px;
  min-height: 30px;
  padding-top: 12px;
  border-top: 1px solid var(--lb-border-soft);
}

.share-link-row span,
.share-danger span {
  color: var(--lb-text-muted);
  font-size: 12px;
}

.share-url {
  max-width: 100%;
  min-height: 28px;
  display: inline-flex;
  align-items: center;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-strong);
  padding: 0;
  font-size: 12px;
  cursor: pointer;
}

.share-url:hover {
  color: var(--lb-text-strong);
  text-decoration: underline;
}

.share-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.share-actions button {
  min-height: 28px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0 9px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface-hover);
  color: var(--lb-text);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  transition:
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.share-actions button .el-icon {
  font-size: 14px;
}

.share-actions button:active,
.share-danger .danger:active {
  transform: scale(0.97);
}

.share-danger {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-top: 10px;
  border-top: 1px solid var(--lb-border-soft);
}

.share-danger .danger {
  min-height: 28px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-danger);
  padding: 0 9px;
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  transition:
    background-color var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.share-danger .danger:hover {
  background: var(--lb-danger-soft);
}

.history-entry {
  width: 100%;
  min-height: 48px;
  display: inline-flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  padding: 8px 10px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: var(--lb-text);
  font: inherit;
  font-size: 12px;
  text-align: left;
  cursor: pointer;
  transition:
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast);
}

.history-entry:hover {
  background: var(--lb-app-bg);
}

.history-entry span {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.history-entry strong {
  color: var(--lb-text-strong);
  font-size: 14px;
  font-weight: 600;
}

.history-entry small {
  color: var(--lb-text-muted);
  font-size: 12px;
}

.history-entry > .el-icon {
  font-size: 14px;
}

.inspector-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 180px;
  color: var(--lb-text-faint);
  font-size: 13px;
}
</style>
