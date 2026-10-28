<script setup lang="ts">
import { computed } from 'vue'
import { ArrowDown, ArrowRight, Document, MoreFilled, Plus } from '@element-plus/icons-vue'
import type { NoteTreeNode } from '@/types/api'
import { displayNoteTitle } from '@/utils/noteTitle'

defineOptions({ name: 'PageTreeItem' })

const props = defineProps<{
  node: NoteTreeNode
  depth: number
  activeNoteId: number | null
  expandedIds: Set<number>
  renamingId: number | null
  renameDraft: string
}>()

const emit = defineEmits<{
  select: [noteId: number]
  create: [parentId: number]
  toggle: [noteId: number]
  context: [node: NoteTreeNode, event: MouseEvent]
  renameInput: [value: string]
  renameConfirm: [noteId: number]
  renameCancel: []
}>()

const hasChildren = computed(() => props.node.children.length > 0)
const expanded = computed(() => props.expandedIds.has(props.node.id))
const editing = computed(() => props.renamingId === props.node.id)
const displayTitle = computed(() => displayNoteTitle(props.node.title))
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
  } else if (event.key === 'ArrowRight' && hasChildren.value && !expanded.value) {
    event.preventDefault()
    emit('toggle', props.node.id)
  } else if (event.key === 'ArrowLeft' && hasChildren.value && expanded.value) {
    event.preventDefault()
    emit('toggle', props.node.id)
  }
}
</script>

<template>
  <div class="page-tree-item">
    <div
      class="page-row"
      :class="{ 'page-row--active': activeNoteId === node.id }"
      :style="{ paddingLeft: `${8 + depth * 14}px` }"
      role="treeitem"
      :aria-expanded="hasChildren ? expanded : undefined"
      tabindex="0"
      @click="emit('select', node.id)"
      @keydown="onRowKeydown"
    >
      <button
        v-if="hasChildren"
        class="page-row__toggle"
        type="button"
        :aria-label="expanded ? '折叠页面' : '展开页面'"
        @click.stop="emit('toggle', node.id)"
      >
        <el-icon>
          <ArrowDown v-if="expanded" />
          <ArrowRight v-else />
        </el-icon>
      </button>
      <span v-else class="page-row__toggle page-row__toggle--placeholder" aria-hidden="true" />
      <span class="page-row__icon" aria-hidden="true">
        <el-icon><Document /></el-icon>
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
        @keydown.enter.stop="emit('renameConfirm', node.id)"
        @keydown.esc.stop="emit('renameCancel')"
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
        <el-icon><Plus /></el-icon>
      </button>
      <button
        class="page-row__menu"
        type="button"
        aria-label="页面选项"
        title="页面选项"
        @click.stop="emit('context', node, $event)"
      >
        <el-icon><MoreFilled /></el-icon>
      </button>
    </div>

    <div v-if="expanded">
      <PageTreeItem
        v-for="child in node.children"
        :key="child.id"
        :node="child"
        :depth="depth + 1"
        :active-note-id="activeNoteId"
        :expanded-ids="expandedIds"
        :renaming-id="renamingId"
        :rename-draft="renameDraft"
        @select="(id) => emit('select', id)"
        @create="(id) => emit('create', id)"
        @toggle="(id) => emit('toggle', id)"
        @context="(child, event) => emit('context', child, event)"
        @rename-input="(value) => emit('renameInput', value)"
        @rename-confirm="(id) => emit('renameConfirm', id)"
        @rename-cancel="emit('renameCancel')"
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

.page-row--active {
  background: color-mix(in srgb, var(--lb-accent) 8%, var(--lb-surface-active));
  color: var(--lb-text-strong);
  font-weight: 600;
}

.page-row--active::before {
  content: "";
  position: absolute;
  left: 2px;
  top: 6px;
  bottom: 6px;
  width: 2px;
  border-radius: 999px;
  background: var(--lb-accent);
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
