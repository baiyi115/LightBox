<script setup lang="ts">
import { ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { ElMessage } from 'element-plus/es/components/message/index'
import { Delete, Document, EditPen, Plus } from '@element-plus/icons-vue'
import { showContextMenu } from '@/composables/useContextMenu'
import { showUndoToast } from '@/composables/useUndoToast'
import { useWorkspaceStore } from '@/stores/workspace'
import { runAsyncAction } from '@/utils/asyncAction'
import type { NoteTreeNode } from '@/types/api'
import { displayNoteTitle, joinNoteTitle, splitNoteTitle } from '@/utils/noteTitle'
import PageTreeItem from './PageTreeItem.vue'

const workspace = useWorkspaceStore()
const { noteTree, activeNoteId, treeLoading } = storeToRefs(workspace)

const EXPANDED_KEY = 'lightbox_page_tree_expanded'
const expandedIds = ref<Set<number>>(readExpandedIds())
const renamingId = ref<number | null>(null)
const renameDraft = ref('')

watch(
  [noteTree, activeNoteId],
  ([nodes, noteId]) => {
    if (noteId == null) return
    const ancestors = findAncestors(nodes, noteId)
    if (!ancestors.length) return
    expandedIds.value = new Set([...expandedIds.value, ...ancestors])
  },
  { immediate: true, deep: true },
)

watch(expandedIds, (value) => {
  localStorage.setItem(EXPANDED_KEY, JSON.stringify([...value]))
})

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
    ElMessage.success('已新建页面')
  }, '新建页面失败')
}

function createChildPage(parentId: number) {
  runAsyncAction(async () => {
    await workspace.createChildNote(parentId)
    expandedIds.value = new Set(expandedIds.value).add(parentId)
    ElMessage.success('已新建子页面')
  }, '新建子页面失败')
}

async function moveToTrash(node: NoteTreeNode) {
  await workspace.moveNoteToTrash(node.id)
  showUndoToast({
    message: `“${node.title || '未命名笔记'}”已移入回收站`,
    undo: () => workspace.restoreFromTrash(node.id),
  })
}

function openContextMenu(node: NoteTreeNode, event: MouseEvent) {
  showContextMenu(event, [
    {
      id: 'open',
      label: '打开页面',
      hint: node.title || '未命名笔记',
      icon: Document,
      action: () => workspace.selectNote(node.id),
    },
    {
      id: 'rename',
      label: '重命名',
      icon: EditPen,
      action: () => startRename(node),
    },
    {
      id: 'child',
      label: '新建子页面',
      icon: Plus,
      action: () => createChildPage(node.id),
    },
    { id: 'sep-delete', separator: true },
    {
      id: 'trash',
      label: '移入回收站',
      icon: Delete,
      danger: true,
      action: () => moveToTrash(node),
    },
  ])
}

function startRename(node: NoteTreeNode) {
  renamingId.value = node.id
  // Draft is display text only; emoji is re-joined on confirm.
  renameDraft.value = displayNoteTitle(node.title)
}

function updateRenameDraft(value: string) {
  renameDraft.value = value
}

function cancelRename() {
  renamingId.value = null
  renameDraft.value = ''
}

function findNodeTitle(nodes: NoteTreeNode[], noteId: number): string | null {
  for (const node of nodes) {
    if (node.id === noteId) return node.title
    if (node.children?.length) {
      const hit = findNodeTitle(node.children, noteId)
      if (hit != null) return hit
    }
  }
  return null
}

function confirmRename(noteId: number) {
  const draft = renameDraft.value.trim()
  if (!draft) {
    cancelRename()
    return
  }
  const current = findNodeTitle(noteTree.value, noteId) ?? ''
  const { emoji } = splitNoteTitle(current)
  const title = joinNoteTitle(emoji, draft)
  runAsyncAction(async () => {
    await workspace.renameNote(noteId, title)
    cancelRename()
    ElMessage.success('页面已重命名')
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
      <button type="button" class="section-action" aria-label="新建页面" @click="createRootPage">
        <el-icon><Plus /></el-icon>
      </button>
    </div>

    <div v-loading="treeLoading" class="page-tree__body" role="tree">
      <div v-if="noteTree.length === 0 && !treeLoading" class="page-tree__empty lb-empty-state">
        还没有页面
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
        @select="selectPage"
        @create="createChildPage"
        @toggle="toggle"
        @context="openContextMenu"
        @rename-input="updateRenameDraft"
        @rename-confirm="confirmRename"
        @rename-cancel="cancelRename"
      />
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
  font-weight: 700;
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
  padding: 8px;
  color: var(--lb-text-faint);
  font-size: 13px;
}
</style>

