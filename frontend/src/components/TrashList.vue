<script setup lang="ts">
import { storeToRefs } from 'pinia'
import { ElMessage } from 'element-plus/es/components/message/index'
import { Close, Delete, RefreshLeft } from '@element-plus/icons-vue'
import { confirmAction } from '@/composables/useConfirm'
import { showContextMenu } from '@/composables/useContextMenu'
import { useWorkspaceStore } from '@/stores/workspace'
import type { NoteSummary } from '@/types/api'

const workspace = useWorkspaceStore()
const { trashNotes, trashLoading, trashTotal } = storeToRefs(workspace)
const emit = defineEmits<{ close: []; restored: [] }>()

async function restore(note: NoteSummary) {
  try {
    await workspace.restoreFromTrash(note.id)
    emit('restored')
    await workspace.openNote(note.id)
    ElMessage.success('已恢复笔记')
  } catch {
    // http.ts 已统一提示错误，这里只阻止 Vue 事件处理器抛未处理异常。
  }
}

async function purge(note: NoteSummary) {
  const confirmed = await confirmAction({
    title: '彻底删除',
    message: `彻底删除「${note.title || '未命名笔记'}」吗？此操作不可恢复。`,
    confirmText: '彻底删除',
    tone: 'danger',
  })
  if (!confirmed) return
  try {
    await workspace.purgeFromTrash(note.id)
    ElMessage.success('已彻底删除')
  } catch {
    // http.ts 已统一提示错误，这里只阻止 Vue 事件处理器抛未处理异常。
  }
}

function openContextMenu(note: NoteSummary, event: MouseEvent) {
  showContextMenu(event, [
    {
      id: 'restore',
      label: '恢复页面',
      icon: RefreshLeft,
      action: () => restore(note),
    },
    {
      id: 'purge',
      label: '彻底删除',
      icon: Delete,
      danger: true,
      action: () => purge(note),
    },
  ])
}

function formatDate(value: string | null) {
  return value ? value.replace('T', ' ').slice(0, 16) : ''
}
</script>

<template>
  <section class="trash-list">
    <header class="trash-list__header">
      <div>
        <h2>回收站</h2>
        <p>{{ trashTotal }} 个已删除页面</p>
      </div>
      <button type="button" class="icon-action" aria-label="关闭回收站" @click="emit('close')">
        <el-icon><Close /></el-icon>
      </button>
    </header>

    <div v-loading="trashLoading" class="trash-list__body lb-scroll">
      <div v-if="!trashLoading && trashNotes.length === 0" class="trash-empty">
        <strong>回收站为空</strong>
        <p>删除的页面会暂时保存在这里。</p>
      </div>
      <article v-for="note in trashNotes" :key="note.id" class="trash-card" @contextmenu="openContextMenu(note, $event)">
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
    </div>
  </section>
</template>

<style scoped>
.trash-list {
  display: flex;
  flex-direction: column;
  height: 100%;
  border: 1px solid var(--lb-border-light);
  border-radius: 22px;
  background: var(--lb-floating-panel-bg);
  -webkit-backdrop-filter: var(--lb-floating-panel-blur);
  backdrop-filter: var(--lb-floating-panel-blur);
  box-shadow: var(--lb-floating-panel-shadow);
  overflow: hidden;
  contain: layout;
}

.trash-list__header {
  min-height: 66px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 20px;
  border-bottom: 1px solid rgba(15, 23, 42, 0.06);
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
  width: 32px;
  height: 32px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
}

.icon-action:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.trash-list__body {
  flex: 1;
  min-height: 0;
  padding: 12px;
}

.trash-empty {
  display: grid;
  place-items: center;
  align-content: center;
  min-height: 180px;
  border-radius: 14px;
  color: var(--lb-text-muted);
  text-align: center;
}

.trash-empty strong {
  color: var(--lb-text-strong);
  font-size: 14px;
  font-weight: 600;
}

.trash-empty p {
  margin: 6px 0 0;
  color: var(--lb-text-faint);
  font-size: 12px;
}

.trash-card {
  padding: 12px;
  border: 1px solid transparent;
  border-radius: var(--lb-radius-sm);
  background: transparent;
}

.trash-card:hover {
  background: var(--lb-surface-hover);
}

.trash-card + .trash-card {
  margin-top: 8px;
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
  gap: 8px;
  margin-top: 12px;
}

.plain-action {
  min-height: 30px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 0 8px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface-hover);
  color: var(--lb-text);
  cursor: pointer;
}

.plain-action:hover {
  background: var(--lb-surface-pressed);
}

.plain-action--danger {
  color: var(--lb-danger);
}
</style>

