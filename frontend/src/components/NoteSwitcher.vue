<script setup lang="ts">
import { computed } from 'vue'
import { storeToRefs } from 'pinia'
import { ElMessage } from 'element-plus/es/components/message/index'
import { Delete, Document, Plus, Star, StarFilled } from '@element-plus/icons-vue'
import { pinNote } from '@/api/note'
import { confirmAction } from '@/composables/useConfirm'
import { showContextMenu } from '@/composables/useContextMenu'
import { useWorkspaceStore } from '@/stores/workspace'
import { runAsyncAction } from '@/utils/asyncAction'
import type { NoteSummary } from '@/types/api'

const emit = defineEmits<{ close: [] }>()

const workspace = useWorkspaceStore()
const { notes, notesLoading, activeNoteId, noteTotal } = storeToRefs(workspace)

const title = computed(() => {
  if (workspace.activeTagId) {
    const tag = workspace.tags.find((item) => item.id === workspace.activeTagId)
    return tag ? `# ${tag.name}` : '标签'
  }
  if (workspace.activeFolderId) {
    return findFolderName(workspace.activeFolderId) ?? '文件夹笔记'
  }
  return '全部笔记'
})

function findFolderName(folderId: number): string | null {
  const stack = [...workspace.folders]
  while (stack.length) {
    const current = stack.shift()
    if (!current) continue
    if (current.id === folderId) return current.name
    stack.push(...(current.children ?? []))
  }
  return null
}

function createNote() {
  runAsyncAction(async () => {
    await workspace.createNote()
    emit('close')
    ElMessage.success('已新建页面')
  }, '新建页面失败')
}

function openNote(noteId: number) {
  runAsyncAction(async () => {
    await workspace.openNote(noteId)
    emit('close')
  }, '笔记打开失败')
}

function togglePin(note: NoteSummary, event?: Event) {
  event?.stopPropagation()
  runAsyncAction(async () => {
    const nextPinned = !note.pinned
    await pinNote(note.id, nextPinned)
    if (workspace.activeNoteId === note.id && workspace.activeNote) {
      workspace.activeNote.pinned = nextPinned
    }
    await workspace.loadNotes(false, { activate: false })
  }, '置顶状态更新失败')
}

function moveToTrash(note: NoteSummary, event?: Event) {
  event?.stopPropagation()
  runAsyncAction(async () => {
    const confirmed = await confirmAction({
      title: '移入回收站',
      message: `确定将「${note.title || '未命名笔记'}」移入回收站吗？`,
      confirmText: '移入回收站',
      tone: 'danger',
    })
    if (!confirmed) return
    await workspace.moveNoteToTrash(note.id)
    ElMessage.success('已移入回收站')
  }, '移入回收站失败')
}

function openContextMenu(note: NoteSummary, event: MouseEvent) {
  showContextMenu(event, [
    {
      id: 'open',
      label: '打开页面',
      hint: note.title || '未命名笔记',
      icon: Document,
      action: () => openNote(note.id),
    },
    {
      id: 'pin',
      label: note.pinned ? '取消置顶' : '置顶',
      icon: note.pinned ? Star : StarFilled,
      action: () => togglePin(note),
    },
    { id: 'sep-delete', separator: true },
    {
      id: 'trash',
      label: '移入回收站',
      icon: Delete,
      danger: true,
      action: () => moveToTrash(note),
    },
  ])
}

function formatDate(value: string) {
  return value ? value.replace('T', ' ').slice(0, 16) : ''
}
</script>

<template>
  <section class="note-switcher" aria-label="全部笔记">
    <header class="switcher-head">
      <div>
        <h2>{{ title }}</h2>
        <p>{{ noteTotal }} 个页面</p>
      </div>
      <button type="button" class="switcher-create" aria-label="新建笔记" @click="createNote">
        <el-icon><Plus /></el-icon>
      </button>
    </header>

    <div v-loading="notesLoading" class="switcher-body lb-scroll">
      <div v-if="!notesLoading && notes.length === 0" class="switcher-empty">
        暂无笔记
      </div>

      <article
        v-for="note in notes"
        :key="note.id"
        class="switcher-row"
        :class="{ 'switcher-row--active': note.id === activeNoteId }"
        @click="openNote(note.id)"
        @contextmenu="openContextMenu(note, $event)"
      >
        <el-icon class="switcher-row__icon"><Document /></el-icon>
        <div class="switcher-row__main">
          <h3>{{ note.title || '未命名笔记' }}</h3>
          <p>{{ formatDate(note.updatedAt) }}<span v-if="note.parentId"> · 子页面</span></p>
        </div>
        <button
          type="button"
          class="switcher-row__pin"
          :aria-label="note.pinned ? '取消置顶' : '置顶'"
          @click="togglePin(note, $event)"
        >
          <el-icon>
            <StarFilled v-if="note.pinned" />
            <Star v-else />
          </el-icon>
        </button>
        <button type="button" class="switcher-row__trash" aria-label="移入回收站" @click="moveToTrash(note, $event)">
          <el-icon><Delete /></el-icon>
        </button>
      </article>
    </div>
  </section>
</template>

<style scoped>
.note-switcher {
  width: min(420px, calc(100vw - var(--lb-sidebar-width) - 36px));
  max-height: min(520px, calc(100vh - 84px));
  display: flex;
  flex-direction: column;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-glass-bg);
  -webkit-backdrop-filter: var(--lb-glass-blur);
  backdrop-filter: var(--lb-glass-blur);
  box-shadow: var(--lb-shadow-popover);
  overflow: hidden;
  contain: layout;
}

.switcher-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  min-height: 58px;
  padding: 12px 12px 10px;
  border-bottom: 1px solid var(--lb-border);
}

.switcher-head h2,
.switcher-head p,
.switcher-row h3,
.switcher-row p {
  margin: 0;
}

.switcher-head h2 {
  color: var(--lb-text-strong);
  font-size: 14px;
  font-weight: 700;
}

.switcher-head p {
  margin-top: 3px;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.switcher-create {
  width: 32px;
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: var(--lb-text-strong);
  color: #fff;
  cursor: pointer;
}

.switcher-body {
  min-height: 100px;
  padding: 6px;
  overflow-y: auto;
}

.switcher-empty {
  padding: 24px 12px;
  color: var(--lb-text-faint);
  font-size: 13px;
  text-align: center;
}

.switcher-row {
  display: grid;
  grid-template-columns: 20px minmax(0, 1fr) 28px 28px;
  align-items: center;
  gap: 7px;
  min-height: 42px;
  padding: 6px 6px 6px 8px;
  border-radius: var(--lb-radius-md);
  cursor: pointer;
  transition:
    background-color 0.12s ease,
    color 0.12s ease;
}

.switcher-row:hover {
  background: var(--lb-surface-hover);
}

.switcher-row--active {
  background: var(--lb-surface-active);
}

.switcher-row__icon {
  color: var(--lb-text-muted);
}

.switcher-row__main {
  min-width: 0;
}

.switcher-row h3 {
  overflow: hidden;
  color: var(--lb-text-strong);
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.switcher-row p {
  margin-top: 2px;
  overflow: hidden;
  color: var(--lb-text-muted);
  font-size: 11px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.switcher-row__pin,
.switcher-row__trash {
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
  opacity: 0;
}

.switcher-row:hover .switcher-row__pin,
.switcher-row:hover .switcher-row__trash,
.switcher-row__pin:focus-visible,
.switcher-row__trash:focus-visible,
.switcher-row--active .switcher-row__pin {
  opacity: 1;
}

.switcher-row__pin:hover {
  background: var(--lb-surface-pressed);
  color: var(--lb-warning);
}

.switcher-row__trash:hover {
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
}

@media (max-width: 860px) {
  .note-switcher {
    width: min(380px, calc(100vw - 232px - 36px));
  }
}
</style>
