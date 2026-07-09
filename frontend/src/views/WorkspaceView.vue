<script setup lang="ts">
import { defineAsyncComponent, onBeforeUnmount, onMounted, ref } from 'vue'
import { storeToRefs } from 'pinia'
import { ElMessage } from 'element-plus/es/components/message/index'
import { useAuthStore } from '@/stores/auth'
import { useWorkspaceStore } from '@/stores/workspace'
import { reportAsyncActionError, runAsyncAction } from '@/utils/asyncAction'
import DocumentToolbar from '@/components/DocumentToolbar.vue'
import ConfirmHost from '@/components/ConfirmHost.vue'
import ContextMenuHost from '@/components/ContextMenuHost.vue'
import NoteEditor from '@/components/NoteEditor.vue'
import NoteSwitcher from '@/components/NoteSwitcher.vue'
import WorkspaceSidebar from '@/components/WorkspaceSidebar.vue'

const auth = useAuthStore()
const workspace = useWorkspaceStore()
const { activeNoteId, loadError } = storeToRefs(workspace)

const HistoryPanel = defineAsyncComponent(() => import('@/components/HistoryPanel.vue'))
const NoteInspector = defineAsyncComponent(() => import('@/components/NoteInspector.vue'))
const SearchDialog = defineAsyncComponent(() => import('@/components/SearchDialog.vue'))
const TagManager = defineAsyncComponent(() => import('@/components/TagManager.vue'))
const TrashList = defineAsyncComponent(() => import('@/components/TrashList.vue'))

type WorkspacePanel = 'notes' | 'inspector' | 'history' | 'trash'

const searchVisible = ref(false)
const searchMode = ref<'search' | 'ai'>('search')
const activePanel = ref<WorkspacePanel | null>(null)
const tagManagerVisible = ref(false)
const editorRef = ref<InstanceType<typeof NoteEditor> | null>(null)
const inspectorFocusSection = ref<'share' | null>(null)
const inspectorFocusRequest = ref(0)

onMounted(async () => {
  window.addEventListener('keydown', handleWindowKeydown)
  window.addEventListener('pointerdown', handleWindowPointerDown)
  if (!auth.isAuthenticated()) {
    return
  }
  try {
    if (!auth.user) {
      await auth.fetchProfile()
    }
    await workspace.init()
  } catch (error) {
    handleRequestFailure(error)
  }
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleWindowKeydown)
  window.removeEventListener('pointerdown', handleWindowPointerDown)
})

function openNoteFromSearch(noteId: number) {
  searchVisible.value = false
  closeActivePanel()
  void workspace.selectNote(noteId).catch(handleRequestFailure)
}

async function openHistory() {
  if (activePanel.value === 'history') {
    closeActivePanel()
    return
  }
  if (!activeNoteId.value) return
  const flushed = await editorRef.value?.flushPendingSave(true).catch((error) => {
    reportAsyncActionError(error, '保存当前笔记失败')
    return false
  })
  if (flushed === false) return
  activePanel.value = 'history'
}

async function toggleNoteSwitcher() {
  if (activePanel.value === 'notes') {
    closeActivePanel()
    return
  }
  try {
    await workspace.showAllNotes()
    activePanel.value = 'notes'
  } catch (error) {
    handleRequestFailure(error)
  }
}

function openListPanel() {
  activePanel.value = 'notes'
}

async function openTrashPanel() {
  if (activePanel.value === 'trash') {
    closeActivePanel()
    return
  }
  const flushed = await editorRef.value?.flushPendingSave(true).catch((error) => {
    reportAsyncActionError(error, '保存当前笔记失败')
    return false
  })
  if (flushed === false) return
  try {
    await workspace.loadTrash(true)
    activePanel.value = 'trash'
  } catch (error) {
    handleRequestFailure(error)
  }
}

function openSearch() {
  closeActivePanel()
  searchMode.value = 'search'
  searchVisible.value = true
}

function openAi() {
  closeActivePanel()
  searchMode.value = 'ai'
  searchVisible.value = true
}

function openInspector() {
  inspectorFocusSection.value = null
  activePanel.value = activePanel.value === 'inspector' ? null : 'inspector'
}

function openShareSettings() {
  inspectorFocusSection.value = 'share'
  inspectorFocusRequest.value += 1
  activePanel.value = 'inspector'
}

function openTagManager() {
  closeActivePanel()
  tagManagerVisible.value = true
}

function flushEditorBeforePanelChange() {
  return editorRef.value?.flushPendingSave(true).catch((error) => {
    reportAsyncActionError(error, '保存当前笔记失败')
    return false
  }) ?? Promise.resolve(true)
}

async function onHistoryRestored() {
  closeActivePanel()
  try {
    await workspace.reloadActiveNote()
    ElMessage.success('已恢复到该版本')
  } catch (error) {
    handleRequestFailure(error)
  }
}

function handleRequestFailure(error: unknown) {
  if (getHttpStatus(error) === 401) {
    auth.clear()
  }
}

function getHttpStatus(error: unknown) {
  if (!error || typeof error !== 'object') {
    return undefined
  }
  return (error as { response?: { status?: number } }).response?.status
}

function closeActivePanel() {
  activePanel.value = null
}

function handleWindowKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    closeActivePanel()
  }
}

function openHistorySafely() {
  runAsyncAction(openHistory, '历史版本打开失败')
}

function openTrashPanelSafely() {
  runAsyncAction(openTrashPanel, '回收站打开失败')
}

function handleWindowPointerDown(event: PointerEvent) {
  if (!activePanel.value) return
  const target = event.target as Element | null
  if (target?.closest('.workspace-popover, .toolbar-list-button, .toolbar-share-button, .toolbar-share-status, .toolbar-inspector-button, .toolbar-history-button')) return
  closeActivePanel()
}
</script>

<template>
  <div class="workspace-shell">
    <WorkspaceSidebar
      @search="openSearch"
      @ai="openAi"
      @notes="openListPanel"
      @trash="openTrashPanelSafely"
      @manage-tags="openTagManager"
    />

    <main class="workspace-main">
      <DocumentToolbar
        @notes="toggleNoteSwitcher"
        @share="openShareSettings"
        @inspector="openInspector"
        @history="openHistorySafely"
      />
      <div v-if="loadError" class="workspace-error" role="status">
        {{ loadError }}
      </div>
      <Transition name="workspace-panel" mode="out-in">
        <div
          v-if="activePanel"
          :key="activePanel"
          class="workspace-popover"
          :class="[
            `workspace-popover--${activePanel}`,
            { 'floating-side-panel': activePanel === 'inspector' || activePanel === 'history' || activePanel === 'trash' },
          ]"
          @pointerdown.stop
        >
          <NoteSwitcher v-if="activePanel === 'notes'" @close="closeActivePanel" />
          <NoteInspector
            v-else-if="activePanel === 'inspector'"
            :flush-pending-save="flushEditorBeforePanelChange"
            :focus-section="inspectorFocusSection"
            :focus-request="inspectorFocusRequest"
            @close="closeActivePanel"
            @history="openHistorySafely"
            @manage-tags="openTagManager"
          />
          <HistoryPanel
            v-else-if="activePanel === 'history'"
            :note-id="activeNoteId"
            @close="closeActivePanel"
            @restored="onHistoryRestored"
          />
          <TrashList
            v-else-if="activePanel === 'trash'"
            @close="closeActivePanel"
            @restored="closeActivePanel"
          />
        </div>
      </Transition>
      <NoteEditor ref="editorRef" />
    </main>

    <SearchDialog
      v-model="searchVisible"
      :initial-mode="searchMode"
      :current-note-id="activeNoteId"
      @open-note="openNoteFromSearch"
    />
    <TagManager v-model="tagManagerVisible" />
    <ConfirmHost />
    <ContextMenuHost />
  </div>
</template>

<style scoped>
.workspace-shell {
  display: grid;
  grid-template-columns: var(--lb-sidebar-width) minmax(0, 1fr);
  height: 100vh;
  min-width: 0;
  overflow: hidden;
  background: var(--lb-app-bg);
}

.workspace-main {
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  background: var(--lb-editor-bg);
}

.workspace-error {
  margin: 8px 18px 0;
  padding: 8px 10px;
  border: 1px solid var(--lb-danger-soft);
  border-radius: var(--lb-radius-sm);
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
  font-size: 12px;
}

.workspace-popover {
  position: absolute;
  top: 56px;
  z-index: var(--lb-z-panel);
  contain: layout;
  overflow: visible;
}

.workspace-popover--notes {
  left: 14px;
}

.floating-side-panel {
  position: fixed;
  top: 16px;
  right: 16px;
  bottom: 16px;
  z-index: var(--lb-z-panel);
  border-radius: 22px;
  contain: layout;
  overflow: visible;
}

.workspace-popover--inspector {
  width: 420px;
}

.workspace-popover--history {
  width: 640px;
}

.workspace-popover--trash {
  width: 420px;
}

.workspace-panel-enter-active,
.workspace-panel-leave-active {
  transition:
    opacity var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.workspace-panel-enter-from,
.workspace-panel-leave-to {
  opacity: 0;
  transform: translateY(-6px) scale(0.985);
}

@media (max-width: 860px) {
  .workspace-shell {
    grid-template-columns: 232px minmax(0, 1fr);
  }
}

@media (max-width: 768px) {
  .workspace-shell {
    grid-template-columns: 1fr;
  }

  .workspace-shell > :deep(.workspace-sidebar) {
    display: none;
  }

  .floating-side-panel {
    left: 12px;
    right: 12px;
    width: auto;
  }
}
</style>
