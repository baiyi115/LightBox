<script setup lang="ts">
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { useRoute, useRouter } from 'vue-router'
import { toast } from '@/utils/toast'
import { useAuthStore } from '@/stores/auth'
import { useRuntimeContextStore } from '@/stores/runtimeContext'
import { useWorkspaceStore } from '@/stores/workspace'
import { reportAsyncActionError, runAsyncAction } from '@/utils/asyncAction'
import { hasEscapeLayer, useEscapeLayer } from '@/composables/useEscapeLayer'
import { useFocusTrap } from '@/composables/useFocusTrap'
import { isComposingKey } from '@/utils/keyboard'
import { formatTime } from '@/utils/formatTime'
import { displayNoteTitle } from '@/utils/noteTitle'
import DocumentToolbar from '@/components/DocumentToolbar.vue'
import ContextMenuHost from '@/components/ContextMenuHost.vue'
import NoteEditor from '@/components/NoteEditor.vue'
import NoteSwitcher from '@/components/NoteSwitcher.vue'
import WorkspaceSidebar from '@/components/WorkspaceSidebar.vue'
import UndoToastHost from '@/components/UndoToastHost.vue'

const auth = useAuthStore()
const runtime = useRuntimeContextStore()
const workspace = useWorkspaceStore()
const route = useRoute()
const router = useRouter()
const { activeNote, activeNoteId, loadError, notes } = storeToRefs(workspace)
const { bannerText, quota, mode, expiresAt, defaultNoteId } = storeToRefs(runtime)
const canUseAgent = computed(() => runtime.can('AGENT'))
const canShare = computed(() => runtime.can('SHARE'))
const canResetDemo = computed(() => mode.value === 'DEMO')

const AgentPanel = defineAsyncComponent(() => import('@/components/AgentPanel.vue'))
const HistoryPanel = defineAsyncComponent(() => import('@/components/HistoryPanel.vue'))
const NoteInspector = defineAsyncComponent(() => import('@/components/NoteInspector.vue'))
const SearchDialog = defineAsyncComponent(() => import('@/components/SearchDialog.vue'))
const TagManager = defineAsyncComponent(() => import('@/components/TagManager.vue'))
const TrashList = defineAsyncComponent(() => import('@/components/TrashList.vue'))

type WorkspacePanel = 'notes' | 'inspector' | 'history' | 'trash'

const searchVisible = ref(false)
const mobileSidebarOpen = ref(false)
const sidebarHostRef = ref<HTMLElement | null>(null)
const sidebarCollapsed = ref(readSidebarCollapsed())
const restoreAgentAfterInit = readAgentVisible()
const agentVisible = ref(false)
const agentFullscreen = ref(readAgentFullscreen())
const agentWidth = ref(readAgentWidth())
/** A question handed from search to the agent panel; seq re-triggers the same text. */
const agentPromptRequest = ref<{ text: string; seq: number } | null>(null)
const unavailableAgentNoteIds = ref<Set<number>>(new Set())
const activePanel = ref<WorkspacePanel | null>(null)
const tagManagerVisible = ref(false)
const editorRef = ref<InstanceType<typeof NoteEditor> | null>(null)
const editorSaveStatus = ref<'saved' | 'saving' | 'dirty' | 'error'>('saved')
const inspectorFocusSection = ref<'share' | null>(null)
const inspectorFocusRequest = ref(0)
const contextPanel = computed<Exclude<WorkspacePanel, 'notes'> | null>(() =>
  activePanel.value && activePanel.value !== 'notes' ? activePanel.value : null,
)
const sidePanelVisible = computed(() => agentVisible.value || contextPanel.value != null)
const sidePanelWidth = computed(() => {
  if (agentVisible.value) return agentWidth.value
  return contextPanel.value === 'history' ? 480 : 380
})
const workspaceStyle = computed(() => ({
  '--side-panel-width': `${sidePanelWidth.value}px`,
  '--workspace-sidebar-width': sidebarCollapsed.value ? '0px' : 'var(--lb-sidebar-width)',
}))

// On mobile the sidebar is a full-height drawer over the page: keep focus
// inside it, close it with Escape, and hand focus back to the menu button.
useFocusTrap(sidebarHostRef, () => mobileSidebarOpen.value)
useEscapeLayer(
  () => mobileSidebarOpen.value,
  () => {
    mobileSidebarOpen.value = false
  },
)
const workspaceInitialized = ref(false)
let resizeFrame = 0
let pendingAgentWidth = agentWidth.value
let agentRestoreHandle: number | ReturnType<typeof setTimeout> | null = null

onMounted(async () => {
  window.addEventListener('keydown', handleWindowKeydown)
  window.addEventListener('pointerdown', handleWindowPointerDown)
  const isolated = route.meta.demo || route.meta.template || runtime.isIsolated
  if (!isolated && !auth.isAuthenticated()) {
    return
  }
  try {
    if (!isolated && !auth.user) {
      await auth.fetchProfile()
    }
    const routeNoteId = parseRouteNoteId() ?? (isolated ? defaultNoteId.value : null)
    await Promise.allSettled([
      workspace.init(),
      routeNoteId == null ? Promise.resolve() : workspace.openNote(routeNoteId),
    ])
    workspaceInitialized.value = true
    if (restoreAgentAfterInit && canUseAgent.value) scheduleAgentRestore()
    if (mode.value === 'DEMO') void runtime.refreshQuota()
  } catch (error) {
    handleRequestFailure(error)
  }
})

watch(
  () => route.params.noteId,
  () => {
    if (!workspaceInitialized.value) return
    const noteId = parseRouteNoteId()
    if (noteId == null) {
      if (activeNoteId.value != null) workspace.closeNote()
      return
    }
    if (noteId !== activeNoteId.value) {
      void workspace.openNote(noteId).catch(handleRequestFailure)
    }
  },
)

watch(activeNoteId, (noteId) => {
  if (!workspaceInitialized.value) return
  const routeNoteId = parseRouteNoteId()
  const homeName = route.meta.demo ? 'demo-workspace' : route.meta.template ? 'admin-template' : 'workspace'
  const noteName = route.meta.demo
    ? 'demo-workspace-note'
    : route.meta.template
      ? 'admin-template-note'
      : 'workspace-note'
  if (noteId == null) {
    if (routeNoteId != null) void router.push({ name: homeName })
    return
  }
  if (routeNoteId !== noteId) {
    void router.push({ name: noteName, params: { noteId } })
  }
})

// The tab title follows the open page; without it every tab reads "LightBox 拾光".
watch(
  activeNote,
  (note) => {
    document.title = note ? `${displayNoteTitle(note.title)} · LightBox` : 'LightBox 拾光'
  },
  { immediate: true },
)

/** Announced to screen readers when the open page changes. */
const routeAnnouncement = computed(() =>
  activeNote.value ? `已打开页面：${displayNoteTitle(activeNote.value.title)}` : '',
)

onBeforeUnmount(() => {
  document.title = 'LightBox 拾光'
  window.removeEventListener('keydown', handleWindowKeydown)
  window.removeEventListener('pointerdown', handleWindowPointerDown)
  cancelAnimationFrame(resizeFrame)
  if (agentRestoreHandle != null) {
    if ('cancelIdleCallback' in window && typeof agentRestoreHandle === 'number') {
      window.cancelIdleCallback(agentRestoreHandle)
    } else {
      clearTimeout(agentRestoreHandle)
    }
  }
})

watch(sidebarCollapsed, (value) => {
  localStorage.setItem('lightbox_sidebar_collapsed', String(value))
})

watch(agentFullscreen, (value) => {
  localStorage.setItem('lightbox_agent_fullscreen', String(value))
})

watch(agentVisible, (value) => {
  localStorage.setItem('lightbox_agent_panel_open', String(value))
})

async function openNoteFromSearch(noteId: number, keyword?: string) {
  searchVisible.value = false
  closeActivePanel()
  try {
    await workspace.selectNote(noteId)
  } catch (error) {
    handleRequestFailure(error)
    return
  }
  const query = keyword?.trim()
  if (query) editorRef.value?.revealSearchMatch(query)
}

async function openHistory() {
  if (activePanel.value === 'history') {
    closeActivePanel()
    return
  }
  if (!activeNoteId.value) return
  agentVisible.value = false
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

function openNotesFromSidebar() {
  openListPanel()
  mobileSidebarOpen.value = false
}

function openTrashFromSidebar() {
  openTrashPanelSafely()
  mobileSidebarOpen.value = false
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
  agentVisible.value = false
  try {
    await workspace.loadTrash(true)
    activePanel.value = 'trash'
  } catch (error) {
    handleRequestFailure(error)
  }
}

function openSearch() {
  mobileSidebarOpen.value = false
  closeActivePanel()
  searchVisible.value = true
}

function createNoteFromCommand() {
  runAsyncAction(() => workspace.createNote(), '新建页面失败')
}

function openAi() {
  if (!canUseAgent.value) {
    toast.warning('当前演示未开放 AI 能力')
    return
  }
  mobileSidebarOpen.value = false
  closeActivePanel()
  agentVisible.value = true
}

function askAgent(question: string) {
  if (!canUseAgent.value) {
    toast.warning('当前演示未开放 AI 能力')
    return
  }
  searchVisible.value = false
  mobileSidebarOpen.value = false
  closeActivePanel()
  agentPromptRequest.value = { text: question, seq: (agentPromptRequest.value?.seq ?? 0) + 1 }
  agentVisible.value = true
}

async function resetDemoWorkspace() {
  const confirmed = window.confirm('将工作区重置为发布快照？未保存更改会丢失。')
  if (!confirmed) return
  await runAsyncAction(async () => {
    const result = await runtime.resetWorkspace()
    await workspace.init()
    if (result.defaultNoteId != null) {
      await workspace.openNote(result.defaultNoteId)
    } else {
      workspace.closeNote()
    }
    toast.success('演示工作区已重置')
  }, '重置失败')
}

async function exitIsolatedMode() {
  if (mode.value === 'DEMO') {
    await runtime.endDemoSession()
    await router.replace({ name: 'demo-entry' })
    return
  }
  if (mode.value === 'TEMPLATE') {
    runtime.endTemplateSession()
    await router.replace({ name: 'admin-demo-content' })
  }
}

async function openNoteFromAgent(noteId: number) {
  closeActivePanel()
  try {
    await workspace.selectNote(noteId)
    if (unavailableAgentNoteIds.value.has(noteId)) {
      const next = new Set(unavailableAgentNoteIds.value)
      next.delete(noteId)
      unavailableAgentNoteIds.value = next
    }
  } catch (error) {
    const status = getHttpStatus(error)
    if (status === 403 || status === 404) {
      unavailableAgentNoteIds.value = new Set(unavailableAgentNoteIds.value).add(noteId)
      toast.warning('该引用笔记已删除或无权访问')
    }
    handleRequestFailure(error)
  }
}

/**
 * An approved Agent action writes server-side; the editor is reloaded by
 * openNoteFromAgent, but the sidebar tree and the flat list keep the snapshot
 * from before the write. Without this a newly created page exists only in the
 * database until the next full refresh.
 */
function onAgentNoteChanged() {
  void Promise.allSettled([workspace.loadNoteTree(), workspace.loadNotes(false, { activate: false })])
}

function toggleAgentFullscreen() {
  agentFullscreen.value = !agentFullscreen.value
}

function startAgentResize(event: PointerEvent) {
  if (agentFullscreen.value) return
  event.preventDefault()
  const startX = event.clientX
  const startWidth = agentWidth.value
  const onMove = (moveEvent: PointerEvent) => {
    pendingAgentWidth = Math.min(560, Math.max(380, startWidth + startX - moveEvent.clientX))
    if (resizeFrame) return
    resizeFrame = requestAnimationFrame(() => {
      agentWidth.value = pendingAgentWidth
      resizeFrame = 0
    })
  }
  const finishResize = () => {
    window.removeEventListener('pointermove', onMove)
    window.removeEventListener('pointerup', finishResize)
    window.removeEventListener('pointercancel', finishResize)
    if (resizeFrame) {
      cancelAnimationFrame(resizeFrame)
      resizeFrame = 0
    }
    agentWidth.value = pendingAgentWidth
    localStorage.setItem('lightbox_agent_panel_width', String(pendingAgentWidth))
  }
  window.addEventListener('pointermove', onMove)
  window.addEventListener('pointerup', finishResize, { once: true })
  window.addEventListener('pointercancel', finishResize, { once: true })
}

function handleAgentResizeKeydown(event: KeyboardEvent) {
  let nextWidth = agentWidth.value
  if (event.key === 'ArrowLeft') nextWidth += 16
  else if (event.key === 'ArrowRight') nextWidth -= 16
  else if (event.key === 'Home') nextWidth = 380
  else if (event.key === 'End') nextWidth = 560
  else return
  event.preventDefault()
  agentWidth.value = Math.min(560, Math.max(380, nextWidth))
  pendingAgentWidth = agentWidth.value
  localStorage.setItem('lightbox_agent_panel_width', String(agentWidth.value))
}

function readAgentWidth() {
  const value = Number(localStorage.getItem('lightbox_agent_panel_width'))
  return Number.isFinite(value) ? Math.min(560, Math.max(380, value)) : 440
}

function readSidebarCollapsed() {
  return localStorage.getItem('lightbox_sidebar_collapsed') === 'true'
}

function readAgentFullscreen() {
  return localStorage.getItem('lightbox_agent_fullscreen') === 'true'
}

function readAgentVisible() {
  return localStorage.getItem('lightbox_agent_panel_open') === 'true'
}

function scheduleAgentRestore() {
  const restore = () => {
    agentRestoreHandle = null
    agentVisible.value = true
  }
  if ('requestIdleCallback' in window) {
    agentRestoreHandle = window.requestIdleCallback(restore, { timeout: 1500 })
  } else {
    agentRestoreHandle = globalThis.setTimeout(restore, 0)
  }
}

function toggleSidebarCollapsed() {
  sidebarCollapsed.value = !sidebarCollapsed.value
}

function parseRouteNoteId() {
  const raw = Array.isArray(route.params.noteId) ? route.params.noteId[0] : route.params.noteId
  if (typeof raw !== 'string') return null
  const value = Number(raw)
  return Number.isSafeInteger(value) && value > 0 ? value : null
}

function openInspector() {
  mobileSidebarOpen.value = false
  agentVisible.value = false
  inspectorFocusSection.value = null
  activePanel.value = activePanel.value === 'inspector' ? null : 'inspector'
}

function openShareSettings() {
  if (!canShare.value) {
    toast.warning('当前演示未开放分享能力')
    return
  }
  agentVisible.value = false
  inspectorFocusSection.value = 'share'
  inspectorFocusRequest.value += 1
  activePanel.value = 'inspector'
}

function openTagManager() {
  mobileSidebarOpen.value = false
  closeActivePanel()
  tagManagerVisible.value = true
}

function flushEditorBeforePanelChange() {
  return (
    editorRef.value?.flushPendingSave(true).catch((error) => {
      reportAsyncActionError(error, '保存当前笔记失败')
      return false
    }) ?? Promise.resolve(true)
  )
}

async function onHistoryRestored() {
  closeActivePanel()
  try {
    await workspace.reloadActiveNote()
    toast.success('已恢复到该版本')
  } catch (error) {
    handleRequestFailure(error)
  }
}

function handleRequestFailure(error: unknown) {
  if (getHttpStatus(error) === 401) {
    if (mode.value === 'DEMO') {
      void runtime.endDemoSession()
      void router.replace({ name: 'demo-entry' })
      return
    }
    if (mode.value === 'TEMPLATE') {
      runtime.endTemplateSession()
      void router.replace({ name: 'admin-demo-content' })
      return
    }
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
  if (activePanel.value === 'trash') workspace.setSurface('notes')
  activePanel.value = null
}

function handleWindowKeydown(event: KeyboardEvent) {
  // An IME owns Enter/Escape and the arrow keys until its candidate window
  // closes; the global shortcuts must not fire on those keydowns.
  if (isComposingKey(event)) return
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault()
    openSearch()
    return
  }
  if ((event.ctrlKey || event.metaKey) && !event.shiftKey && event.key.toLowerCase() === 'n') {
    event.preventDefault()
    createNoteFromCommand()
    return
  }
  if ((event.ctrlKey || event.metaKey) && event.shiftKey && event.key.toLowerCase() === 'a') {
    event.preventDefault()
    openAi()
    return
  }
  if (event.key === 'Escape') {
    // A dialog or drawer on top owns the key; closing the agent behind it was
    // the old behaviour when every overlay listened on `window` itself.
    if (hasEscapeLayer()) return
    if (activePanel.value) closeActivePanel()
    else if (agentFullscreen.value) agentFullscreen.value = false
    else agentVisible.value = false
  }
}

function toggleMobileSidebar() {
  mobileSidebarOpen.value = !mobileSidebarOpen.value
}

function retryEditorSave() {
  void editorRef.value?.retrySave().catch((error) => {
    reportAsyncActionError(error, '保存当前笔记失败')
  })
}

function retryWorkspaceLoad() {
  runAsyncAction(async () => {
    workspace.clearLoadError()
    await workspace.init()
    const noteId = parseRouteNoteId()
    if (noteId != null) await workspace.openNote(noteId)
  }, '工作区重新加载失败')
}

function openHistorySafely() {
  runAsyncAction(openHistory, '历史版本打开失败')
}

function openTrashPanelSafely() {
  runAsyncAction(openTrashPanel, '回收站打开失败')
}

function handleWindowPointerDown(event: PointerEvent) {
  if (activePanel.value !== 'notes') return
  const target = event.target as Element | null
  if (
    target?.closest(
      '.workspace-popover, .toolbar-list-button, .toolbar-share-button, .toolbar-share-status, .toolbar-inspector-button, .toolbar-history-button',
    )
  )
    return
  closeActivePanel()
}
</script>

<template>
  <div
    class="workspace-shell"
    :class="{
      'workspace-shell--side-panel': sidePanelVisible && !agentFullscreen,
      'workspace-shell--sidebar-collapsed': sidebarCollapsed,
      'workspace-shell--banner': Boolean(bannerText),
    }"
    :style="workspaceStyle"
  >
    <a class="lb-skip-link" href="#workspace-main">跳到正文</a>
    <div v-if="bannerText" class="runtime-banner">
      <div class="runtime-banner__text">
        <strong>{{ bannerText }}</strong>
        <span v-if="expiresAt">到期 {{ formatTime(expiresAt) }}</span>
        <span v-if="quota"
          >AI 配额 会话 {{ quota.sessionRemaining }}/{{ quota.sessionLimit }} · 日 {{ quota.dailyRemaining }}/{{
            quota.dailyLimit
          }}</span
        >
      </div>
      <div class="runtime-banner__actions">
        <button v-if="canResetDemo" type="button" @click="resetDemoWorkspace">重置</button>
        <button v-if="mode === 'DEMO' || mode === 'TEMPLATE'" type="button" @click="exitIsolatedMode">
          {{ mode === 'TEMPLATE' ? '退出模板' : '结束演示' }}
        </button>
      </div>
    </div>
    <Transition name="workspace-backdrop">
      <button
        v-if="mobileSidebarOpen"
        type="button"
        class="mobile-sidebar-backdrop"
        aria-label="关闭工作区导航"
        @click="mobileSidebarOpen = false"
      />
    </Transition>
    <div
      ref="sidebarHostRef"
      class="workspace-sidebar-host"
      :class="{ 'workspace-sidebar-host--open': mobileSidebarOpen }"
    >
      <WorkspaceSidebar
        @search="openSearch"
        @ai="openAi"
        @notes="openNotesFromSidebar"
        @trash="openTrashFromSidebar"
        @manage-tags="openTagManager"
        @collapse="toggleSidebarCollapsed"
      />
    </div>

    <main
      id="workspace-main"
      tabindex="-1"
      class="workspace-main"
      :class="{ 'workspace-main--side-panel': sidePanelVisible && !agentFullscreen }"
    >
      <h1 class="lb-sr-only">{{ activeNote ? displayNoteTitle(activeNote.title) : 'LightBox 工作区' }}</h1>
      <p class="lb-sr-only" role="status" aria-live="polite">{{ routeAnnouncement }}</p>
      <DocumentToolbar
        :save-status="editorSaveStatus"
        :sidebar-collapsed="sidebarCollapsed"
        @notes="toggleNoteSwitcher"
        @share="openShareSettings"
        @inspector="openInspector"
        @history="openHistorySafely"
        @retry-save="retryEditorSave"
        @menu="toggleMobileSidebar"
        @toggle-sidebar="toggleSidebarCollapsed"
      />
      <div v-if="loadError" class="workspace-error" role="status">
        <span>{{ loadError }}</span>
        <button type="button" @click="retryWorkspaceLoad">重试</button>
      </div>
      <Transition name="workspace-panel" mode="out-in">
        <div
          v-if="activePanel === 'notes'"
          :key="activePanel"
          class="workspace-popover"
          :class="`workspace-popover--${activePanel}`"
          @pointerdown.stop
        >
          <NoteSwitcher @close="closeActivePanel" />
        </div>
      </Transition>
      <NoteEditor ref="editorRef" @save-status="editorSaveStatus = $event" />
    </main>

    <Transition name="side-panel">
      <aside
        v-if="sidePanelVisible"
        class="workspace-agent"
        :class="{ 'workspace-agent--fullscreen': agentFullscreen }"
      >
        <div
          v-if="agentVisible && !agentFullscreen"
          class="agent-resizer"
          role="separator"
          tabindex="0"
          aria-label="调整 Agent 面板宽度"
          aria-orientation="vertical"
          :aria-valuemin="380"
          :aria-valuemax="560"
          :aria-valuenow="agentWidth"
          @pointerdown="startAgentResize"
          @keydown="handleAgentResizeKeydown"
        />
        <Transition name="panel-content" mode="out-in">
          <AgentPanel
            v-if="agentVisible"
            key="agent"
            v-model="agentVisible"
            :current-note-id="activeNoteId"
            :current-note-title="activeNote?.title"
            :unavailable-note-ids="[...unavailableAgentNoteIds]"
            :prompt-request="agentPromptRequest"
            @open-note="openNoteFromAgent"
            @note-changed="onAgentNoteChanged"
            @toggle-fullscreen="toggleAgentFullscreen"
          />
          <div v-else :key="contextPanel ?? 'context'" class="workspace-context-panel">
            <NoteInspector
              v-if="contextPanel === 'inspector'"
              :flush-pending-save="flushEditorBeforePanelChange"
              :focus-section="inspectorFocusSection"
              :focus-request="inspectorFocusRequest"
              @close="closeActivePanel"
              @history="openHistorySafely"
              @manage-tags="openTagManager"
              @navigate="editorRef?.scrollToHeading($event)"
            />
            <HistoryPanel
              v-else-if="contextPanel === 'history'"
              :note-id="activeNoteId"
              @close="closeActivePanel"
              @restored="onHistoryRestored"
            />
            <TrashList v-else-if="contextPanel === 'trash'" @close="closeActivePanel" @restored="closeActivePanel" />
          </div>
        </Transition>
      </aside>
    </Transition>

    <SearchDialog
      v-model="searchVisible"
      :recent-notes="notes"
      @open-note="openNoteFromSearch"
      @new-note="createNoteFromCommand"
      @open-ai="openAi"
      @ask-ai="askAgent"
      @open-trash="openTrashPanelSafely"
    />
    <TagManager v-model="tagManagerVisible" />
    <UndoToastHost />
    <ContextMenuHost />
  </div>
</template>

<style scoped>
.workspace-shell {
  position: relative;
  display: grid;
  grid-template-columns: var(--workspace-sidebar-width) minmax(0, 1fr);
  height: 100vh;
  /* Mobile browsers size 100vh to the toolbar-retracted viewport, which clips
     the composer and the end of the editor. dvh follows the visible area. */
  height: 100dvh;
  min-width: 0;
  overflow: hidden;
  background: var(--lb-app-bg);
  transition: grid-template-columns var(--lb-motion-panel);
}

.workspace-shell--banner {
  grid-template-rows: auto minmax(0, 1fr);
}

/* The skip link targets <main>; the container is not a control, so it should
   not paint a ring after taking programmatic focus. */
.workspace-main:focus {
  outline: none;
}

.runtime-banner {
  grid-column: 1 / -1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 16px;
  background: var(--lb-yellow-bg);
  color: var(--lb-yellow-text);
  border-bottom: 1px solid color-mix(in srgb, var(--lb-yellow-text) 14%, transparent);
  font-size: 13px;
}

.runtime-banner__text {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  min-width: 0;
}

.runtime-banner__actions {
  display: flex;
  gap: 8px;
  flex-shrink: 0;
}

.runtime-banner__actions button {
  height: 28px;
  padding: 0 10px;
  border: 1px solid color-mix(in srgb, var(--lb-yellow-text) 24%, transparent);
  border-radius: var(--lb-radius-sm);
  background: color-mix(in srgb, var(--lb-surface) 55%, transparent);
  color: var(--lb-yellow-text);
  cursor: pointer;
}

.workspace-shell--side-panel .workspace-main :deep(.document-body) {
  /* Keep readable column width; only side margins shrink when panel opens */
  width: min(var(--lb-content-max-width), 100%);
}

.workspace-shell--side-panel {
  grid-template-columns: var(--workspace-sidebar-width) minmax(0, 1fr);
}

.workspace-main {
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  background: var(--lb-editor-bg);
}

.workspace-main--side-panel {
  /* Keep editor geometry stable: reserve overlay width so body does not reflow into a third grid column. */
  padding-right: var(--side-panel-width);
}

.workspace-sidebar-host {
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  opacity: 1;
  transition:
    opacity var(--lb-motion-fast),
    visibility 0s linear;
}

.workspace-sidebar-host > :deep(.workspace-sidebar) {
  width: 100%;
}

.workspace-shell--sidebar-collapsed .workspace-sidebar-host {
  visibility: hidden;
  pointer-events: none;
  opacity: 0;
  transition:
    opacity var(--lb-motion-fast),
    visibility 0s linear var(--lb-motion-panel);
}

.mobile-sidebar-backdrop {
  display: none;
}

.workspace-agent {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  z-index: var(--lb-z-panel);
  width: var(--side-panel-width);
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  border-left: 1px solid var(--lb-border);
  background: var(--lb-surface);
}

.side-panel-enter-active,
.side-panel-leave-active {
  transition:
    opacity var(--lb-motion-panel),
    transform var(--lb-motion-panel);
}

.side-panel-enter-from,
.side-panel-leave-to {
  opacity: 0;
  transform: translateX(8px);
}

.panel-content-enter-active,
.panel-content-leave-active {
  transition:
    opacity var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.panel-content-enter-from {
  opacity: 0;
  transform: translateX(8px);
}

.panel-content-leave-to {
  opacity: 0;
  transform: translateX(-5px);
}

.workspace-context-panel {
  width: 100%;
  height: 100%;
  overflow: hidden;
  background: var(--lb-surface);
}

.workspace-shell--side-panel .workspace-main :deep(.editor-pane) {
  scrollbar-color: transparent transparent;
}

.workspace-shell--side-panel .workspace-main :deep(.editor-pane::-webkit-scrollbar-thumb) {
  background: transparent;
}

.workspace-shell--side-panel .workspace-main :deep(.editor-pane::-webkit-scrollbar-thumb:hover),
.workspace-shell--side-panel .workspace-main :deep(.editor-pane::-webkit-scrollbar-thumb:active) {
  background: var(--lb-scrollbar-thumb-hover);
  background-clip: content-box;
}

.workspace-agent--fullscreen {
  position: fixed;
  inset: 0;
  z-index: var(--lb-z-modal);
}

.agent-resizer {
  position: absolute;
  top: 0;
  bottom: 0;
  left: -3px;
  z-index: 5;
  width: 7px;
  cursor: col-resize;
  touch-action: none;
}

.agent-resizer::after {
  position: absolute;
  top: 0;
  bottom: 0;
  left: 3px;
  width: 1px;
  background: transparent;
  content: '';
  transition: background-color var(--lb-motion-fast);
}

.agent-resizer:hover::after {
  background: var(--lb-accent);
}

.agent-resizer:focus-visible {
  outline: 0;
}

.agent-resizer:focus-visible::after {
  width: 2px;
  background: var(--lb-accent);
}

.workspace-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--lb-space-3);
  margin: var(--lb-space-2) var(--lb-space-4) 0;
  padding: var(--lb-space-2) var(--lb-space-3);
  border: 1px solid var(--lb-danger-soft);
  border-radius: var(--lb-radius-sm);
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
  font-size: 12px;
}

.workspace-error button {
  min-height: 30px;
  flex-shrink: 0;
  border: 1px solid color-mix(in srgb, var(--lb-danger) 28%, transparent);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface);
  padding: 0 10px;
  color: var(--lb-danger);
  cursor: pointer;
}

.workspace-popover {
  position: absolute;
  top: var(--lb-toolbar-height);
  z-index: var(--lb-z-panel);
  contain: layout;
  overflow: visible;
}

.workspace-popover--notes {
  left: 14px;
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

.workspace-backdrop-enter-active,
.workspace-backdrop-leave-active {
  transition: opacity var(--lb-motion-fast);
}

.workspace-backdrop-enter-from,
.workspace-backdrop-leave-to {
  opacity: 0;
}

@media (max-width: 860px) {
  .workspace-shell {
    grid-template-columns: var(--workspace-sidebar-width) minmax(0, 1fr);
  }

  .workspace-shell--side-panel {
    grid-template-columns: var(--workspace-sidebar-width) minmax(0, 1fr);
  }

  .workspace-agent {
    width: min(var(--side-panel-width), 42vw);
    min-width: 340px;
  }
}

@media (max-width: 768px) {
  .workspace-main--side-panel {
    padding-right: 0;
  }

  .workspace-shell {
    grid-template-columns: 1fr;
    transition: none;
  }

  .workspace-shell--side-panel {
    grid-template-columns: 1fr;
  }

  .workspace-agent {
    width: 100%;
    min-width: 0;
    border-left: 0;
    box-shadow: none;
  }

  .workspace-sidebar-host {
    position: fixed;
    top: 0;
    bottom: 0;
    left: 0;
    z-index: calc(var(--lb-z-modal) + 1);
    width: min(280px, calc(100vw - 48px));
    transform: translateX(-100%);
    transition: transform var(--lb-motion-fast);
  }

  .workspace-shell--sidebar-collapsed .workspace-sidebar-host {
    visibility: visible;
    pointer-events: auto;
    opacity: 1;
    transition: transform var(--lb-motion-fast);
  }

  .workspace-sidebar-host--open {
    transform: translateX(0);
  }

  .mobile-sidebar-backdrop {
    position: fixed;
    inset: 0;
    z-index: var(--lb-z-modal);
    display: block;
    border: 0;
    background: rgba(30, 31, 33, 0.28);
  }

  .workspace-context-panel {
    position: fixed;
    inset: 0;
    z-index: var(--lb-z-modal);
  }
}
</style>
