<script setup lang="ts">
import { computed } from 'vue'
import { storeToRefs } from 'pinia'
import {
  Clock,
  CopyDocument,
  List,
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

const emit = defineEmits<{
  notes: []
  share: []
  inspector: []
  history: []
}>()

const workspace = useWorkspaceStore()
const { activeNote, activeShare, shareLoading } = storeToRefs(workspace)

const title = computed(() => activeNote.value?.title || '未命名笔记')
const updatedAt = computed(() => formatTime(activeNote.value?.updatedAt))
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

function formatTime(value?: string | null) {
  return value ? value.replace('T', ' ').slice(5, 16) : '尚未编辑'
}
</script>

<template>
  <header class="document-toolbar">
    <div class="toolbar-left">
      <button type="button" class="toolbar-icon toolbar-list-button" aria-label="打开笔记列表" @click="emit('notes')">
        <el-icon><List /></el-icon>
      </button>
      <div class="toolbar-title" :title="title">{{ title }}</div>
      <button
        v-if="publicShareUrl"
        type="button"
        class="share-status toolbar-share-status"
        :class="{ 'share-status--public': publicShareUrl }"
        @click="emit('share')"
      >
        已公开分享
      </button>
    </div>

    <div class="toolbar-right">
      <span class="edited-time">已保存 · {{ updatedAt }}</span>
      <button
        type="button"
        class="toolbar-button toolbar-share-button"
        :disabled="!activeNote || shareLoading"
        @click="emit('share')"
      >
        <el-icon><Share /></el-icon>
        分享
      </button>
      <button
        type="button"
        class="toolbar-icon"
        :disabled="!publicShareUrl"
        aria-label="复制分享链接"
        @click="copyShareLink"
      >
        <el-icon><CopyDocument /></el-icon>
      </button>
      <button
        type="button"
        class="toolbar-icon"
        :disabled="!activeNote"
        :aria-label="activeNote?.pinned ? '取消收藏' : '收藏'"
        @click="togglePin"
      >
        <el-icon>
          <StarFilled v-if="activeNote?.pinned" />
          <Star v-else />
        </el-icon>
      </button>

      <button
        type="button"
        class="toolbar-button toolbar-button--subtle toolbar-inspector-button"
        :disabled="!activeNote"
        @click="emit('inspector')"
      >
        <el-icon><Operation /></el-icon>
        <span>属性</span>
      </button>
      <button
        type="button"
        class="toolbar-button toolbar-button--subtle toolbar-history-button"
        :disabled="!activeNote"
        @click="emit('history')"
      >
        <el-icon><Clock /></el-icon>
        <span>历史</span>
      </button>
    </div>
  </header>
</template>

<style scoped>
.document-toolbar {
  height: 56px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 0 18px;
  border-bottom: 1px solid var(--lb-border);
  background: color-mix(in srgb, var(--lb-editor-bg) 96%, transparent);
  color: var(--lb-text);
}

.toolbar-left,
.toolbar-right {
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8px;
}

.toolbar-left {
  flex: 1;
}

.toolbar-title {
  max-width: min(42vw, 460px);
  overflow: hidden;
  color: var(--lb-text-strong);
  font-size: 14px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.share-status,
.edited-time {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--lb-text-muted);
  font-size: 12px;
  white-space: nowrap;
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
.toolbar-button {
  height: 28px;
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
  width: 28px;
}

.toolbar-button {
  padding: 0 8px;
  color: var(--lb-text);
}

.toolbar-share-button {
  max-width: 76px;
}

.toolbar-button--subtle {
  color: var(--lb-text-muted);
}

.toolbar-icon:hover,
.toolbar-button:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.toolbar-button {
  border: 1px solid transparent;
}

.toolbar-button:hover {
  border-color: var(--lb-border);
}

.toolbar-icon:disabled,
.toolbar-button:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

@media (max-width: 760px) {
  .edited-time,
  .share-status {
    display: none;
  }

  .toolbar-button span {
    display: none;
  }
}
</style>
