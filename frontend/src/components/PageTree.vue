<script setup lang="ts">
import { ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { ElMessage } from 'element-plus/es/components/message/index'
import { Delete, Document, Plus } from '@element-plus/icons-vue'
import { confirmAction } from '@/composables/useConfirm'
import { showContextMenu } from '@/composables/useContextMenu'
import { useWorkspaceStore } from '@/stores/workspace'
import { runAsyncAction } from '@/utils/asyncAction'
import type { NoteTreeNode } from '@/types/api'
import PageTreeItem from './PageTreeItem.vue'

const workspace = useWorkspaceStore()
const { noteTree, activeNoteId, treeLoading } = storeToRefs(workspace)

const expandedIds = ref<Set<number>>(new Set())

watch(
  noteTree,
  (nodes) => {
    const next = new Set(expandedIds.value)
    nodes.forEach((node) => next.add(node.id))
    expandedIds.value = next
  },
  { immediate: true },
)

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
  const confirmed = await confirmAction({
    title: '移入回收站',
    message: `确定将「${node.title || '未命名笔记'}」移入回收站吗？`,
    confirmText: '移入回收站',
    tone: 'danger',
  })
  if (!confirmed) return
  await workspace.moveNoteToTrash(node.id)
  ElMessage.success('已移入回收站')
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

    <div v-loading="treeLoading" class="page-tree__body">
      <div v-if="noteTree.length === 0 && !treeLoading" class="page-tree__empty">
        还没有页面
      </div>
      <PageTreeItem
        v-for="node in noteTree"
        :key="node.id"
        :node="node"
        :depth="0"
        :active-note-id="activeNoteId"
        :expanded-ids="expandedIds"
        @select="selectPage"
        @create="createChildPage"
        @toggle="toggle"
        @context="openContextMenu"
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

