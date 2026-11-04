<script setup lang="ts">
import { computed } from 'vue'
import { storeToRefs } from 'pinia'
import { ElMessage } from 'element-plus/es/components/message/index'
import { Delete, Document, Plus, Star, StarFilled } from '@element-plus/icons-vue'
import { showUndoToast } from '@/composables/useUndoToast'
import { useWorkspaceStore } from '@/stores/workspace'
import { runAsyncAction } from '@/utils/asyncAction'
import type { NoteSummary } from '@/types/api'
import { formatTime } from '@/utils/formatTime'
import { displayNoteTitle } from '@/utils/noteTitle'

const emit = defineEmits<{ close: [] }>()

const workspace = useWorkspaceStore()
const { notes, notesLoading, activeNoteId, noteTotal, notesHasMore } = storeToRefs(workspace)

const title = computed(() => {
  if (workspace.activeTagId) {
    const tag = workspace.tags.find((item) => item.id === workspace.activeTagId)
    return tag ? `# ${tag.name}` : '标签'
  }
  return '全部笔记'
})

function noteDisplayTitle(title?: string | null) {
  return displayNoteTitle(title, '未命名笔记')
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
  runAsyncAction(() => workspace.toggleNotePinned(note.id, !note.pinned), '置顶状态更新失败')
}

function moveToTrash(note: NoteSummary, event?: Event) {
  event?.stopPropagation()
  runAsyncAction(async () => {
    await workspace.moveNoteToTrash(note.id)
    showUndoToast({
      message: `“${noteDisplayTitle(note.title)}”已移入回收站`,
      undo: () => workspace.restoreFromTrash(note.id),
    })
  }, '移入回收站失败')
}

function loadMore() {
  runAsyncAction(() => workspace.loadMoreNotes(), '加载更多笔记失败')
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
      <div v-if="!notesLoading && notes.length === 0" class="switcher-empty lb-empty-state lb-empty-state--compact">
        <strong>暂无笔记</strong>
        <p>新建一个页面开始记录。</p>
      </div>

      <article
        v-for="note in notes"
        :key="note.id"
        class="switcher-row"
        :class="{ 'switcher-row--active': note.id === activeNoteId }"
        @click="openNote(note.id)"
      >
        <span class="switcher-row__icon" aria-hidden="true">
          <span v-if="note.icon">{{ note.icon }}</span>
          <el-icon v-else><Document /></el-icon>
        </span>
        <div class="switcher-row__main">
          <h3 class="note-title">{{ noteDisplayTitle(note.title) }}</h3>
          <p>{{ formatTime(note.updatedAt) }}<span v-if="note.parentId"> · 子页面</span></p>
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

      <button
        v-if="notesHasMore"
        type="button"
        class="switcher-more"
        :disabled="notesLoading"
        @click="loadMore"
      >
        加载更多<span>（已显示 {{ notes.length }} / {{ noteTotal }}）</span>
      </button>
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
  background: var(--lb-surface);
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
  width: 36px;
  height: 36px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: var(--lb-inverse-bg);
  color: var(--lb-inverse-text);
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

.switcher-more {
  width: calc(100% - 12px);
  min-height: 32px;
  margin: 6px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
  font-size: 12px;
  transition:
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast);
}

.switcher-more span {
  color: var(--lb-text-faint);
}

.switcher-more:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.switcher-more:disabled {
  cursor: default;
  opacity: 0.6;
}

.switcher-row {
  position: relative;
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
  background: color-mix(in srgb, var(--lb-accent) 8%, var(--lb-surface-active));
}

.switcher-row--active::before {
  content: "";
  position: absolute;
  left: 2px;
  top: 10px;
  bottom: 10px;
  width: 2px;
  border-radius: 999px;
  background: var(--lb-accent);
}

.switcher-row__icon {
  width: 18px;
  height: 18px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: var(--lb-text-muted);
  font-size: 15px;
  line-height: 1;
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
.switcher-row:focus-within .switcher-row__pin,
.switcher-row:focus-within .switcher-row__trash,
.switcher-row__pin:focus-visible,
.switcher-row__trash:focus-visible {
  opacity: 1;
}

@media (hover: none) {
  .switcher-row__pin,
  .switcher-row__trash {
    opacity: 1;
  }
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

.note-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
</style>
