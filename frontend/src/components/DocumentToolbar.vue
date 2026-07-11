<script setup lang="ts">
import { computed, ref } from 'vue'
import { useDetailsDismiss } from '@/composables/useDetailsDismiss'
import { storeToRefs } from 'pinia'
import {
  Clock,
  CopyDocument,
  Expand,
  List,
  Menu,
  MoreFilled,
  Operation,
  Share,
  Star,
  StarFilled,
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus/es/components/message/index'
import { pinNote } from '@/api/note'
import { useWorkspaceStore } from '@/stores/workspace'
import { runAsyncAction } from '@/utils/asyncAction'
import { copyText } from '@/utils/clipboard'
import { buildPublicShareUrl } from '@/utils/shareUrl'
import { displayNoteTitle } from '@/utils/noteTitle'

const props = withDefaults(defineProps<{
  saveStatus?: 'saved' | 'saving' | 'dirty' | 'error'
  sidebarCollapsed?: boolean
}>(), {
  saveStatus: 'saved',
  sidebarCollapsed: false,
})

const emit = defineEmits<{
  notes: []
  share: []
  inspector: []
  history: []
  retrySave: []
  menu: []
  toggleSidebar: []
}>()

const workspace = useWorkspaceStore()
const { activeNote, activeShare, shareLoading, noteTree } = storeToRefs(workspace)
const moreMenuRef = ref<HTMLDetailsElement | null>(null)
const { close: closeMoreMenu } = useDetailsDismiss(moreMenuRef)

const title = computed(() => displayNoteTitle(activeNote.value?.title))

type PathCrumb = { id: number | null; label: string }
const parentCrumb = computed<PathCrumb | null>(() => {
  const note = activeNote.value
  if (!note?.parentId) return null
  const walk = (nodes: typeof noteTree.value, id: number): string | null => {
    for (const n of nodes) {
      if (n.id === id) return displayNoteTitle(n.title)
      if (n.children?.length) {
        const hit = walk(n.children, id)
        if (hit != null) return hit
      }
    }
    return null
  }
  const label = walk(noteTree.value, note.parentId) || '父页面'
  return { id: note.parentId, label }
})

function openParentPage() {
  const id = parentCrumb.value?.id
  if (id == null) return
  runAsyncAction(() => workspace.selectNote(id), '页面打开失败')
}
const saveLabel = computed(() => {
  if (!activeNote.value) return ''
  switch (props.saveStatus) {
    case 'saving': return '保存中…'
    case 'dirty': return '未保存'
    case 'error': return '保存失败 · 重试'
    default: return '已保存'
  }
})
const publicShareUrl = computed(() => {
  if (!activeShare.value?.enabled) return ''
  return buildPublicShareUrl(activeShare.value.token)
})

function togglePin() {
  runAsyncAction(async () => {
    if (!activeNote.value) return
    const nextPinned = !activeNote.value.pinned
    await pinNote(activeNote.value.id, nextPinned)
    activeNote.value.pinned = nextPinned
    await workspace.loadNotes(false, { activate: false })
  }, '置顶状态更新失败')
}

function copyShareLink() {
  runAsyncAction(async () => {
    if (!publicShareUrl.value) return
    await copyText(publicShareUrl.value)
    ElMessage.success('已复制分享链接')
  }, '复制分享链接失败')
}

</script>

<template>
  <header class="document-toolbar">
    <div class="toolbar-left">
      <button type="button" class="toolbar-icon toolbar-mobile-menu" aria-label="打开工作区导航" @click="emit('menu')">
        <el-icon><Menu /></el-icon>
      </button>
      <button
        v-if="sidebarCollapsed"
        type="button"
        class="toolbar-icon toolbar-sidebar-toggle"
        aria-label="展开侧栏"
        title="展开侧栏"
        @click="emit('toggleSidebar')"
      >
        <el-icon><Expand /></el-icon>
      </button>
      <button type="button" class="toolbar-icon toolbar-list-button" aria-label="打开笔记列表" @click="emit('notes')">
        <el-icon><List /></el-icon>
      </button>
      <nav v-if="parentCrumb" class="toolbar-path" aria-label="页面路径">
        <button type="button" class="toolbar-path__crumb" @click="openParentPage">{{ parentCrumb.label }}</button>
        <span class="toolbar-path__sep" aria-hidden="true">/</span>
      </nav>
      <div class="toolbar-title" :title="title">
        <span class="toolbar-title__text">{{ title }}</span>
      </div>
      <button
        v-if="publicShareUrl"
        type="button"
        class="share-status toolbar-share-status"
        :class="{ 'share-status--public': publicShareUrl }"
        aria-label="已公开分享，打开分享设置"
        @click="emit('share')"
      >
        已公开分享
      </button>
    </div>

    <div class="toolbar-right">
      <button
        type="button"
        class="edited-time"
        :class="{
          'edited-time--saving': saveStatus === 'saving',
          'edited-time--dirty': saveStatus === 'dirty',
          'edited-time--error': saveStatus === 'error',
        }"
        :disabled="saveStatus !== 'error'"
        :aria-live="saveStatus === 'error' || saveStatus === 'saving' ? 'polite' : undefined"
        @click="emit('retrySave')"
      >
        <span
          v-if="saveStatus === 'saving'"
          class="edited-time__dot"
          aria-hidden="true"
        />
        {{ saveLabel }}
      </button>
      <button
        type="button"
        class="toolbar-button toolbar-share-button toolbar-button--ghost"
        aria-label="分享"
        :disabled="!activeNote || shareLoading"
        @click="emit('share')"
      >
        <el-icon><Share /></el-icon>
        分享
      </button>
      <details ref="moreMenuRef" class="toolbar-more">
        <summary class="toolbar-icon" aria-label="更多页面操作" title="更多页面操作">
          <el-icon><MoreFilled /></el-icon>
        </summary>
        <div class="toolbar-more__menu">
          <button type="button" :disabled="!activeNote" @click="closeMoreMenu(); togglePin()">
            <el-icon><StarFilled v-if="activeNote?.pinned" /><Star v-else /></el-icon>
            {{ activeNote?.pinned ? '取消收藏' : '收藏页面' }}
          </button>
          <button type="button" :disabled="!publicShareUrl" @click="closeMoreMenu(); copyShareLink()">
            <el-icon><CopyDocument /></el-icon>复制分享链接
          </button>
          <button type="button" :disabled="!activeNote" @click="closeMoreMenu(); emit('inspector')">
            <el-icon><Operation /></el-icon>页面属性
          </button>
          <button type="button" :disabled="!activeNote" @click="closeMoreMenu(); emit('history')">
            <el-icon><Clock /></el-icon>历史版本
          </button>
        </div>
      </details>
    </div>
  </header>
</template>

<style scoped>
.document-toolbar {
  height: var(--lb-toolbar-height);
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 0 10px 0 8px;
  border-bottom: 1px solid transparent;
  background: var(--lb-editor-bg);
  color: var(--lb-text);
}

.toolbar-left,
.toolbar-right {
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 4px;
}

.toolbar-left {
  flex: 1;
}

.toolbar-title {
  min-width: 0;
  max-width: min(36vw, 360px);
  flex: 0 1 auto;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  overflow: hidden;
  color: var(--lb-text-muted);
  font-size: 13px;
  font-weight: 500;
  white-space: nowrap;
}


.toolbar-title__text {
  overflow: hidden;
  text-overflow: ellipsis;
}

.share-status,
.edited-time {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--lb-text-faint);
  font-size: 12px;
  white-space: nowrap;
}

.edited-time {
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  padding: 4px 6px;
  color: var(--lb-text-faint);
  max-width: 112px;
  overflow: hidden;
  text-overflow: ellipsis;
  transition:
    color var(--lb-motion-fast),
    background-color var(--lb-motion-fast),
    opacity var(--lb-motion-fast);
}

.edited-time:not(.edited-time--saving):not(.edited-time--dirty):not(.edited-time--error) {
  opacity: 0.72;
  max-width: 72px;
}

.edited-time--dirty {
  color: var(--lb-text-muted);
}

.edited-time--saving {
  color: var(--lb-text-muted);
}

.edited-time--error {
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
  cursor: pointer;
}

.edited-time--error:hover,
.edited-time--error:focus-visible {
  outline: 0;
  background: color-mix(in srgb, var(--lb-danger) 14%, white);
}

.edited-time__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--lb-accent);
  animation: edited-time-pulse 1s ease-in-out infinite;
}

@keyframes edited-time-pulse {
  0%,
  100% {
    opacity: 0.35;
    transform: scale(0.9);
  }
  50% {
    opacity: 1;
    transform: scale(1);
  }
}

.share-status {
  min-height: 24px;
  border: 0;
  padding: 0 7px;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface-hover);
  cursor: pointer;
}

.share-status--public {
  background: var(--lb-green-bg);
  color: var(--lb-green-text);
}

.toolbar-icon,
.toolbar-button,
.toolbar-more summary {
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-muted);
  font-size: 12px;
  cursor: pointer;
  transition:
    background-color 0.15s ease,
    color 0.15s ease;
}

.toolbar-icon {
  width: 32px;
}

.toolbar-mobile-menu {
  display: none;
}

.toolbar-button {
  padding: 0 8px;
  color: var(--lb-text-muted);
}

.toolbar-share-button {
  max-width: 76px;
}

.toolbar-share-button:hover {
  color: var(--lb-text-strong);
}

.toolbar-button--subtle {
  color: var(--lb-text-muted);
}

.toolbar-icon:hover,
.toolbar-button:hover,
.toolbar-more summary:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.toolbar-button {
  border: 0;
}

.toolbar-icon:disabled,
.toolbar-button:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.toolbar-more {
  position: relative;
}

.toolbar-more summary {
  list-style: none;
}

.toolbar-more summary::-webkit-details-marker {
  display: none;
}

.toolbar-more__menu {
  position: absolute;
  z-index: var(--lb-z-popover);
  top: 34px;
  right: 0;
  width: 176px;
  display: grid;
  gap: 2px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  padding: 5px;
  box-shadow: var(--lb-shadow-popover);
  transform-origin: top right;
  animation: lb-menu-in var(--lb-motion-fast);
}

.toolbar-more__menu button {
  min-height: 32px;
  display: flex;
  align-items: center;
  gap: 8px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  padding: 0 9px;
  color: var(--lb-text);
  font-size: 12px;
  text-align: left;
  cursor: pointer;
}

.toolbar-more__menu button:hover,
.toolbar-more__menu button:focus-visible {
  outline: 0;
  background: var(--lb-surface-hover);
}

.toolbar-more__menu button:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

@media (max-width: 1100px) {
  .toolbar-path {
    max-width: min(14vw, 120px);
  }

  .toolbar-title {
    max-width: min(28vw, 260px);
  }

  .toolbar-share-status {
    display: none;
  }
}

@media (max-width: 900px) {
  .toolbar-path {
    display: none;
  }

  .toolbar-title {
    max-width: min(34vw, 240px);
  }
}

@media (max-width: 760px) {
  .toolbar-mobile-menu {
    display: inline-flex;
  }

  .toolbar-sidebar-toggle {
    display: none;
  }

  .edited-time,
  .share-status {
    display: none;
  }

  .toolbar-button span {
    display: none;
  }

  .toolbar-title {
    max-width: min(48vw, 220px);
  }
}

.toolbar-path {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
  max-width: min(18vw, 160px);
  flex: 0 1 auto;
  color: var(--lb-text-faint);
  font-size: 12px;
}

.toolbar-path__crumb {
  min-width: 0;
  overflow: hidden;
  border: 0;
  padding: 2px 4px;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: inherit;
  font: inherit;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;
}

.toolbar-path__crumb:hover,
.toolbar-path__crumb:focus-visible {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.toolbar-path__sep {
  flex: 0 0 auto;
  opacity: 0.7;
}

.toolbar-button--ghost {
  color: var(--lb-text-faint);
  background: transparent;
  border: 0;
  box-shadow: none;
}

.toolbar-button--ghost:hover,
.toolbar-button--ghost:focus-visible {
  color: var(--lb-text-strong);
  background: var(--lb-surface-hover);
}
</style>

