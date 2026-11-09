<script setup lang="ts">
import { computed, ref } from 'vue'
import { ChevronDown, ChevronRight, Ellipsis, FileText, Plus } from '@lucide/vue'
import type { NoteTreeNode } from '@/types/api'
import type { PageDropPosition, PageTreeNavigation } from '@/utils/noteTree'
import { isComposingKey } from '@/utils/keyboard'
import { displayNoteTitle } from '@/utils/noteTitle'

defineOptions({ name: 'PageTreeItem' })

const props = defineProps<{
  node: NoteTreeNode
  depth: number
  activeNoteId: number | null
  expandedIds: Set<number>
  renamingId: number | null
  renameDraft: string
  draggingId: number | null
  /** The one row that owns the tree's single Tab stop (roving tabindex). */
  focusedId: number | null
}>()

const emit = defineEmits<{
  select: [noteId: number]
  create: [parentId: number]
  toggle: [noteId: number]
  context: [node: NoteTreeNode, event: MouseEvent]
  renameInput: [value: string]
  renameConfirm: [noteId: number]
  renameCancel: []
  dragStart: [noteId: number]
  dragEnd: []
  drop: [node: NoteTreeNode, position: PageDropPosition]
  navigate: [noteId: number, action: PageTreeNavigation]
  rowFocus: [noteId: number]
}>()

const hasChildren = computed(() => props.node.children.length > 0)
const expanded = computed(() => props.expandedIds.has(props.node.id))
const editing = computed(() => props.renamingId === props.node.id)
const displayTitle = computed(() => displayNoteTitle(props.node.title))
const dropPosition = ref<PageDropPosition | null>(null)
const vFocus = {
  mounted(element: HTMLInputElement) {
    element.focus()
    element.select()
  },
}

function onRowKeydown(event: KeyboardEvent) {
  if (editing.value) return
  if (event.key === 'Enter') {
    emit('select', props.node.id)
  } else if (event.key === 'ArrowRight') {
    event.preventDefault()
    if (hasChildren.value && !expanded.value) emit('toggle', props.node.id)
    else if (hasChildren.value) emit('navigate', props.node.id, 'firstChild')
  } else if (event.key === 'ArrowLeft') {
    event.preventDefault()
    if (hasChildren.value && expanded.value) emit('toggle', props.node.id)
    else emit('navigate', props.node.id, 'parent')
  } else if (event.key === 'ArrowDown') {
    event.preventDefault()
    emit('navigate', props.node.id, 'next')
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    emit('navigate', props.node.id, 'previous')
  } else if (event.key === 'Home') {
    event.preventDefault()
    emit('navigate', props.node.id, 'first')
  } else if (event.key === 'End') {
    event.preventDefault()
    emit('navigate', props.node.id, 'last')
  }
}

// The rename input owns Enter/Escape while an IME is composing: those keys
// commit or dismiss a candidate, not the rename.
function onRenameEnter(event: KeyboardEvent) {
  if (isComposingKey(event)) return
  event.stopPropagation()
  emit('renameConfirm', props.node.id)
}

function onRenameEscape(event: KeyboardEvent) {
  if (isComposingKey(event)) return
  event.stopPropagation()
  emit('renameCancel')
}

function onDragStart(event: DragEvent) {
  if (editing.value) {
    event.preventDefault()
    return
  }
  event.dataTransfer?.setData('text/plain', String(props.node.id))
  if (event.dataTransfer) event.dataTransfer.effectAllowed = 'move'
  emit('dragStart', props.node.id)
}

function onDragOver(event: DragEvent) {
  if (props.draggingId == null || props.draggingId === props.node.id) return
  event.preventDefault()
  if (event.dataTransfer) event.dataTransfer.dropEffect = 'move'
  const rect = (event.currentTarget as HTMLElement).getBoundingClientRect()
  const ratio = (event.clientY - rect.top) / rect.height
  dropPosition.value = ratio < 0.28 ? 'before' : ratio > 0.72 ? 'after' : 'inside'
}

function onDragLeave() {
  dropPosition.value = null
}

function onDrop(event: DragEvent) {
  event.preventDefault()
  const position = dropPosition.value
  dropPosition.value = null
  if (position) emit('drop', props.node, position)
}

function onDragEnd() {
  dropPosition.value = null
  emit('dragEnd')
}
</script>

<template>
  <div class="page-tree-item">
    <div
      class="page-row"
      :class="{
        'page-row--active': activeNoteId === node.id,
        'page-row--dragging': draggingId === node.id,
        'page-row--drop-before': dropPosition === 'before',
        'page-row--drop-inside': dropPosition === 'inside',
        'page-row--drop-after': dropPosition === 'after',
      }"
      :style="{ paddingLeft: `${8 + depth * 14}px` }"
      :draggable="editing ? 'false' : 'true'"
      role="treeitem"
      :aria-expanded="hasChildren ? expanded : undefined"
      :aria-selected="activeNoteId === node.id"
      :data-page-id="node.id"
      :tabindex="focusedId === node.id ? 0 : -1"
      @focus="emit('rowFocus', node.id)"
      @click="emit('select', node.id)"
      @contextmenu.prevent.stop="emit('context', node, $event)"
      @keydown="onRowKeydown"
      @dragstart.stop="onDragStart"
      @dragover.stop="onDragOver"
      @dragleave.stop="onDragLeave"
      @drop.stop="onDrop"
      @dragend.stop="onDragEnd"
    >
      <button
        v-if="hasChildren"
        class="page-row__toggle"
        type="button"
        :aria-label="expanded ? '折叠页面' : '展开页面'"
        @click.stop="emit('toggle', node.id)"
      >
        <ChevronDown v-if="expanded" :size="14" />
        <ChevronRight v-else :size="14" />
      </button>
      <span v-else class="page-row__toggle page-row__toggle--placeholder" aria-hidden="true" />
      <span class="page-row__icon" :class="{ 'page-row__icon--emoji': node.icon }" aria-hidden="true">
        <span v-if="node.icon">{{ node.icon }}</span>
        <FileText v-else :size="15" />
      </span>
      <input
        v-if="editing"
        v-focus
        class="page-row__rename"
        name="page-title"
        autocomplete="off"
        :value="renameDraft"
        aria-label="页面标题"
        @click.stop
        @input="emit('renameInput', ($event.target as HTMLInputElement).value)"
        @keydown.enter="onRenameEnter"
        @keydown.esc="onRenameEscape"
        @blur="emit('renameConfirm', node.id)"
      />
      <span v-else class="page-row__title">{{ displayTitle }}</span>
      <button
        class="page-row__action"
        type="button"
        aria-label="新建子页面"
        title="新建子页面"
        @click.stop="emit('create', node.id)"
      >
        <Plus :size="14" />
      </button>
      <button
        class="page-row__menu"
        type="button"
        aria-label="页面选项"
        title="页面选项"
        @click.stop="emit('context', node, $event)"
      >
        <Ellipsis :size="16" />
      </button>
    </div>

    <div v-if="expanded" role="group">
      <PageTreeItem
        v-for="child in node.children"
        :key="child.id"
        :node="child"
        :depth="depth + 1"
        :active-note-id="activeNoteId"
        :expanded-ids="expandedIds"
        :renaming-id="renamingId"
        :rename-draft="renameDraft"
        :dragging-id="draggingId"
        :focused-id="focusedId"
        @select="(id) => emit('select', id)"
        @create="(id) => emit('create', id)"
        @toggle="(id) => emit('toggle', id)"
        @context="(child, event) => emit('context', child, event)"
        @rename-input="(value) => emit('renameInput', value)"
        @rename-confirm="(id) => emit('renameConfirm', id)"
        @rename-cancel="emit('renameCancel')"
        @drag-start="(id) => emit('dragStart', id)"
        @drag-end="emit('dragEnd')"
        @drop="(target, position) => emit('drop', target, position)"
        @navigate="(id, action) => emit('navigate', id, action)"
        @row-focus="(id) => emit('rowFocus', id)"
      />
    </div>
  </div>
</template>

<style scoped>
.page-row {
  position: relative;
  display: grid;
  grid-template-columns: 16px 18px minmax(0, 1fr) 26px 26px;
  align-items: center;
  gap: 5px;
  min-height: 31px;
  padding: 2px 4px 2px 8px;
  border-radius: var(--lb-radius-sm);
  color: var(--lb-text);
  cursor: pointer;
  transition:
    background-color 0.15s ease,
    color 0.15s ease;
}

.page-row:hover {
  background: var(--lb-surface-hover);
}

/* The row is the tree's keyboard surface; the global ring only covers native
   controls, so focus was invisible on this div. Keep the ring inside the row so
   a scroll container never clips it. */
.page-row:focus-visible {
  outline: 2px solid color-mix(in srgb, var(--lb-accent) 70%, white);
  outline-offset: -2px;
}

/* Selection is a paper highlight, not a state color: the row darkens one step
   and the label firms up. Accent stays reserved for actions. */
.page-row--active {
  background: var(--lb-surface-active);
  color: var(--lb-text-strong);
  font-weight: 550;
}

.page-row--dragging {
  opacity: 0.45;
}

.page-row--drop-before::before,
.page-row--drop-after::after {
  content: '';
  position: absolute;
  left: 6px;
  right: 6px;
  height: 2px;
  border-radius: 999px;
  background: var(--lb-accent);
}

.page-row--drop-before::before {
  top: -1px;
}

.page-row--drop-after::after {
  bottom: -1px;
}

.page-row--drop-inside {
  background: color-mix(in srgb, var(--lb-accent) 10%, var(--lb-surface-active));
  box-shadow: inset 0 0 0 1px var(--lb-accent);
}

.page-row__toggle,
.page-row__action,
.page-row__menu {
  width: 26px;
  height: 26px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
}

.page-row__toggle {
  width: 16px;
  height: 24px;
}

.page-row__toggle--placeholder {
  pointer-events: none;
  opacity: 0;
}

.page-row__action,
.page-row__menu {
  opacity: 0;
  transition:
    opacity 0.15s ease,
    background-color 0.15s ease,
    color 0.15s ease;
}

.page-row:hover .page-row__action,
.page-row:hover .page-row__menu,
.page-row:focus-within .page-row__action,
.page-row:focus-within .page-row__menu,
.page-row__action:focus-visible,
.page-row__menu:focus-visible {
  opacity: 1;
}

@media (hover: none) {
  .page-row__action,
  .page-row__menu {
    opacity: 1;
  }
}

/* Touch: keep the desktop visual density but give fingers a 44px row and
   comfortably separated 36px controls. */
@media (pointer: coarse) {
  .page-row {
    grid-template-columns: 24px 18px minmax(0, 1fr) 36px 36px;
    gap: 4px;
    min-height: 44px;
  }

  .page-row__toggle {
    width: 24px;
    height: 44px;
  }

  .page-row__action,
  .page-row__menu {
    width: 36px;
    height: 36px;
  }
}

.page-row__toggle:hover,
.page-row__action:hover,
.page-row__menu:hover {
  background: var(--lb-surface-pressed);
  color: var(--lb-text);
}

.page-row__icon {
  width: 18px;
  height: 18px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: var(--lb-text-muted);
  opacity: 0.9;
  font-size: 14px;
}

.page-row__icon--emoji {
  font-size: 13px;
  line-height: 1;
}

.page-row__title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
}

.page-row__rename {
  min-width: 0;
  width: 100%;
  height: 24px;
  border: 1px solid var(--lb-accent);
  border-radius: var(--lb-radius-sm);
  outline: 0;
  background: var(--lb-surface);
  padding: 0 5px;
  color: var(--lb-text-strong);
  font: inherit;
  font-size: 13px;
}
</style>
