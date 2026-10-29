<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { storeToRefs } from 'pinia'
import {
  ArrowDown,
  Check,
  Close,
  CollectionTag,
  Delete,
  EditPen,
  Fold,
  Folder,
  MagicStick,
  Moon,
  Plus,
  Search,
  Sunny,
  SwitchButton,
} from '@element-plus/icons-vue'
import { confirmAction } from '@/composables/useConfirm'
import { useTheme } from '@/composables/useTheme'
import { createFolder, deleteFolder, updateFolder } from '@/api/folder'
import { useAuthStore } from '@/stores/auth'
import { useRuntimeContextStore } from '@/stores/runtimeContext'
import { useWorkspaceStore } from '@/stores/workspace'
import { runAsyncAction, withAsyncAction } from '@/utils/asyncAction'
import type { FolderTreeNode } from '@/types/api'
import PageTree from './PageTree.vue'
import { importWorkspaceArchive, downloadWorkspaceArchive } from '@/api/archive'
import { ElMessage } from 'element-plus/es/components/message/index'

const emit = defineEmits<{
  search: []
  ai: []
  notes: []
  trash: []
  manageTags: []
  collapse: []
}>()

const router = useRouter()
const auth = useAuthStore()
const runtime = useRuntimeContextStore()
const workspace = useWorkspaceStore()
const { isDark, toggleTheme } = useTheme()
const { folders, tags, activeFolderId, activeTagId, activeSurface } = storeToRefs(workspace)
const { mode } = storeToRefs(runtime)
const canUseAgent = computed(() => runtime.can('AGENT'))
const canManageFolders = computed(() => runtime.can('FOLDER_MANAGE'))
const canManageTags = computed(() => runtime.can('TAG_MANAGE'))
const sidebarEl = ref<HTMLElement>()
const accountMenuOpen = ref(false)
const archiveInput = ref<HTMLInputElement>()
const archiveBusy = ref(false)
async function importArchive(event: Event) {
  const input = event.target as HTMLInputElement, file = input.files?.[0]
  if (!file || archiveBusy.value) return
  archiveBusy.value = true
  try { const result = await importWorkspaceArchive(file); await workspace.refreshAll(); ElMessage.success(`已导入 ${Object.keys(result.notes).length} 篇笔记、${result.images} 张图片`); for (const warning of result.warnings) ElMessage.warning(warning) }
  finally { input.value = ''; archiveBusy.value = false }
}
function exportArchive() {
  runAsyncAction(async () => {
    if (archiveBusy.value) return
    archiveBusy.value = true
    try { await downloadWorkspaceArchive() } finally { archiveBusy.value = false }
  }, '导出失败')
}
const creatingFolder = ref(false)
const newFolderName = ref('')
const editingFolderId = ref<number | null>(null)
const editingFolderName = ref('')
const folderBusy = ref(false)

interface FolderRow {
  id: number
  name: string
  depth: number
}

const folderRows = computed(() => flattenFolders(folders.value))
const userInitial = computed(() => (auth.user?.username?.slice(0, 1) || 'L').toUpperCase())
const userEmail = computed(() => auth.user?.email || '未设置邮箱')

function flattenFolders(nodes: FolderTreeNode[], depth = 0): FolderRow[] {
  return nodes.flatMap((node) => [
    { id: node.id, name: node.name, depth },
    ...flattenFolders(node.children ?? [], depth + 1),
  ])
}

function selectFolder(folderId: number) {
  runAsyncAction(async () => {
    await workspace.selectFolder(folderId)
    emit('notes')
  }, '文件夹加载失败')
}

function beginCreateFolder() {
  creatingFolder.value = true
  newFolderName.value = ''
}

function cancelCreateFolder() {
  creatingFolder.value = false
  newFolderName.value = ''
}

async function submitCreateFolder() {
  const name = newFolderName.value.trim()
  if (!name || folderBusy.value) return
  folderBusy.value = true
  try {
    await withAsyncAction(async () => {
      await createFolder({ name, parentId: null })
      await workspace.loadFolders()
      cancelCreateFolder()
    }, '文件夹创建失败')
  } finally {
    folderBusy.value = false
  }
}

function beginRenameFolder(folder: FolderRow) {
  editingFolderId.value = folder.id
  editingFolderName.value = folder.name
}

function cancelRenameFolder() {
  editingFolderId.value = null
  editingFolderName.value = ''
}

async function submitRenameFolder(folderId: number) {
  const name = editingFolderName.value.trim()
  if (!name || folderBusy.value) return
  folderBusy.value = true
  try {
    await withAsyncAction(async () => {
      await updateFolder(folderId, { name })
      await workspace.loadFolders()
      cancelRenameFolder()
    }, '文件夹重命名失败')
  } finally {
    folderBusy.value = false
  }
}

async function removeFolder(folder: FolderRow) {
  const confirmed = await confirmAction({
    title: '删除文件夹',
    message: `仅空文件夹可以删除。确定删除“${folder.name}”吗？`,
    confirmText: '删除',
    tone: 'danger',
  })
  if (!confirmed) return
  await deleteFolder(folder.id)
  if (activeFolderId.value === folder.id) await workspace.selectFolder(null)
  await workspace.loadFolders()
}

function selectTag(tagId: number) {
  runAsyncAction(async () => {
    await workspace.selectTag(tagId)
    emit('notes')
  }, '标签加载失败')
}

function openTrash() {
  emit('trash')
}

function toggleAccountMenu() {
  accountMenuOpen.value = !accountMenuOpen.value
}

function closeAccountMenu() {
  accountMenuOpen.value = false
}

function onWindowPointerDown(event: PointerEvent) {
  const target = event.target as Node | null
  if (target && sidebarEl.value?.contains(target)) return
  closeAccountMenu()
}

function logout() {
  runAsyncAction(async () => {
    if (mode.value === 'DEMO') {
      await runtime.endDemoSession()
      await router.replace({ name: 'demo-entry' })
      return
    }
    if (mode.value === 'TEMPLATE') {
      runtime.endTemplateSession()
      await router.replace({ name: 'admin-demo-content' })
      return
    }
    const confirmed = await confirmAction({
      title: '退出登录',
      message: '确定退出当前账号吗？',
      confirmText: '退出',
      tone: 'danger',
    })
    if (!confirmed) return
    auth.logout()
    await router.replace('/login')
  }, '退出登录失败')
}

onMounted(() => {
  window.addEventListener('pointerdown', onWindowPointerDown)
})

onBeforeUnmount(() => {
  window.removeEventListener('pointerdown', onWindowPointerDown)
})
</script>

<template>
  <aside ref="sidebarEl" class="workspace-sidebar">
    <div class="sidebar-top">
      <div class="sidebar-identity-row">
        <button type="button" class="brand-mark" aria-label="账户菜单" :aria-expanded="accountMenuOpen" @click.stop="toggleAccountMenu">
          <span class="brand-mark__logo">{{ userInitial }}</span>
          <span>
            <strong>LightBox</strong>
            <small>{{ auth.user?.username ?? '个人知识库' }}</small>
          </span>
          <el-icon class="brand-mark__chevron"><ArrowDown /></el-icon>
        </button>
        <button
          type="button"
          class="sidebar-collapse-control"
          aria-label="收起侧栏"
          title="收起侧栏"
          @click.stop="$emit('collapse')"
        >
          <el-icon><Fold /></el-icon>
        </button>
      </div>

      <div v-if="accountMenuOpen" class="account-menu" @pointerdown.stop>
        <div class="account-menu__identity">
          <span class="brand-mark__logo">{{ userInitial }}</span>
          <span>
            <strong>{{ auth.user?.username ?? 'LightBox' }}</strong>
            <small>{{ userEmail }}</small>
          </span>
        </div>
        <router-link
          v-if="auth.isAdmin && mode === 'NORMAL'"
          class="account-menu__item"
          to="/admin"
          @click="closeAccountMenu"
        >
          管理控制台
        </router-link>
        <input ref="archiveInput" type="file" accept=".md,.zip" hidden @change="runAsyncAction(() => importArchive($event), '导入失败')" />
        <button v-if="canManageFolders && canManageTags" type="button" class="account-menu__item" :disabled="archiveBusy" @click="archiveInput?.click()">{{ archiveBusy ? '正在处理归档…' : '导入 Markdown / ZIP' }}</button>
        <button type="button" class="account-menu__item" :disabled="archiveBusy" title="导出服务端已保存的笔记、目录、标签与图片" @click="exportArchive">导出工作区 ZIP</button>
        <button type="button" class="account-menu__item danger" @click="logout">
          <el-icon><SwitchButton /></el-icon>
          {{ mode === 'DEMO' ? '结束演示' : mode === 'TEMPLATE' ? '退出模板' : '退出登录' }}
        </button>
      </div>

      <div class="quick-actions" aria-label="工作区快捷操作">
        <button type="button" class="quick-action" title="搜索" aria-label="搜索" @click="$emit('search')">
          <el-icon><Search /></el-icon>
          <span>搜索</span>
        </button>
        <button
          type="button"
          class="quick-action quick-action--ai"
          title="AI 问答"
          aria-label="AI 问答"
          :disabled="!canUseAgent"
          @click="$emit('ai')"
        >
          <el-icon><MagicStick /></el-icon>
          <span>AI 问答</span>
        </button>
      </div>
    </div>

    <div class="sidebar-scroll lb-scroll">
      <PageTree />

      <section class="sidebar-section">
        <div class="sidebar-section__title sidebar-section__title--action">
          <span>文件夹</span>
          <button
            v-if="canManageFolders"
            type="button"
            aria-label="新建文件夹"
            title="新建文件夹"
            @click="beginCreateFolder"
          >
            <el-icon><Plus /></el-icon>
          </button>
        </div>
        <div v-if="creatingFolder" class="folder-editor">
          <el-icon><Folder /></el-icon>
          <input
            v-model="newFolderName"
            autofocus
            aria-label="新文件夹名称"
            placeholder="文件夹名称"
            @keydown.enter="submitCreateFolder"
            @keydown.esc="cancelCreateFolder"
          />
          <button type="button" aria-label="确认创建" @click="submitCreateFolder"><el-icon><Check /></el-icon></button>
          <button type="button" aria-label="取消创建" @click="cancelCreateFolder"><el-icon><Close /></el-icon></button>
        </div>
        <div
          v-for="folder in folderRows"
          :key="folder.id"
          class="folder-row"
          :class="{ 'nav-row--active': activeFolderId === folder.id }"
          :style="{ paddingLeft: `${10 + folder.depth * 14}px` }"
        >
          <el-icon><Folder /></el-icon>
          <input
            v-if="editingFolderId === folder.id"
            v-model="editingFolderName"
            autofocus
            aria-label="文件夹名称"
            @click.stop
            @keydown.enter="submitRenameFolder(folder.id)"
            @keydown.esc="cancelRenameFolder"
          />
          <button v-else type="button" class="folder-row__main" :aria-label="`打开文件夹 ${folder.name}`" @click="selectFolder(folder.id)">
            {{ folder.name }}
          </button>
          <div v-if="canManageFolders" class="folder-row__actions">
            <button
              v-if="editingFolderId === folder.id"
              type="button"
              aria-label="确认重命名"
              @click="submitRenameFolder(folder.id)"
            ><el-icon><Check /></el-icon></button>
            <button
              v-if="editingFolderId === folder.id"
              type="button"
              aria-label="取消重命名"
              @click="cancelRenameFolder"
            ><el-icon><Close /></el-icon></button>
            <template v-else>
              <button type="button" aria-label="重命名文件夹" @click="beginRenameFolder(folder)"><el-icon><EditPen /></el-icon></button>
              <button type="button" aria-label="删除文件夹" @click="removeFolder(folder)"><el-icon><Delete /></el-icon></button>
            </template>
          </div>
        </div>
        <p v-if="folderRows.length === 0" class="sidebar-empty">还没有文件夹</p>
      </section>

      <section class="sidebar-section">
        <div class="sidebar-section__title sidebar-section__title--action">
          <span>标签</span>
          <button
            v-if="canManageTags"
            type="button"
            aria-label="管理标签"
            title="管理标签"
            @click="$emit('manageTags')"
          >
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
      <button
        type="button"
        class="nav-row nav-row--dense sidebar-trash"
        :class="{ 'nav-row--active': activeSurface === 'trash' }"
        aria-label="回收站"
        @click="openTrash"
      >
        <el-icon><Delete /></el-icon>
        <span>回收站</span>
      </button>
      <button
        type="button"
        class="sidebar-theme"
        :aria-label="isDark ? '切换到浅色模式' : '切换到夜间模式'"
        :aria-pressed="isDark"
        :title="isDark ? '浅色模式' : '夜间模式'"
        @click="toggleTheme"
      >
        <el-icon><Sunny v-if="isDark" /><Moon v-else /></el-icon>
      </button>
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
}

.sidebar-top {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 8px 8px 6px;
}

.sidebar-identity-row {
  display: flex;
  align-items: center;
  gap: 2px;
}

.brand-mark {
  min-width: 0;
  flex: 1;
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 36px;
  border: 0;
  padding: 2px 6px;
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: var(--lb-text);
  text-align: left;
  cursor: pointer;
}

.brand-mark:hover,
.brand-mark[aria-expanded='true'] {
  background: var(--lb-surface-hover);
}

.brand-mark__logo {
  width: 26px;
  height: 26px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface-active);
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
  font-size: 13px;
}

.brand-mark small {
  margin-top: 2px;
  color: var(--lb-text-muted);
  font-size: 11px;
}

.brand-mark > span:not(.brand-mark__logo) {
  min-width: 0;
  flex: 1;
}

.brand-mark__chevron {
  color: var(--lb-text-faint);
  transition: transform 0.15s ease;
}

.brand-mark[aria-expanded='true'] .brand-mark__chevron {
  transform: rotate(180deg);
}

.sidebar-collapse-control {
  width: 32px;
  height: 32px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: var(--lb-text-faint);
  cursor: pointer;
  opacity: 0;
}

.sidebar-identity-row:hover .sidebar-collapse-control,
.sidebar-collapse-control:focus-visible {
  opacity: 1;
}

.sidebar-collapse-control:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

@media (hover: none) {
  .sidebar-collapse-control {
    opacity: 1;
  }
}

.account-menu {
  position: absolute;
  top: 48px;
  left: 8px;
  right: 8px;
  z-index: var(--lb-z-popover);
  padding: 6px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  box-shadow: var(--lb-shadow-popover);
  transform-origin: top center;
  animation: lb-menu-in var(--lb-motion-fast);
}

.account-menu__identity {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px;
  border-bottom: 1px solid var(--lb-border);
}

.account-menu__identity span:last-child {
  min-width: 0;
}

.account-menu__identity strong,
.account-menu__identity small {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.account-menu__identity strong {
  color: var(--lb-text-strong);
  font-size: 13px;
}

.account-menu__identity small {
  margin-top: 2px;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.account-menu__item {
  width: 100%;
  min-height: 34px;
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-muted);
  padding: 0 8px;
  text-align: left;
  cursor: pointer;
}

.account-menu__item:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.account-menu__item.danger:hover {
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
}

.quick-actions {
  display: grid;
  gap: 2px;
}

.quick-action {
  width: 100%;
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: flex-start;
  gap: 7px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: var(--lb-text-muted);
  padding: 0 8px;
  cursor: pointer;
  font-size: 12px;
  font-weight: 500;
  transition:
    background-color 0.15s ease,
    color 0.15s ease,
    border-color 0.15s ease;
}

.quick-action:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.quick-action--ai {
  color: var(--lb-text-muted);
}

.quick-action--ai:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.quick-action--ai :deep(.el-icon) {
  color: var(--lb-accent-strong);
}

.nav-row {
  position: relative;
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
  padding: 0 8px 8px;
}

.sidebar-section {
  margin-top: 8px;
}

.sidebar-section__title {
  height: 24px;
  padding: 4px 8px 0;
  color: var(--lb-text-muted);
  font-size: 11px;
  font-weight: 600;
}

.sidebar-section__title--action {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-top: 0;
}

.sidebar-section__title--action button {
  height: 22px;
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
  font-weight: 550;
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
  line-height: 1.4;
}

.folder-row,
.folder-editor {
  min-height: 32px;
  display: grid;
  grid-template-columns: 18px minmax(0, 1fr) auto;
  align-items: center;
  gap: 6px;
  border-radius: var(--lb-radius-sm);
  padding-right: 4px;
  color: var(--lb-text);
  font-size: 13px;
}

.folder-row:hover {
  background: var(--lb-surface-hover);
}

.folder-row__main {
  min-width: 0;
  height: 30px;
  overflow: hidden;
  border: 0;
  background: transparent;
  padding: 0;
  color: inherit;
  font: inherit;
  text-align: left;
  text-overflow: ellipsis;
  white-space: nowrap;
  cursor: pointer;
}

.folder-row input,
.folder-editor input {
  min-width: 0;
  height: 25px;
  border: 1px solid var(--lb-accent);
  border-radius: var(--lb-radius-sm);
  outline: 0;
  background: var(--lb-surface);
  padding: 0 5px;
  color: var(--lb-text-strong);
  font: inherit;
  font-size: 11px;
}

.folder-editor {
  grid-template-columns: 18px minmax(0, 1fr) 26px 26px;
  padding: 2px 4px 2px 10px;
}

.folder-row__actions {
  display: flex;
  opacity: 0;
}

.folder-row:hover .folder-row__actions,
.folder-row__actions:focus-within,
.folder-row:has(input) .folder-row__actions {
  opacity: 1;
}

/* Touch devices have no hover: keep the row actions reachable. */
@media (hover: none) {
  .folder-row__actions {
    opacity: 1;
  }
}

.folder-row__actions button,
.folder-editor button {
  width: 26px;
  height: 26px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
}

.folder-row__actions button:hover,
.folder-editor button:hover {
  background: var(--lb-surface-pressed);
  color: var(--lb-text-strong);
}

.sidebar-bottom {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 6px 8px 8px;
  border-top: 1px solid var(--lb-border-light);
}

.sidebar-trash {
  min-width: 0;
  flex: 1;
  color: var(--lb-text-muted);
}

.sidebar-theme {
  width: 30px;
  height: 30px;
  flex-shrink: 0;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-faint);
  cursor: pointer;
  transition:
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast);
}

.sidebar-theme:hover,
.sidebar-theme:focus-visible {
  outline: 0;
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

@media (max-width: 768px) {
  .sidebar-collapse-control {
    display: none;
  }
}
</style>
