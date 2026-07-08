<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { storeToRefs } from 'pinia'
import {
  CollectionTag,
  Delete,
  Folder,
  MagicStick,
  Search,
  SwitchButton,
} from '@element-plus/icons-vue'
import { confirmAction } from '@/composables/useConfirm'
import { useAuthStore } from '@/stores/auth'
import { useWorkspaceStore } from '@/stores/workspace'
import type { FolderTreeNode } from '@/types/api'
import PageTree from './PageTree.vue'

const emit = defineEmits<{
  search: []
  ai: []
  notes: []
  trash: []
  manageTags: []
}>()

const router = useRouter()
const auth = useAuthStore()
const workspace = useWorkspaceStore()
const { folders, tags, activeFolderId, activeTagId, activeSurface } = storeToRefs(workspace)

interface FolderRow {
  id: number
  name: string
  depth: number
}

const folderRows = computed(() => flattenFolders(folders.value))
const userInitial = computed(() => (auth.user?.username?.slice(0, 1) || 'L').toUpperCase())

function flattenFolders(nodes: FolderTreeNode[], depth = 0): FolderRow[] {
  return nodes.flatMap((node) => [
    { id: node.id, name: node.name, depth },
    ...flattenFolders(node.children ?? [], depth + 1),
  ])
}

async function selectFolder(folderId: number) {
  await workspace.selectFolder(folderId)
  emit('notes')
}

async function selectTag(tagId: number) {
  await workspace.selectTag(tagId)
  emit('notes')
}

async function openTrash() {
  emit('trash')
}

async function logout() {
  const confirmed = await confirmAction({
    title: '退出登录',
    message: '确定退出当前账号吗？',
    confirmText: '退出',
    tone: 'danger',
  })
  if (!confirmed) return
  auth.logout()
  router.replace('/login')
}
</script>

<template>
  <aside class="workspace-sidebar">
    <div class="sidebar-top">
      <div class="brand-mark">
        <span class="brand-mark__logo">{{ userInitial }}</span>
        <span>
          <strong>LightBox</strong>
          <small>{{ auth.user?.username ?? '个人知识库' }}</small>
        </span>
      </div>

      <div class="quick-actions" aria-label="工作区快捷操作">
        <button type="button" class="quick-action" title="搜索" aria-label="搜索" @click="$emit('search')">
          <el-icon><Search /></el-icon>
          <span>搜索</span>
        </button>
        <button type="button" class="quick-action quick-action--ai" title="AI 问答" aria-label="AI 问答" @click="$emit('ai')">
          <el-icon><MagicStick /></el-icon>
          <span>AI 问答</span>
        </button>
      </div>
    </div>

    <div class="sidebar-scroll lb-scroll">
      <PageTree />

      <section class="sidebar-section">
        <div class="sidebar-section__title">文件夹</div>
        <button
          v-for="folder in folderRows"
          :key="folder.id"
          type="button"
          class="nav-row nav-row--dense"
          :class="{ 'nav-row--active': activeFolderId === folder.id }"
          :style="{ paddingLeft: `${10 + folder.depth * 14}px` }"
          @click="selectFolder(folder.id)"
        >
          <el-icon><Folder /></el-icon>
          <span>{{ folder.name }}</span>
        </button>
        <p v-if="folderRows.length === 0" class="sidebar-empty">还没有文件夹</p>
      </section>

      <section class="sidebar-section">
        <div class="sidebar-section__title sidebar-section__title--action">
          <span>标签</span>
          <button type="button" aria-label="管理标签" title="管理标签" @click="$emit('manageTags')">
            管理
          </button>
        </div>
        <button
          v-for="tag in tags"
          :key="tag.id"
          type="button"
          class="nav-row nav-row--dense"
          :class="{ 'nav-row--active': activeTagId === tag.id }"
          @click="selectTag(tag.id)"
        >
          <el-icon :style="{ color: tag.color || undefined }"><CollectionTag /></el-icon>
          <span>{{ tag.name }}</span>
        </button>
        <p v-if="tags.length === 0" class="sidebar-empty">还没有标签</p>
      </section>
    </div>

    <div class="sidebar-bottom">
      <div class="bottom-bubble" aria-label="工作区状态操作">
        <button
          type="button"
          class="bottom-action"
          :class="{ 'bottom-action--active': activeSurface === 'trash' }"
          title="回收站"
          aria-label="回收站"
          @click="openTrash"
        >
          <el-icon><Delete /></el-icon>
          <span>回收站</span>
        </button>
        <button type="button" class="bottom-action bottom-action--danger" title="退出登录" aria-label="退出登录" @click="logout">
          <el-icon><SwitchButton /></el-icon>
          <span>退出</span>
        </button>
      </div>
    </div>
  </aside>
</template>

<style scoped>
.workspace-sidebar {
  display: flex;
  flex-direction: column;
  min-width: 0;
  height: 100%;
  background: var(--lb-sidebar-bg);
  border-right: 1px solid var(--lb-border);
  box-shadow: inset -1px 0 0 rgba(255, 255, 255, 0.5);
}

.sidebar-top {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px 12px 12px;
}

.brand-mark {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 42px;
  padding: 2px 4px;
  border-radius: var(--lb-radius-md);
}

.brand-mark__logo {
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--lb-radius-sm);
  background: linear-gradient(145deg, #e7e1d7, #d7e3dc);
  color: var(--lb-text-strong);
  font-size: 13px;
  font-weight: 700;
}

.brand-mark strong,
.brand-mark small {
  display: block;
}

.brand-mark strong {
  color: var(--lb-text-strong);
  font-size: 14px;
}

.brand-mark small {
  margin-top: 2px;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.quick-actions {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.quick-action {
  height: 38px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: rgba(255, 255, 255, 0.56);
  color: var(--lb-text-muted);
  cursor: pointer;
  font-size: 12px;
  font-weight: 600;
  transition:
    background-color 0.15s ease,
    color 0.15s ease,
    box-shadow 0.15s ease;
}

.quick-action:hover {
  background: rgba(255, 255, 255, 0.86);
  color: var(--lb-text-strong);
  box-shadow: var(--lb-shadow-soft);
}

.quick-action--ai {
  background: color-mix(in srgb, var(--lb-accent-soft) 72%, white);
  color: var(--lb-accent-strong);
}

.quick-action--ai:hover {
  background: color-mix(in srgb, var(--lb-accent-soft) 88%, white);
}

.nav-row {
  width: 100%;
  min-height: 34px;
  display: flex;
  align-items: center;
  gap: 8px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text);
  font-size: 13px;
  text-align: left;
  cursor: pointer;
  transition:
    background-color 0.15s ease,
    color 0.15s ease;
}

.sidebar-scroll {
  flex: 1;
  min-height: 0;
  padding: 2px 10px 10px;
}

.sidebar-section {
  margin-top: 14px;
}

.sidebar-section__title {
  height: 28px;
  padding: 6px 8px 0;
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 700;
}

.sidebar-section__title--action {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-top: 0;
}

.sidebar-section__title--action button {
  height: 24px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-muted);
  font-size: 12px;
  cursor: pointer;
}

.sidebar-section__title--action button:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.nav-row {
  padding: 0 10px;
}

.nav-row--dense {
  min-height: 30px;
}

.nav-row:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.nav-row--active {
  background: var(--lb-surface-active);
  color: var(--lb-text-strong);
  font-weight: 600;
}

.nav-row span {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sidebar-empty {
  margin: 0;
  padding: 6px 10px;
  color: var(--lb-text-faint);
  font-size: 12px;
}

.sidebar-bottom {
  padding: 10px;
  border-top: 1px solid var(--lb-border);
}

.bottom-bubble {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 6px;
  padding: 6px;
  border: 1px solid var(--lb-glass-border);
  border-radius: var(--lb-radius-lg);
  background: rgba(255, 255, 255, 0.9);
  box-shadow: 0 10px 26px rgba(44, 50, 56, 0.08);
}

.bottom-action {
  min-width: 0;
  min-height: 34px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition:
    background-color 0.15s ease,
    color 0.15s ease;
}

.bottom-action:hover,
.bottom-action--active {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.bottom-action--danger:hover {
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
}
</style>
