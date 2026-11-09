<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { toast } from '@/utils/toast'
import { ArrowUpToLine, FileText, Pencil, Plus, Trash2 } from '@lucide/vue'
import { showContextMenu } from '@/composables/useContextMenu'
import { showUndoToast } from '@/composables/useUndoToast'
import { useRuntimeContextStore } from '@/stores/runtimeContext'
import { useWorkspaceStore } from '@/stores/workspace'
import { runAsyncAction } from '@/utils/asyncAction'
import type { NoteTreeNode } from '@/types/api'
import PageTreeItem from './PageTreeItem.vue'
import { flattenVisibleNoteTree, type PageDropPosition, type PageTreeNavigation } from '@/utils/noteTree'

const workspace = useWorkspaceStore()
const runtime = useRuntimeContextStore()
const { noteTree, activeNoteId, treeLoading } = storeToRefs(workspace)
const canEdit = runtime.can('NOTE_EDIT')

const EXPANDED_KEY = 'lightbox_page_tree_expanded'
const expandedIds = ref<Set<number>>(readExpandedIds())
const renamingId = ref<number | null>(null)
const renameDraft = ref('')
const draggingId = ref<number | null>(null)
const treeBodyRef = ref<HTMLElement | null>(null)
const focusedId = ref<number | null>(null)

const visibleNodes = computed(() => flattenVisibleNoteTree(noteTree.value, expandedIds.value))

watch(
  [noteTree, activeNoteId],
  ([nodes, noteId]) => {
    if (noteId == null) return
    const ancestors = findAncestors(nodes, noteId)
    if (!ancestors.length) return
    expandedIds.value = new Set([...expandedIds.value, ...ancestors])
  },
  { immediate: true },
)

watch(expandedIds, (value) => {
  localStorage.setItem(EXPANDED_KEY, JSON.stringify([...value]))
})

// One row owns the tree's Tab stop. Keep it on a row that is still rendered,
// and fall back to the open note (or the first page) when it disappears.
watch(
  [visibleNodes, activeNoteId],
  ([nodes, noteId]) => {
    if (!nodes.length) {
      focusedId.value = null
      return
    }
    if (focusedId.value != null && nodes.some((node) => node.id === focusedId.value)) return
    focusedId.value = (nodes.find((node) => node.id === noteId) ?? nodes[0]).id
  },
  { immediate: true },
)

function focusRow(noteId: number | null) {
  if (noteId == null) return
  focusedId.value = noteId
  void nextTick(() => {
    const row = treeBodyRef.value?.querySelector<HTMLElement>(`[data-page-id="${noteId}"]`)
    row?.focus({ preventScroll: true })
    row?.scrollIntoView({ block: 'nearest' })
  })
}

function navigate(noteId: number, action: PageTreeNavigation) {
  const nodes = visibleNodes.value
  const index = nodes.findIndex((node) => node.id === noteId)
  if (index < 0) return
  const current = nodes[index]
  let target: number | null = null
  if (action === 'next') target = nodes[index + 1]?.id ?? null
  else if (action === 'previous') target = nodes[index - 1]?.id ?? null
  else if (action === 'first') target = nodes[0]?.id ?? null
  else if (action === 'last') target = nodes[nodes.length - 1]?.id ?? null
  else if (action === 'parent') target = current.parentId
  else if (action === 'firstChild' && current.expanded && nodes[index + 1]?.parentId === noteId) {
    target = nodes[index + 1].id
  }
  focusRow(target)
}

function readExpandedIds() {
  try {
    const value = JSON.parse(localStorage.getItem(EXPANDED_KEY) || '[]')
    return new Set<number>(Array.isArray(value) ? value.filter(Number.isFinite) : [])
  } catch {
    return new Set<number>()
  }
}

function findAncestors(nodes: NoteTreeNode[], noteId: number, parents: number[] = []): number[] {
  for (const node of nodes) {
    if (node.id === noteId) return parents
    const found = findAncestors(node.children, noteId, [...parents, node.id])
    if (found.length) return found
  }
  return []
}

function findNode(nodes: NoteTreeNode[], noteId: number): NoteTreeNode | null {
  for (const node of nodes) {
    if (node.id === noteId) return node
    const found = findNode(node.children, noteId)
    if (found) return found
  }
  return null
}

function collectIds(node: NoteTreeNode, ids: Set<number> = new Set()): Set<number> {
  ids.add(node.id)
  node.children.forEach((child) => collectIds(child, ids))
  return ids
}

function toggle(noteId: number) {
  const next = new Set(expandedIds.value)
  if (next.has(noteId)) {
    next.delete(noteId)
  } else {
    next.add(noteId)
  }
  expandedIds.value = next
}

function createRootPage() {
  runAsyncAction(async () => {
    await workspace.createNote({ parentId: null })
    toast.success('已新建页面')
  }, '新建页面失败')
}

function createChildPage(parentId: number) {
  runAsyncAction(async () => {
    await workspace.createChildNote(parentId)
    expandedIds.value = new Set(expandedIds.value).add(parentId)
    toast.success('已新建子页面')
  }, '新建子页面失败')
}

async function moveToTrash(node: NoteTreeNode) {
  await workspace.moveNoteToTrash(node.id)
  showUndoToast({
    message: `“${node.title || '未命名笔记'}”已移入回收站`,
    undo: () => workspace.restoreFromTrash(node.id),
  })
}

function startDrag(noteId: number) {
  draggingId.value = noteId
}

function endDrag() {
  draggingId.value = null
}

function dropOn(target: NoteTreeNode, position: PageDropPosition) {
  const dragged = draggingId.value
  draggingId.value = null
  if (dragged == null || dragged === target.id) return
  const draggedNode = findNode(noteTree.value, dragged)
  if (!draggedNode) return
  if (collectIds(draggedNode).has(target.id)) {
    toast.warning('不能把页面移动到自己的子页面里')
    return
  }

  let parentId = target.parentId
  let beforeId: number | null = null
  if (position === 'inside') {
    parentId = target.id
    expandedIds.value = new Set(expandedIds.value).add(target.id)
  } else if (position === 'after') {
    const siblings =
      target.parentId == null ? noteTree.value : (findNode(noteTree.value, target.parentId)?.children ?? [])
    const index = siblings.findIndex((node) => node.id === target.id)
    beforeId = siblings[index + 1]?.id ?? null
  } else {
    beforeId = target.id
  }

  runAsyncAction(() => workspace.moveNote(dragged, parentId, beforeId), '移动页面失败')
}

function dropOnRoot() {
  if (draggingId.value == null) return
  const dragged = draggingId.value
  draggingId.value = null
  runAsyncAction(() => workspace.moveNote(dragged, null, null), '移动页面失败')
}

function moveToRoot(node: NoteTreeNode) {
  if (node.parentId == null) return
  runAsyncAction(() => workspace.moveNote(node.id, null, null), '移动页面失败')
}

function openContextMenu(node: NoteTreeNode, event: MouseEvent) {
  showContextMenu(event, [
    {
      id: 'open',
      label: '打开页面',
      hint: node.title || '未命名笔记',
      icon: FileText,
      action: () => workspace.selectNote(node.id),
    },
    {
      id: 'rename',
      label: '重命名',
      icon: Pencil,
      action: () => startRename(node),
    },
    {
      id: 'child',
      label: '新建子页面',
      icon: Plus,
      action: () => createChildPage(node.id),
    },
    ...(node.parentId != null
      ? [
          {
            id: 'root',
            label: '移到顶层',
            icon: ArrowUpToLine,
            action: () => moveToRoot(node),
          },
        ]
      : []),
    { id: 'sep-delete', separator: true },
    {
      id: 'trash',
      label: '移入回收站',
      icon: Trash2,
      danger: true,
      action: () => moveToTrash(node),
    },
  ])
}

function startRename(node: NoteTreeNode) {
  renamingId.value = node.id
  renameDraft.value = node.title ?? ''
}

function updateRenameDraft(value: string) {
  renameDraft.value = value
}

function cancelRename() {
  renamingId.value = null
  renameDraft.value = ''
}

function confirmRename(noteId: number) {
  const draft = renameDraft.value.trim()
  if (!draft) {
    cancelRename()
    return
  }
  const title = draft
  runAsyncAction(async () => {
    await workspace.renameNote(noteId, title)
    cancelRename()
    toast.success('页面已重命名')
  }, '页面重命名失败')
}

function selectPage(noteId: number) {
  runAsyncAction(() => workspace.selectNote(noteId), '页面打开失败')
}
</script>

<template>
  <section class="page-tree" aria-label="页面树">
    <div class="section-head">
      <span>页面</span>
      <button v-if="canEdit" type="button" class="section-action" aria-label="新建页面" @click="createRootPage">
        <Plus :size="16" />
      </button>
    </div>

    <div ref="treeBodyRef" v-loading="treeLoading" class="page-tree__body" role="tree">
      <div v-if="noteTree.length === 0 && !treeLoading" class="page-tree__empty lb-empty-state lb-empty-state--compact">
        <strong>还没有页面</strong>
        <p>新建一个页面开始记录。</p>
      </div>
      <PageTreeItem
        v-for="node in noteTree"
        :key="node.id"
        :node="node"
        :depth="0"
        :active-note-id="activeNoteId"
        :expanded-ids="expandedIds"
        :renaming-id="renamingId"
        :rename-draft="renameDraft"
        :dragging-id="draggingId"
        :focused-id="focusedId"
        @select="selectPage"
        @create="createChildPage"
        @toggle="toggle"
        @context="openContextMenu"
        @rename-input="updateRenameDraft"
        @rename-confirm="confirmRename"
        @rename-cancel="cancelRename"
        @drag-start="startDrag"
        @drag-end="endDrag"
        @drop="dropOn"
        @navigate="navigate"
        @row-focus="focusedId = $event"
      />
      <div v-if="draggingId != null" class="page-tree__root-drop" @dragover.prevent @drop.prevent.stop="dropOnRoot">
        移到顶层
      </div>
    </div>
  </section>
</template>

<style scoped>
.page-tree {
  min-height: 0;
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 28px;
  padding: 0 6px 0 8px;
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 600;
}

.section-action {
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
}

.section-action:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text);
}

.page-tree__body {
  min-height: 48px;
}

.page-tree__empty {
  min-height: 72px;
  padding: 12px 8px;
}

.page-tree__root-drop {
  margin: 4px 6px 2px;
  padding: 7px 8px;
  border: 1px dashed var(--lb-border);
  border-radius: var(--lb-radius-sm);
  color: var(--lb-text-muted);
  font-size: 12px;
  text-align: center;
}

.page-tree__root-drop:hover {
  border-color: var(--lb-accent);
  color: var(--lb-text-strong);
}
</style>
