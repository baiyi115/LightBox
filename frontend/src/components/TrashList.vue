<script setup lang="ts">
import { storeToRefs } from 'pinia'
import { ElMessage } from 'element-plus/es/components/message/index'
import { Close, Delete, RefreshLeft } from '@element-plus/icons-vue'
import { confirmAction } from '@/composables/useConfirm'
import { useWorkspaceStore } from '@/stores/workspace'
import { runAsyncAction } from '@/utils/asyncAction'
import { formatDate } from '@/utils/formatTime'
import type { NoteSummary } from '@/types/api'

const workspace = useWorkspaceStore()
const { trashNotes, trashLoading, trashTotal, trashHasMore } = storeToRefs(workspace)
const emit = defineEmits<{ close: []; restored: [] }>()

function restore(note: NoteSummary) {
  runAsyncAction(async () => {
    await workspace.restoreFromTrash(note.id)
    emit('restored')
    await workspace.openNote(note.id)
    ElMessage.success('已恢复笔记')
  }, '恢复笔记失败')
}

function purge(note: NoteSummary) {
  runAsyncAction(async () => {
    const confirmed = await confirmAction({
      title: '彻底删除',
      message: `彻底删除「${note.title || '未命名笔记'}」吗？此操作不可恢复。`,
      confirmText: '彻底删除',
      tone: 'danger',
    })
    if (!confirmed) return
    await workspace.purgeFromTrash(note.id)
    ElMessage.success('已彻底删除')
  }, '彻底删除失败')
}

function loadMore() {
  runAsyncAction(() => workspace.loadMoreTrash(), '加载更多回收站笔记失败')
}

</script>

<template>
  <section class="trash-list">
    <header class="trash-list__header lb-side-panel-header">
      <div>
        <h2>回收站</h2>
        <p>{{ trashTotal }} 个已删除页面</p>
      </div>
      <button type="button" class="icon-action lb-side-panel-icon" aria-label="关闭回收站" @click="emit('close')">
        <el-icon><Close /></el-icon>
      </button>
    </header>

    <div v-loading="trashLoading" class="trash-list__body lb-scroll">
      <div v-if="!trashLoading && trashNotes.length === 0" class="trash-empty lb-empty-state">
        <strong>回收站为空</strong>
        <p>删除的页面会暂时保存在这里。</p>
      </div>
      <article v-for="note in trashNotes" :key="note.id" class="trash-card">
        <div class="trash-card__main">
          <h3>{{ note.title || '未命名笔记' }}</h3>
          <p>删除于 {{ formatDate(note.deletedAt) }}</p>
        </div>
        <div class="trash-card__actions">
          <button type="button" class="plain-action" @click="restore(note)">
            <el-icon><RefreshLeft /></el-icon>
            恢复
          </button>
          <button type="button" class="plain-action plain-action--danger" @click="purge(note)">
            <el-icon><Delete /></el-icon>
            彻底删除
          </button>
        </div>
      </article>

      <button
        v-if="trashHasMore"
        type="button"
        class="trash-more"
        :disabled="trashLoading"
        @click="loadMore"
      >
        加载更多<span>（已显示 {{ trashNotes.length }} / {{ trashTotal }}）</span>
      </button>
    </div>
  </section>
</template>

<style scoped>
.trash-list {
  display: flex;
  flex-direction: column;
  height: 100%;
  border: 0;
  border-radius: 0;
  background: var(--lb-surface);
  overflow: hidden;
  contain: layout;
}

.trash-list__header {
  min-height: 58px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 16px;
  border-bottom: 1px solid var(--lb-border-soft);
}

.trash-list__header h2 {
  margin: 0;
  color: var(--lb-text-strong);
  font-size: 16px;
}

.trash-list__header p {
  margin: 4px 0 0;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.icon-action {
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 0;
  border-radius: var(--lb-radius-lg);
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

.trash-list__body {
  flex: 1;
  min-height: 0;
  padding: 10px;
}

.trash-empty {
  min-height: 180px;
}

.trash-card {
  padding: 10px;
  border: 1px solid transparent;
  border-radius: var(--lb-radius-lg);
  background: transparent;
  transition: background-color var(--lb-motion-fast);
}

.trash-card:hover {
  background: var(--lb-surface-hover);
}

.trash-card + .trash-card {
  margin-top: 6px;
}

.trash-card__main h3 {
  margin: 0;
  color: var(--lb-text-strong);
  font-size: 14px;
}

.trash-card__main p {
  margin: 6px 0 0;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.trash-card__actions {
  display: flex;
  gap: 6px;
  margin-top: 9px;
  opacity: 0;
  transition: opacity var(--lb-motion-fast);
}

.trash-card:hover .trash-card__actions,
.trash-card:focus-within .trash-card__actions {
  opacity: 1;
}

@media (hover: none) {
  .trash-card__actions {
    opacity: 1;
  }
}

.trash-more {
  width: 100%;
  min-height: 34px;
  margin-top: 8px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
  font-size: 12px;
  transition:
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast);
}

.trash-more span {
  color: var(--lb-text-faint);
}

.trash-more:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.trash-more:disabled {
  cursor: default;
  opacity: 0.6;
}

.plain-action {
  min-height: 32px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 0 9px;
  border: 0;
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface-hover);
  color: var(--lb-text);
  cursor: pointer;
  font-size: 13px;
  line-height: 1;
  transition:
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.plain-action .el-icon {
  font-size: 15px;
}

.plain-action:hover {
  background: var(--lb-surface-pressed);
}

.plain-action:active {
  transform: scale(0.97);
}

.plain-action--danger {
  background: transparent;
  color: var(--lb-danger);
}

.plain-action--danger:hover {
  background: var(--lb-danger-soft);
}
</style>
