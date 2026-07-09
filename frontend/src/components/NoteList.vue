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
import { formatDate } from '@/utils/formatTime'
import type { NoteSummary } from '@/types/api'

const workspace = useWorkspaceStore()
const { notes, notesLoading, activeNoteId, noteTotal } = storeToRefs(workspace)

const title = computed(() => {
  if (workspace.activeTagId) {
    const tag = workspace.tags.find((item) => item.id === workspace.activeTagId)
    return tag ? `# ${tag.name}` : '标签'
  }
  if (workspace.activeFolderId) {
    const folder = findFolderName(workspace.activeFolderId)
    return folder ?? '文件夹笔记'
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

function handleCreate() {
  runAsyncAction(async () => {
    await workspace.createNote()
    ElMessage.success('已新建页面')
  }, '新建页面失败')
}

async function moveToTrash(note: NoteSummary) {
  const confirmed = await confirmAction({
    title: '移入回收站',
    message: `确定将「${note.title || '未命名笔记'}」移入回收站吗？`,
    confirmText: '移入回收站',
    tone: 'danger',
  })
  if (!confirmed) return
  await workspace.moveNoteToTrash(note.id)
  ElMessage.success('已移入回收站')
}

function handleDelete(note: NoteSummary, event: Event) {
  event.stopPropagation()
  runAsyncAction(() => moveToTrash(note), '移入回收站失败')
}

function handlePin(note: NoteSummary, event: Event) {
  event.stopPropagation()
  runAsyncAction(() => togglePin(note), '置顶状态更新失败')
}

async function togglePin(note: NoteSummary) {
  const nextPinned = !note.pinned
  await pinNote(note.id, nextPinned)
  if (workspace.activeNoteId === note.id && workspace.activeNote) {
    workspace.activeNote.pinned = nextPinned
  }
  await workspace.loadNotes(false, { activate: false })
}

function openContextMenu(note: NoteSummary, event: MouseEvent) {
  showContextMenu(event, [
    {
      id: 'open',
      label: '打开页面',
      hint: note.title || '未命名笔记',
      icon: Document,
      action: () => workspace.openNote(note.id),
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

function openNote(noteId: number) {
  runAsyncAction(() => workspace.openNote(noteId), '笔记打开失败')
}

</script>

<template>
  <section class="note-list">
    <header class="note-list__header">
      <div>
        <h2>{{ title }}</h2>
        <p>{{ noteTotal }} 个页面</p>
      </div>
      <button type="button" class="icon-button" aria-label="新建笔记" @click="handleCreate">
        <el-icon><Plus /></el-icon>
      </button>
    </header>

    <div v-loading="notesLoading" class="note-list__body lb-scroll">
      <div v-if="!notesLoading && notes.length === 0" class="note-list__empty">
        <strong>暂无页面</strong>
        <p>新建一个页面开始记录。</p>
      </div>
      <article
        v-for="note in notes"
        :key="note.id"
        class="note-card"
        :class="{ 'note-card--active': note.id === activeNoteId }"
        @click="openNote(note.id)"
        @contextmenu="openContextMenu(note, $event)"
      >
        <div class="note-card__head">
          <el-icon class="note-card__doc"><Document /></el-icon>
          <h3>{{ note.title || '未命名笔记' }}</h3>
          <button
            type="button"
            class="note-card__pin"
            :aria-label="note.pinned ? '取消置顶' : '置顶'"
            @click="handlePin(note, $event)"
          >
            <el-icon>
              <StarFilled v-if="note.pinned" />
              <Star v-else />
            </el-icon>
          </button>
        </div>

        <div class="note-card__meta">
          <span>{{ formatDate(note.updatedAt) }}</span>
          <span v-if="note.parentId">子页面</span>
        </div>

        <div v-if="note.tags.length" class="note-card__tags">
          <span v-for="tag in note.tags" :key="tag.id" class="tag-pill">
            {{ tag.name }}
          </span>
        </div>

        <button type="button" class="note-card__delete" @click="handleDelete(note, $event)">
          移入回收站
        </button>
      </article>
    </div>
  </section>
</template>

<style scoped>
.note-list {
  display: flex;
  flex-direction: column;
  min-width: 0;
  height: 100%;
  background: var(--lb-panel-bg);
}

.note-list__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 66px;
  padding: 14px 14px 12px;
  border-bottom: 1px solid var(--lb-border);
}

.note-list__header h2 {
  margin: 0;
  color: var(--lb-text-strong);
  font-size: 16px;
  line-height: 1.3;
}

.note-list__header p {
  margin: 4px 0 0;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.icon-button {
  width: 34px;
  height: 34px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-text-strong);
  color: #fff;
  cursor: pointer;
}

.note-list__body {
  flex: 1;
  min-height: 0;
  padding: 10px;
}

.note-list__empty {
  display: grid;
  place-items: center;
  align-content: center;
  min-height: 180px;
  border-radius: var(--lb-radius-md);
  color: var(--lb-text-muted);
  text-align: center;
}

.note-list__empty strong {
  color: var(--lb-text-strong);
  font-size: 14px;
  font-weight: 600;
}

.note-list__empty p {
  margin: 6px 0 0;
  color: var(--lb-text-faint);
  font-size: 12px;
}

.note-card {
  position: relative;
  padding: 10px 10px 9px;
  border: 1px solid transparent;
  border-radius: var(--lb-radius-sm);
  cursor: pointer;
  transition:
    background-color 0.15s ease,
    border-color 0.15s ease;
}

.note-card + .note-card {
  margin-top: 6px;
}

.note-card:hover {
  background: var(--lb-surface-hover);
}

.note-card--active {
  background: var(--lb-surface-active);
  border-color: transparent;
}

.note-card__head {
  display: grid;
  grid-template-columns: 18px minmax(0, 1fr) 28px;
  align-items: center;
  gap: 6px;
}

.note-card__doc {
  color: var(--lb-text-muted);
}

.note-card h3 {
  margin: 0;
  overflow: hidden;
  color: var(--lb-text-strong);
  font-size: 14px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.note-card__pin,
.note-card__delete {
  border: 0;
  background: transparent;
  cursor: pointer;
}

.note-card__pin {
  width: 28px;
  height: 28px;
  border-radius: var(--lb-radius-sm);
  color: var(--lb-text-muted);
}

.note-card__pin:hover {
  background: var(--lb-surface-pressed);
  color: var(--lb-warning);
}

.note-card__meta {
  display: flex;
  gap: 8px;
  margin-top: 6px;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.note-card__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-top: 8px;
}

.tag-pill {
  max-width: 100%;
  padding: 2px 6px;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-chip-bg);
  color: var(--lb-text-muted);
  font-size: 11px;
}

.note-card__delete {
  display: inline-flex;
  visibility: hidden;
  opacity: 0;
  margin-top: 8px;
  padding: 0;
  color: var(--lb-danger);
  font-size: 12px;
  transition: opacity 0.15s ease;
}

.note-card:hover .note-card__delete {
  visibility: visible;
  opacity: 1;
}
</style>
