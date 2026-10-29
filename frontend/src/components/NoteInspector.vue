<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { ElMessage } from 'element-plus/es/components/message/index'
import {
  Calendar,
  Clock,
  CollectionTag,
  CopyDocument,
  Folder,
  Close,
  ArrowRight,
  Share,
  Star,
  StarFilled,
} from '@element-plus/icons-vue'
import { updateNote } from '@/api/note'
import NoteAiStatus from './NoteAiStatus.vue'
import { bindNoteTags } from '@/api/tag'
import { confirmAction } from '@/composables/useConfirm'
import { useWorkspaceStore } from '@/stores/workspace'
import { reportAsyncActionError, runAsyncAction } from '@/utils/asyncAction'
import { copyText } from '@/utils/clipboard'
import { formatTime } from '@/utils/formatTime'
import { findFolderName } from '@/utils/folderTree'
import { buildPublicShareUrl, compactShareUrl as compactPublicShareUrl } from '@/utils/shareUrl'
import type { FolderTreeNode } from '@/types/api'

const emit = defineEmits<{
  close: []
  history: []
  manageTags: []
}>()

const props = defineProps<{
  flushPendingSave?: () => Promise<boolean | undefined>
  focusSection?: 'share' | null
  focusRequest?: number
}>()

const workspace = useWorkspaceStore()
const { activeNote, activeShare, shareLoading } = storeToRefs(workspace)
const folderPickerOpen = ref(false)
const folderSaving = ref(false)
const tagPickerOpen = ref(false)
const tagSaving = ref(false)
const shareSectionEl = ref<HTMLElement>()
const shareSectionFocused = ref(false)
let shareFocusTimer: ReturnType<typeof setTimeout> | null = null

interface FolderOption {
  id: number | null
  name: string
  depth: number
}

const folderName = computed(() => {
  const folderId = activeNote.value?.folderId
  if (!folderId) return '未归档'
  return findFolderName(workspace.folders, folderId) ?? '未知文件夹'
})

const folderOptions = computed<FolderOption[]>(() => [
  { id: null, name: '未归档', depth: 0 },
  ...flattenFolders(workspace.folders),
])

const displayShareUrl = computed(() => {
  if (!activeShare.value?.enabled) return ''
  return buildPublicShareUrl(activeShare.value.token)
})

const compactShareUrl = computed(() => {
  return compactPublicShareUrl(displayShareUrl.value)
})

const shareExpiresAt = ref('')
watch(() => [activeNote.value?.id, activeShare.value?.expiresAt] as const, () => {
  shareExpiresAt.value = activeShare.value?.expiresAt?.slice(0, 16) || ''
}, { immediate: true })

const selectedTagIds = computed(() => new Set(activeNote.value?.tags?.map((tag) => tag.id) ?? []))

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

function toggleFolderPicker() {
  if (!activeNote.value || folderSaving.value) return
  folderPickerOpen.value = !folderPickerOpen.value
  tagPickerOpen.value = false
}

async function selectFolder(folderId: number | null) {
  if (!activeNote.value || folderSaving.value) return
  if ((activeNote.value.folderId ?? null) === folderId) {
    folderPickerOpen.value = false
    return
  }

  const flushed = await props.flushPendingSave?.()
  if (flushed === false || !activeNote.value) return

  const note = activeNote.value
  folderSaving.value = true
  try {
    await updateNote(note.id, {
      title: note.title.trim() || '未命名笔记',
      contentMd: note.contentMd ?? '',
      folderId,
      parentId: note.parentId ?? null,
      sortOrder: note.sortOrder ?? 0,
      pinned: note.pinned ?? false,
      expectedVersion: note.version,
      tagIds: note.tags.map((tag) => tag.id),
    })
    folderPickerOpen.value = false
    await Promise.all([
      workspace.reloadActiveNote(),
      workspace.loadNotes(false, { activate: false }),
      workspace.loadNoteTree(),
    ])
    ElMessage.success(folderId == null ? '已移至未归档' : '已更新文件夹')
  } catch (error) {
    reportAsyncActionError(error, '文件夹更新失败')
  } finally {
    folderSaving.value = false
  }
}

function toggleTagPicker() {
  if (!activeNote.value || tagSaving.value) return
  tagPickerOpen.value = !tagPickerOpen.value
  folderPickerOpen.value = false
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
    await Promise.all([
      workspace.reloadActiveNote(),
      workspace.loadNotes(false, { activate: false }),
    ])
    ElMessage.success('标签已更新')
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
    ElMessage.success('分享链接已开启')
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
    ElMessage.success('分享链接已关闭')
  }, '关闭分享失败')
}

function copyShareLink() {
  runAsyncAction(async () => {
    if (!displayShareUrl.value) return
    await copyText(displayShareUrl.value)
    ElMessage.success('已复制分享链接')
  }, '复制分享链接失败')
}


function flattenFolders(nodes: FolderTreeNode[], depth = 0): FolderOption[] {
  return nodes.flatMap((node) => [
    { id: node.id, name: node.name, depth },
    ...flattenFolders(node.children ?? [], depth + 1),
  ])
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
            :disabled="folderSaving"
            @click="toggleFolderPicker"
          >
            <span class="property-label">
              <el-icon><Folder /></el-icon>
              文件夹
            </span>
            <span class="property-value">
              {{ folderName }}
              <el-icon><ArrowRight /></el-icon>
            </span>
          </button>
          <div v-if="folderPickerOpen" class="folder-picker">
            <button
              v-for="folder in folderOptions"
              :key="folder.id ?? 'none'"
              type="button"
              class="folder-option"
              :class="{ 'folder-option--active': (activeNote.folderId ?? null) === folder.id }"
              :style="{ paddingLeft: `${10 + folder.depth * 14}px` }"
              @click="selectFolder(folder.id)"
            >
              <el-icon><Folder /></el-icon>
              <span>{{ folder.name }}</span>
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

        <NoteAiStatus :note-id="activeNote.id" :version="activeNote.version" :flush-pending-save="props.flushPendingSave" />

        <section
          ref="shareSectionEl"
          class="property-section property-section--share"
          :class="{ 'property-section--focused': shareSectionFocused }"
        >
          <h3>
            <el-icon><Share /></el-icon>
            公开分享
          </h3>
          <label class="property-row">分享有效期（留空为长期）
            <input v-model="shareExpiresAt" :disabled="!!displayShareUrl" type="datetime-local" aria-label="分享到期时间" />
          </label>
          <small v-if="displayShareUrl">{{ activeShare?.expiresAt ? `到期：${formatTime(activeShare.expiresAt)}` : '长期有效' }}；修改有效期请先关闭再开启。</small>
          <div v-loading="shareLoading" class="share-box">
            <div class="share-setting-row">
              <div>
                <strong>公开分享</strong>
                <p>{{ displayShareUrl ? '已开启，任何获得链接的人可查看。' : '开启后，任何拥有链接的人都可以只读访问这篇笔记。' }}</p>
              </div>
              <button
                type="button"
                class="share-toggle"
                :class="{ 'share-toggle--on': displayShareUrl }"
                @click="displayShareUrl ? disableShare() : enableShare()"
              >
                {{ displayShareUrl ? '已开启' : '开启' }}
              </button>
            </div>

            <template v-if="displayShareUrl">
              <div class="share-setting-row share-setting-row--compact">
                <span>权限</span>
                <strong>仅查看</strong>
              </div>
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

      <div v-else class="inspector-empty">
        选择一篇笔记查看属性
      </div>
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

.property-section + .property-section {
  margin-top: 20px;
}

.property-section h3 {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 8px;
  color: var(--lb-text-muted);
  font-size: 13px;
  font-weight: 600;
}

.property-section--share {
  border-radius: var(--lb-radius-md);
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
  grid-template-columns: 88px minmax(0, 1fr);
  align-items: center;
  gap: 12px;
  padding: 4px 8px;
  border: 0;
  border-radius: var(--lb-radius-lg);
  background: transparent;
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

.folder-picker,
.tag-picker {
  display: grid;
  gap: 2px;
  margin: 4px 0 8px;
  padding: 6px;
  border: 1px solid var(--lb-border-soft);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-panel-bg);
}

.folder-option,
.tag-option {
  min-height: 32px;
  display: flex;
  align-items: center;
  gap: 8px;
  border: 0;
  border-radius: var(--lb-radius-lg);
  background: transparent;
  color: var(--lb-text);
  text-align: left;
  cursor: pointer;
}

.folder-option:hover,
.folder-option--active,
.tag-option:hover,
.tag-option--active {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.folder-option--active,
.tag-option--active {
  font-weight: 600;
}

.folder-option span,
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
  border-radius: var(--lb-radius-lg);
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

.share-box {
  min-height: 64px;
  padding: 4px 0 0;
  border-radius: 0;
  background: transparent;
  border: 0;
}

.share-setting-row {
  min-height: 38px;
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 12px;
}

.share-setting-row + .share-setting-row,
.share-link-row {
  margin-top: 10px;
}

.share-setting-row--compact,
.share-link-row {
  min-height: 34px;
  padding: 0 2px;
}

.share-setting-row--compact span,
.share-link-row span,
.share-danger span {
  color: var(--lb-text-muted);
  font-size: 12px;
}

.share-setting-row strong {
  color: var(--lb-text-strong);
  font-size: 13px;
  font-weight: 600;
}

.share-box p {
  margin: 0 0 10px;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 1.55;
  word-break: break-all;
}

.share-setting-row p {
  margin: 3px 0 0;
}

.share-toggle {
  min-width: 48px;
  height: 24px;
  border: 0;
  border-radius: 999px;
  background: var(--lb-surface-hover);
  color: var(--lb-text-muted);
  padding: 0 8px;
  cursor: pointer;
  font-size: 12px;
  font-weight: 600;
}

.share-toggle--on {
  background: var(--lb-green-bg);
  color: var(--lb-green-text);
}

.share-link-row {
  display: grid;
  grid-template-columns: 64px minmax(0, 1fr);
  align-items: center;
  gap: 10px;
}

.share-url {
  max-width: 100%;
  min-height: 28px;
  display: inline-flex;
  align-items: center;
  border: 0;
  border-radius: var(--lb-radius-lg);
  background: transparent;
  color: var(--lb-text-strong);
  padding: 0;
  font-size: 13px;
  cursor: pointer;
}

.share-url:hover {
  color: var(--lb-green-text);
}

.share-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}

.share-actions button,
.history-entry {
  min-height: 28px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0 9px;
  border: 0;
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface-hover);
  color: var(--lb-text);
  cursor: pointer;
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
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--lb-border-soft);
}

.share-danger .danger {
  min-height: 28px;
  border: 0;
  border-radius: var(--lb-radius-lg);
  background: transparent;
  color: var(--lb-danger);
  padding: 0 9px;
  cursor: pointer;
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
  justify-content: space-between;
  min-height: 48px;
  padding: 8px 10px;
  text-align: left;
  background: transparent;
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

