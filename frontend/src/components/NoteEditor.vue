<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { toast } from '@/utils/toast'
import {
  ArrowDown,
  ArrowLeft,
  ArrowRight,
  ArrowUp,
  Copy,
  FileText,
  Link,
  MessageCircle,
  MessageSquareText,
  Scissors,
  Send,
  Sparkles,
  StickyNote,
  Trash2,
} from '@lucide/vue'
// Vditor is ~294 kB (72 kB gzip). Import it lazily in initEditor so entering the
// workspace without opening a note never downloads the editor bundle.
import type Vditor from 'vditor'
import { updateNote, getNoteDetail, createNote } from '@/api/note'
import { uploadImage } from '@/api/file'
import { isHttpStatus } from '@/api/http'
import { useWorkspaceStore } from '@/stores/workspace'
import { copyText } from '@/utils/clipboard'
import { formatShortTime } from '@/utils/formatTime'
import { isComposingKey } from '@/utils/keyboard'
import { markImagesLazy } from '@/utils/lazyImages'
import { operateAiText } from '@/api/agent'
import { useNoteDrafts } from '@/composables/editor/useNoteDrafts'
import { usePageCover } from '@/composables/editor/usePageCover'
import { useTableStructure } from '@/composables/editor/useTableStructure'
import { buildSlashCommands, groupSlashCommands, type SlashCommand } from '@/composables/editor/slashCommands'
import { findNoteNode, flattenNoteTree, type NoteTreeOption } from '@/utils/noteTree'
import { withAsyncAction } from '@/utils/asyncAction'
import EditorCoverBar from '@/components/editor/EditorCoverBar.vue'
import PageChildrenNavigation from '@/components/editor/PageChildrenNavigation.vue'
import PageIconPicker from '@/components/editor/PageIconPicker.vue'
import NoteConflictDialog, { type NoteConflictSide } from '@/components/editor/NoteConflictDialog.vue'
import type { NoteDetail, TagResponse } from '@/types/api'

const AUTO_SAVE_DELAY_MS = 1200
const SLASH_MENU_WIDTH = 320
const SLASH_MENU_MAX_HEIGHT = 420
const WIKI_RESULT_LIMIT = 20
const SELECTION_TOOLBAR_WIDTH = 520
const SELECTION_TOOLBAR_DELAY_MS = 220

const workspace = useWorkspaceStore()
const { activeNote, noteLoading } = storeToRefs(workspace)
const emit = defineEmits<{
  (e: 'save-status', status: SaveStatus): void
}>()

type SaveStatus = 'saved' | 'saving' | 'dirty' | 'error'
type SelectionFormatCommand = 'bold' | 'italic' | 'strike' | 'inline-code' | 'quote'
type EditorSelectionMode = 'none' | 'text' | 'table' | 'code-block' | 'paragraph'

const emptySelectionFormats = (): Record<SelectionFormatCommand, boolean> => ({
  bold: false,
  italic: false,
  strike: false,
  'inline-code': false,
  quote: false,
})

const editorEl = ref<HTMLElement>()
const editorPaneEl = ref<HTMLElement>()
const detail = ref<NoteDetail | null>(null)
const title = ref('')
const openingChild = ref(false)
const childPages = computed(() =>
  detail.value ? (findNoteNode(workspace.noteTree, detail.value.id)?.children ?? []) : [],
)

async function openChildPage(noteId: number) {
  if (openingChild.value || noteLoading.value) return
  openingChild.value = true
  try {
    await withAsyncAction(async () => {
      if (!(await flushPendingSave(true))) return
      await workspace.selectNote(noteId)
      await nextTick()
      editorPaneEl.value?.scrollTo({ top: 0 })
    }, '子页面打开失败')
  } finally {
    openingChild.value = false
  }
}
const blockPlusPosition = ref({ left: 0, top: 0 })
const blockPlusVisible = ref(false)
const hoveredParagraph = ref<HTMLElement | null>(null)
let lastPlusParagraph: HTMLElement | null = null

const { pageCover, coverPickerOpen, coverPresets, loadPageCover, setPageCover, toggleCoverPicker } = usePageCover()

const { insertTableRow, insertTableColumn, deleteTableRow, deleteTableColumn } = useTableStructure((focusCell) =>
  syncTableMutation(focusCell),
)

function applyPageIcon(icon: string | null) {
  const noteId = detail.value?.id ?? activeNote.value?.id
  if (noteId == null) return
  const previous = detail.value?.icon ?? null
  if (detail.value) detail.value = { ...detail.value, icon }
  void workspace.updateNoteAppearance(noteId, { icon: icon ?? '' }).catch(() => {
    if (detail.value) detail.value = { ...detail.value, icon: previous }
    toast.error('图标保存失败')
  })
}

function applyPageCover(value: string | null) {
  const noteId = detail.value?.id ?? activeNote.value?.id
  if (noteId == null) return
  setPageCover(value)
  void workspace.updateNoteAppearance(noteId, { cover: value ?? '' }).catch(() => {
    toast.error('封面保存失败')
    loadPageCover(detail.value?.cover)
  })
}
const saveStatus = ref<SaveStatus>('saved')
const slashVisible = ref(false)
const slashQuery = ref('')
const selectedSlashIndex = ref(0)
const slashMenuPosition = ref({ left: 0, top: 12 })
const slashMenuMaxHeight = ref(SLASH_MENU_MAX_HEIGHT)
const slashMenuEl = ref<HTMLElement>()
const wikiVisible = ref(false)
const wikiQuery = ref('')
const wikiSelectedIndex = ref(0)
const wikiMenuPosition = ref({ left: 0, top: 12 })
const wikiMenuMaxHeight = ref(SLASH_MENU_MAX_HEIGHT)
const wikiMenuEl = ref<HTMLElement>()
let wikiRange: Range | null = null
let wikiRangeText = ''
const selectionToolbarVisible = ref(false)
const selectionToolbarEl = ref<HTMLElement>()
const selectionToolbarPosition = ref({ left: 0, top: 0 })
const selectionToolbarMeasuredWidth = ref(SELECTION_TOOLBAR_WIDTH)
const selectedTextForToolbar = ref('')
const linkEditorVisible = ref(false)
const linkEditorInputEl = ref<HTMLInputElement>()
const linkEditorPosition = ref({ left: 0, top: 0 })
const linkEditorUrl = ref('https://')
const linkEditorText = ref('')
let linkEditorRange: Range | null = null
const selectionFormats = ref(emptySelectionFormats())
const selectionCanFormat = ref(false)
const selectionInsideTable = ref(false)
const tableToolbarVisible = ref(false)
const tableToolbarPosition = ref({ left: 0, top: 0 })
const activeTableCell = ref<HTMLElement | null>(null)
const selectionMode = ref<EditorSelectionMode>('none')
const hoveredBlock = ref<HTMLElement | null>(null)
const selectedBlock = ref<HTMLElement | null>(null)
type SelectableBlockType = 'table' | 'code-block' | 'paragraph'
type SelectedBlockMeta = {
  type: SelectableBlockType
  index: number
  signature: string
}

const selectedBlockMeta = ref<SelectedBlockMeta | null>(null)
const blockHandlePosition = ref({ left: 0, top: 0 })
let hoverClearTimer: ReturnType<typeof setTimeout> | null = null
let handlePositionFrame: number | null = null
let selectionToolbarRange: Range | null = null
let pointerMoveFrame: number | null = null
let pendingPointerMove: { x: number; y: number; target: Element | null } | null = null
let lastPointerKey = ''
let selectionChangeFrame: number | null = null
let viewportFrame: number | null = null

let vditor: Vditor | null = null
let editorReady = false
let editorLoading = false
/** Cached Vditor IR content root; reset whenever the editor is torn down. */
let contentRoot: HTMLElement | null = null
let syncingEditor = false
let syncingState = false
let pendingContent = ''
let lastSavedFingerprint = ''
let saveTimer: ReturnType<typeof setTimeout> | null = null
let inFlightSave: Promise<boolean> | null = null
let queuedSave = false
let editorEventsBound = false
let editorEventTarget: HTMLElement | null = null
let editorSyncSeq = 0
let activeNoteSyncSeq = 0
let slashRange: Range | null = null
let slashSelectionFrame: number | null = null
let slashClampFrame: number | null = null
let wikiClampFrame: number | null = null
let textActionRange: Range | null = null
let selectionToolbarTimer: number | null = null
let searchRevealSeq = 0
let searchDismissHandler: ((event: Event) => void) | null = null

watch(saveStatus, (status) => emit('save-status', status), { immediate: true })
watch(selectedSlashIndex, () => {
  if (!slashVisible.value) return
  void nextTick(() => scrollSelectedSlashIntoView())
})

const wikiPageResults = computed<NoteTreeOption[]>(() => {
  const currentId = detail.value?.id
  const query = wikiQuery.value.trim().toLowerCase()
  const pages = flattenNoteTree(workspace.noteTree).filter((page) => page.id !== currentId)
  if (!query) return pages.slice(0, WIKI_RESULT_LIMIT)
  return pages
    .map((page) => {
      const title = page.title.toLowerCase()
      const rank = title.startsWith(query) ? 2 : title.includes(query) ? 1 : 0
      return { page, rank, index: title.indexOf(query) }
    })
    .filter((entry) => entry.rank > 0)
    .sort((a, b) => b.rank - a.rank || a.index - b.index || a.page.title.localeCompare(b.page.title))
    .slice(0, WIKI_RESULT_LIMIT)
    .map((entry) => entry.page)
})

watch(wikiQuery, () => {
  wikiSelectedIndex.value = 0
})

watch(wikiSelectedIndex, () => {
  if (!wikiVisible.value) return
  void nextTick(() => scrollSelectedWikiIntoView())
})

watch(wikiVisible, (visible) => {
  if (!visible) return
  void nextTick(() => scrollSelectedWikiIntoView())
})

const slashCommands = computed(() =>
  buildSlashCommands({
    insertImageFromPicker,
    createSubPage,
    runAiSlashCommand,
  }),
)
const filteredSlashCommands = computed(() => {
  const query = slashQuery.value.trim().toLowerCase()
  if (!query) return slashCommands.value
  return slashCommands.value.filter((command) => {
    return command.key.includes(query) || command.label.toLowerCase().includes(query)
  })
})

const slashMenuStyle = computed(() => ({
  left: `${slashMenuPosition.value.left}px`,
  top: `${slashMenuPosition.value.top}px`,
  maxHeight: `${slashMenuMaxHeight.value}px`,
}))

const wikiMenuStyle = computed(() => ({
  left: `${wikiMenuPosition.value.left}px`,
  top: `${wikiMenuPosition.value.top}px`,
  maxHeight: `${wikiMenuMaxHeight.value}px`,
}))

const selectionToolbarStyle = computed(() => ({
  left: `${selectionToolbarPosition.value.left}px`,
  top: `${selectionToolbarPosition.value.top}px`,
}))

const linkEditorStyle = computed(() => ({
  left: `${linkEditorPosition.value.left}px`,
  top: `${linkEditorPosition.value.top}px`,
}))

const tableToolbarStyle = computed(() => ({
  left: `${tableToolbarPosition.value.left}px`,
  top: `${tableToolbarPosition.value.top}px`,
}))
const activeTableRowIsHeader = computed(() => Boolean(activeTableCell.value?.closest('thead')))
const blockHandleStyle = computed(() => ({
  left: `${blockHandlePosition.value.left}px`,
  top: `${blockHandlePosition.value.top}px`,
}))
const blockPlusStyle = computed(() => ({
  left: `${blockPlusPosition.value.left}px`,
  top: `${blockPlusPosition.value.top}px`,
}))
const activeBlock = computed(() => selectedBlock.value ?? hoveredBlock.value)
const activeSelectableType = computed<SelectableBlockType | null>(() => {
  return selectedBlockMeta.value?.type ?? getSelectableBlockType(activeBlock.value)
})
const blockHandleVisible = computed(
  () => Boolean(selectedBlockMeta.value || activeBlock.value) && selectionMode.value !== 'text',
)
const blockHandleLabel = computed(() => {
  if (activeSelectableType.value === 'table') return '选择整个表格区块'
  if (activeSelectableType.value === 'code-block') return '选择整个代码区块'
  return '选择整个区块'
})

const slashCommandGroups = computed(() => groupSlashCommands(filteredSlashCommands.value))

watch(filteredSlashCommands, () => {
  selectedSlashIndex.value = 0
})

async function initEditor() {
  if (!editorEl.value || vditor || editorLoading) {
    return
  }
  editorLoading = true
  try {
    const [{ default: VditorCtor }] = await Promise.all([import('vditor'), import('vditor/dist/index.css')])
    const host = editorEl.value
    // The note (and so the host element) may be gone by the time the chunk lands.
    if (!host || vditor) return
    vditor = new VditorCtor(host, {
      cdn: __VDITOR_CDN__,
      mode: 'ir',
      placeholder: '按 / 插入区块',
      cache: { enable: false },
      height: '100%',
      tab: '    ',
      toolbarConfig: { pin: true },
      counter: { enable: false },
      preview: { hljs: { style: 'github' } },
      upload: {
        handler: async (files: File[]) => {
          try {
            const res = await uploadImage(files[0])
            vditor?.insertValue(res.markdown || `![](${res.url})`)
          } catch {
            toast.error('图片上传失败')
          }
          return null
        },
      },
      input: (value: string) => {
        if (syncingEditor) {
          return
        }
        pendingContent = value
        updateSlashStateFromValue()
        scheduleSave()
        window.requestAnimationFrame(() => refreshSelectedBlockHandle())
      },
      after: () => {
        editorReady = true
        // Ctrl/⌘+K is the workspace search shortcut. Vditor binds the same keys
        // to its link action, so one press opened the search dialog and the link
        // editor together; links stay reachable through the selection toolbar.
        // The editor's own options only exist once this callback runs.
        const linkToolbarItem = vditor?.vditor.options.toolbar?.find(
          (item) => typeof item !== 'string' && item.name === 'link',
        )
        if (linkToolbarItem && typeof linkToolbarItem !== 'string') linkToolbarItem.hotkey = ''
        // Vditor finishes building its IR DOM here; drop any pre-init cache entry.
        contentRoot = null
        bindEditorEvents()
        // Images arrive with the note and again while editing; run them through
        // the lazy policy once per frame instead of once per mutation.
        imageObserver = new MutationObserver(scheduleImageMarking)
        imageObserver.observe(host, { childList: true, subtree: true })
        if (detail.value) {
          setEditorValue(detail.value.contentMd || '')
        }
        scheduleImageMarking()
      },
    })
  } finally {
    editorLoading = false
  }
}

function setEditorValue(value: string) {
  if (!vditor) return
  syncingEditor = true
  const syncSeq = ++editorSyncSeq
  try {
    vditor.setValue(value)
  } finally {
    window.setTimeout(() => {
      if (syncSeq === editorSyncSeq) {
        syncingEditor = false
      }
    }, 0)
  }
  scheduleImageMarking()
}

let imageObserver: MutationObserver | null = null
let imageFrame: number | null = null

/** One rAF per burst of DOM mutations, then mark whatever images are present. */
function scheduleImageMarking() {
  if (imageFrame != null) return
  imageFrame = window.requestAnimationFrame(() => {
    imageFrame = null
    markImagesLazy(editorEl.value)
  })
}

function updateSlashStateFromValue() {
  scheduleSlashSelectionUpdate()
}

function bindEditorEvents() {
  if (!editorEl.value || editorEventsBound) return
  editorEventTarget = editorEl.value.parentElement || editorEl.value
  editorEventTarget.addEventListener('keydown', onEditorKeydown)
  editorEventTarget.addEventListener('keyup', onEditorKeyup)
  editorEventTarget.addEventListener('input', scheduleSlashSelectionUpdate)
  editorEventTarget.addEventListener('compositionend', scheduleSlashSelectionUpdate)
  editorEventTarget.addEventListener('mouseup', scheduleSlashSelectionUpdate)
  editorEventTarget.addEventListener('click', onEditorClick)
  // Capture-phase pointer tracking so block handles work even when Vditor
  // nodes stop bubbling or the shell only receives sparse moves.
  editorEventTarget.addEventListener('pointermove', onEditorShellPointerMove, true)
  editorEventTarget.addEventListener('pointerleave', onEditorShellPointerLeave, true)
  document.addEventListener('selectionchange', onSelectionChange)
  window.addEventListener('keydown', onBlockSelectionKeydown, true)
  editorEventsBound = true
}

function unbindEditorEvents() {
  if (!editorEventTarget || !editorEventsBound) return
  editorEventTarget.removeEventListener('keydown', onEditorKeydown)
  editorEventTarget.removeEventListener('keyup', onEditorKeyup)
  editorEventTarget.removeEventListener('input', scheduleSlashSelectionUpdate)
  editorEventTarget.removeEventListener('compositionend', scheduleSlashSelectionUpdate)
  editorEventTarget.removeEventListener('mouseup', scheduleSlashSelectionUpdate)
  editorEventTarget.removeEventListener('click', onEditorClick)
  editorEventTarget.removeEventListener('pointermove', onEditorShellPointerMove, true)
  editorEventTarget.removeEventListener('pointerleave', onEditorShellPointerLeave, true)
  document.removeEventListener('selectionchange', onSelectionChange)
  window.removeEventListener('keydown', onBlockSelectionKeydown, true)
  cancelSlashSelectionUpdate()
  cancelSelectionChangeFrame()
  editorEventsBound = false
  editorEventTarget = null
}

function destroyEditor() {
  unbindEditorEvents()
  imageObserver?.disconnect()
  imageObserver = null
  if (imageFrame != null) {
    window.cancelAnimationFrame(imageFrame)
    imageFrame = null
  }
  cancelSearchReveal()
  hideSelectionToolbar()
  hideLinkEditor()
  hideTableToolbar()
  clearBlockSelection()
  cancelHoverClear()
  cancelHandlePositionFrame()
  cancelPointerMoveFrame()
  hoveredBlock.value = null
  markBlockHovered(null)
  vditor?.destroy()
  vditor = null
  contentRoot = null
  editorReady = false
  editorSyncSeq += 1
  syncingEditor = false
  slashRange = null
  slashVisible.value = false
  cancelSlashMenuClamp()
  closeWikiMenu()
}

const CODE_BLOCK_SELECTOR = '.vditor-ir__node[data-type="code-block"], [data-type="code-block"]'
const SELECTABLE_BLOCK_SELECTOR = `table, ${CODE_BLOCK_SELECTOR}`

/** Vditor IR content root; top-level children are the real selectable blocks. */
function getEditorContentRoot(): HTMLElement | null {
  // Called on every pointer frame and scroll tick, so keep the node instead of
  // running five querySelectors each time. A re-rendered root drops out of the
  // DOM, and `isConnected` invalidates the cache then.
  if (contentRoot?.isConnected) return contentRoot
  contentRoot = null
  if (!editorEl.value) return null
  const candidates = [
    editorEl.value.querySelector('.vditor-ir pre.vditor-reset'),
    editorEl.value.querySelector('.vditor-ir .vditor-reset'),
    editorEl.value.querySelector('pre.vditor-reset'),
    editorEl.value.querySelector('.vditor-reset'),
    editorEl.value.querySelector('[contenteditable="true"]'),
  ]
  for (const node of candidates) {
    if (node instanceof HTMLElement) {
      contentRoot = node
      return node
    }
  }
  return null
}

function isInsideEditorContent(node: Node | null): boolean {
  if (!editorEl.value || !node) return false
  const root = getEditorContentRoot()
  if (root && (root === node || root.contains(node))) return true
  return editorEl.value.contains(node)
}

/**
 * Resolve the top-level IR block under the content root.
 * Nested [data-block="0"] (e.g. p inside blockquote) must not win over the parent block.
 */
function findTopLevelBlock(target: Element | null): HTMLElement | null {
  if (!target || !isInsideEditorContent(target)) return null
  const root = getEditorContentRoot()

  // Prefer special containers when the pointer is inside them.
  const special = target.closest(SELECTABLE_BLOCK_SELECTOR)
  if (special instanceof HTMLElement && isInsideEditorContent(special)) {
    if (root) {
      let el: HTMLElement | null = special
      while (el && el.parentElement && el.parentElement !== root) {
        el = el.parentElement
      }
      if (el && el.parentElement === root) return el
    }
    return special
  }

  if (root) {
    let el: HTMLElement | null = target instanceof HTMLElement ? target : target.parentElement
    while (el && el !== root) {
      if (el.parentElement === root) {
        if (el.tagName === 'BR') return null
        return el
      }
      el = el.parentElement
    }
  }

  // Fallback: outermost data-block host (paragraphs/headings/lists/quotes).
  const blocks = [] as HTMLElement[]
  let node: HTMLElement | null = target instanceof HTMLElement ? target : target.parentElement
  while (node && node !== editorEl.value && node !== root) {
    if (node.getAttribute('data-block') === '0' || node.matches?.(SELECTABLE_BLOCK_SELECTOR)) {
      blocks.push(node)
    }
    node = node.parentElement
  }
  const outer = blocks[blocks.length - 1] ?? null
  if (!outer) return null
  if (outer.closest(SELECTABLE_BLOCK_SELECTOR) && !outer.matches(SELECTABLE_BLOCK_SELECTOR)) {
    const host = outer.closest(SELECTABLE_BLOCK_SELECTOR)
    return host instanceof HTMLElement ? host : outer
  }
  return outer
}

function getSelectableBlockType(block: HTMLElement | null): SelectableBlockType | null {
  if (!block) return null
  if (block.tagName === 'TABLE' || block.getAttribute('data-type') === 'table') return 'table'
  if (block.matches?.(CODE_BLOCK_SELECTOR) || block.getAttribute('data-type') === 'code-block') {
    return 'code-block'
  }

  const root = getEditorContentRoot()
  if (root && block.parentElement === root) {
    // Any other top-level IR node is a document block (p/h*/ul/ol/blockquote/hr/math...).
    return 'paragraph'
  }

  if (block.matches?.('[data-block="0"]') || block.getAttribute('data-block') === '0') {
    if (block.closest('table') && block.tagName !== 'TABLE') return null
    if (block.closest(CODE_BLOCK_SELECTOR) && !block.matches?.(CODE_BLOCK_SELECTOR)) return null
    return 'paragraph'
  }
  return null
}

function listSelectableBlocks(type?: SelectableBlockType | null) {
  const root = getEditorContentRoot()
  const scope = root ?? editorEl.value
  if (!scope) return [] as HTMLElement[]

  const topLevel = root
    ? Array.from(root.children).filter((el): el is HTMLElement => el instanceof HTMLElement && el.tagName !== 'BR')
    : []

  let blocks: HTMLElement[]
  if (topLevel.length) {
    blocks = topLevel
  } else {
    const seen = new Set<HTMLElement>()
    blocks = []
    scope.querySelectorAll(`${SELECTABLE_BLOCK_SELECTOR}, [data-block="0"]`).forEach((el) => {
      if (!(el instanceof HTMLElement) || seen.has(el)) return
      // Prefer outermost data-block / special host.
      const outer = findTopLevelBlock(el)
      if (!outer || seen.has(outer)) return
      seen.add(outer)
      blocks.push(outer)
    })
  }

  if (!type) {
    return blocks.filter((block) => getSelectableBlockType(block) != null)
  }
  return blocks.filter((block) => getSelectableBlockType(block) === type)
}

function findSelectableBlock(target: Element | null) {
  const block = findTopLevelBlock(target)
  if (!block) return null
  return getSelectableBlockType(block) ? block : null
}

function findCodeBlock(target: Element | null) {
  const block = target?.closest(CODE_BLOCK_SELECTOR)
  return block instanceof HTMLElement && editorEl.value?.contains(block) ? block : null
}

function normalizeBlockSignature(text: string) {
  return text.replace(/\s+/g, ' ').trim().slice(0, 240)
}

function getBlockSignature(block: HTMLElement) {
  const type = getSelectableBlockType(block)
  if (type === 'code-block') {
    const language =
      block.querySelector('[data-type="code-block-info"]')?.textContent?.trim() ||
      block.querySelector('code')?.className ||
      ''
    const code = block.querySelector('code')?.textContent || block.textContent || ''
    return normalizeBlockSignature(`code:${language}:${code}`)
  }
  if (type === 'table') {
    return normalizeBlockSignature(`table:${block.textContent || ''}`)
  }
  if (type === 'paragraph') {
    const kind = block.getAttribute('data-type') || block.tagName.toLowerCase()
    return normalizeBlockSignature(`block:${kind}:${block.textContent || ''}`)
  }
  return normalizeBlockSignature(block.textContent || '')
}

function createSelectedBlockMeta(block: HTMLElement): SelectedBlockMeta | null {
  const type = getSelectableBlockType(block)
  if (!type) return null
  const blocks = listSelectableBlocks(type)
  let index = blocks.indexOf(block)
  if (index < 0) {
    const signature = getBlockSignature(block)
    index = blocks.findIndex((item) => getBlockSignature(item) === signature)
  }
  if (index < 0) {
    // Still allow selection even if list discovery is stale for this frame.
    return {
      type,
      index: 0,
      signature: getBlockSignature(block),
    }
  }
  return {
    type,
    index,
    signature: getBlockSignature(block),
  }
}

function cancelHoverClear() {
  if (hoverClearTimer != null) {
    clearTimeout(hoverClearTimer)
    hoverClearTimer = null
  }
}

function scheduleHoverClear() {
  cancelHoverClear()
  hoverClearTimer = setTimeout(() => {
    hoverClearTimer = null
    if (!selectedBlockMeta.value) {
      hoveredBlock.value = null
      markBlockHovered(null)
      clearParagraphHover()
    }
  }, 280)
}

function cancelHandlePositionFrame() {
  if (handlePositionFrame != null) {
    window.cancelAnimationFrame(handlePositionFrame)
    handlePositionFrame = null
  }
}

function cancelPointerMoveFrame() {
  if (pointerMoveFrame != null) {
    window.cancelAnimationFrame(pointerMoveFrame)
    pointerMoveFrame = null
  }
  pendingPointerMove = null
}

function cancelSelectionChangeFrame() {
  if (selectionChangeFrame != null) {
    window.cancelAnimationFrame(selectionChangeFrame)
    selectionChangeFrame = null
  }
}

/** Write a floating position only when it actually moved, so Teleport does not re-render. */
function setFloatingPosition(target: typeof blockHandlePosition, left: number, top: number) {
  const current = target.value
  if (current.left === left && current.top === top) return
  target.value = { left, top }
}

function positionBlockHandle(block: HTMLElement) {
  const blockRect = block.getBoundingClientRect()
  const lineHeight = Math.min(Math.max(blockRect.height, 24), 32)
  setFloatingPosition(
    blockHandlePosition,
    Math.max(8, blockRect.left - 30),
    Math.max(8, blockRect.top + Math.max(0, (lineHeight - 30) / 2)),
  )
}

function positionTableToolbarForBlock(table: HTMLElement) {
  const rect = table.getBoundingClientRect()
  tableToolbarPosition.value = {
    left: Math.min(Math.max(rect.left, 12), Math.max(window.innerWidth - 240, 12)),
    top: Math.max(rect.top - 44, 12),
  }
}

function markBlockSelected(block: HTMLElement | null) {
  if (!editorEl.value) return
  editorEl.value.querySelectorAll('.lb-block-selected').forEach((el) => el.classList.remove('lb-block-selected'))
  if (block) {
    block.classList.remove('lb-block-hover')
    block.classList.add('lb-block-selected')
  }
}

function markBlockHovered(block: HTMLElement | null) {
  if (!editorEl.value) return
  editorEl.value.querySelectorAll('.lb-block-hover').forEach((el) => {
    if (el !== block) el.classList.remove('lb-block-hover')
  })
  if (!block || block.classList.contains('lb-block-selected')) return
  block.classList.add('lb-block-hover')
}

function resolveSelectedBlock() {
  if (!selectedBlockMeta.value) return null
  const { type, index, signature } = selectedBlockMeta.value
  const blocks = listSelectableBlocks(type)
  if (!blocks.length) return null

  const byIndex = blocks[index]
  if (byIndex && getBlockSignature(byIndex) === signature) return byIndex

  const bySignature = blocks.find((block) => getBlockSignature(block) === signature)
  if (bySignature) return bySignature

  return byIndex ?? null
}

function ensureSelectedTableToolbar(block: HTMLElement) {
  if (getSelectableBlockType(block) !== 'table') {
    if (tableToolbarVisible.value) hideTableToolbar()
    return
  }

  let cell = activeTableCell.value
  if (!cell || !block.contains(cell) || !cell.isConnected) {
    cell = block.querySelector<HTMLElement>('th, td')
  }
  if (!cell) return

  activeTableCell.value = cell
  selectionMode.value = 'table'
  tableToolbarVisible.value = true
  positionTableToolbarForBlock(block)
}

function syncSelectedBlockFromDom() {
  if (!selectedBlockMeta.value) return null
  let block = selectedBlock.value
  if (!block || !block.isConnected || !editorEl.value?.contains(block)) {
    block = resolveSelectedBlock()
  } else if (getBlockSignature(block) !== selectedBlockMeta.value.signature) {
    block = resolveSelectedBlock()
  }
  if (!block) return null

  const nextMeta = createSelectedBlockMeta(block)
  if (nextMeta) selectedBlockMeta.value = nextMeta

  selectedBlock.value = block
  hoveredBlock.value = block
  cancelHoverClear()
  markBlockSelected(block)
  positionBlockHandle(block)
  selectionMode.value = selectedBlockMeta.value?.type ?? selectionMode.value
  ensureSelectedTableToolbar(block)
  return block
}

function onEditorShellPointerMove(event: PointerEvent) {
  pendingPointerMove = {
    x: event.clientX,
    y: event.clientY,
    target: event.target instanceof Element ? event.target : null,
  }
  // Pointer events fire several times per frame; resolve the hovered block once.
  if (pointerMoveFrame != null) return
  pointerMoveFrame = window.requestAnimationFrame(() => {
    pointerMoveFrame = null
    const pending = pendingPointerMove
    pendingPointerMove = null
    if (pending) processPointerMove(pending)
  })
}

function processPointerMove(pending: { x: number; y: number; target: Element | null }) {
  const target = pending.target

  if (selectedBlockMeta.value) {
    clearParagraphHover()
    return
  }

  if (target?.closest('.block-handle, .block-plus') || selectionMode.value === 'text') {
    cancelHoverClear()
    return
  }

  // Identical coordinates cannot change which block is hovered; skip the hit test.
  const pointerKey = `${pending.x}:${pending.y}`
  if (pointerKey === lastPointerKey && hoveredBlock.value) return
  lastPointerKey = pointerKey

  let block = findSelectableBlock(target)
  if (!block) {
    // When hovering padding/gap pixels, resolve via hit-test under the pointer.
    const hit = document.elementFromPoint(pending.x, pending.y)
    if (hit instanceof Element) block = findSelectableBlock(hit)
  }
  if (block) {
    cancelHoverClear()
    if (hoveredBlock.value !== block) {
      hoveredBlock.value = block
      markBlockHovered(block)
      positionBlockHandle(block)
      if (getSelectableBlockType(block) === 'paragraph') {
        hoveredParagraph.value = block
        positionBlockPlus(block)
        blockPlusVisible.value = true
      } else {
        clearParagraphHover()
      }
    }
    return
  }

  const paragraph = findParagraphBlock(target)
  if (paragraph) {
    cancelHoverClear()
    if (hoveredBlock.value !== paragraph) {
      hoveredBlock.value = paragraph
      markBlockHovered(paragraph)
      positionBlockHandle(paragraph)
      hoveredParagraph.value = paragraph
      positionBlockPlus(paragraph)
      blockPlusVisible.value = true
    }
    return
  }

  if (hoveredBlock.value != null) {
    markBlockHovered(null)
  }
  scheduleHoverClear()
}

function onEditorShellPointerLeave(event: PointerEvent) {
  lastPointerKey = ''
  const next = event.relatedTarget
  if (next instanceof Element && next.closest('.block-handle, .block-plus')) {
    cancelHoverClear()
    return
  }
  // Plus/handle live outside the shell via Teleport; only schedule clear,
  // do not immediately wipe hover state (that made the + button unclickable).
  if (!selectedBlockMeta.value) scheduleHoverClear()
}

function clearBlockSelection() {
  cancelHoverClear()
  cancelHandlePositionFrame()
  markBlockSelected(null)
  markBlockHovered(null)
  const wasTable = selectedBlockMeta.value?.type === 'table'
  selectedBlock.value = null
  selectedBlockMeta.value = null
  if (wasTable && tableToolbarVisible.value) {
    tableToolbarVisible.value = false
    activeTableCell.value = null
  }
  if (selectionMode.value === 'code-block' || selectionMode.value === 'table' || selectionMode.value === 'paragraph') {
    selectionMode.value = 'none'
  }
}

function isEventOnSelectedBlock(target: EventTarget | null) {
  const block = syncSelectedBlockFromDom()
  if (!(target instanceof Node) || !block) return false
  return block === target || block.contains(target)
}

function refreshSelectedBlockHandle() {
  const block = syncSelectedBlockFromDom()
  if (!block && selectedBlockMeta.value) {
    cancelHandlePositionFrame()
    handlePositionFrame = window.requestAnimationFrame(() => {
      handlePositionFrame = null
      syncSelectedBlockFromDom()
    })
  }
}

function selectBlock(block: HTMLElement) {
  const meta = createSelectedBlockMeta(block)
  if (!meta) return

  hideSelectionToolbar()
  markBlockHovered(null)
  markBlockSelected(null)
  window.getSelection()?.removeAllRanges()
  cancelHoverClear()

  selectedBlockMeta.value = meta
  selectedBlock.value = block
  hoveredBlock.value = block
  markBlockSelected(block)
  positionBlockHandle(block)
  selectionMode.value = meta.type
}

function toggleBlockSelection() {
  const block =
    (selectedBlockMeta.value ? syncSelectedBlockFromDom() : null) ??
    activeBlock.value ??
    (selectedBlockMeta.value ? resolveSelectedBlock() : null)
  if (!block) return
  const current = syncSelectedBlockFromDom()
  if (current && (current === block || current.contains(block) || block.contains(current))) {
    hideTableToolbar()
    clearBlockSelection()
    hoveredBlock.value = findSelectableBlock(block)
    if (hoveredBlock.value) {
      markBlockHovered(hoveredBlock.value)
      positionBlockHandle(hoveredBlock.value)
    }
    return
  }

  selectBlock(block)
  if (getSelectableBlockType(block) === 'table') {
    const firstCell = block.querySelector<HTMLElement>('th, td')
    if (firstCell) showTableToolbar(firstCell)
  } else {
    hideTableToolbar()
  }
}

function getBlockMarkdown(block: HTMLElement) {
  if (!vditor) return ''
  const clone = block.cloneNode(true) as HTMLElement
  clone.classList.remove('lb-block-selected')
  const container = document.createElement('div')
  container.appendChild(clone)
  return vditor.vditor.lute.VditorIRDOM2Md(container.innerHTML).trimEnd()
}

async function copySelectedBlock() {
  const block = syncSelectedBlockFromDom()
  if (!block) return
  const markdown = getBlockMarkdown(block)
  if (!markdown) return
  await copyText(markdown)
  toast.success('已复制整个区块')
}

function deleteSelectedBlock() {
  const block = syncSelectedBlockFromDom()
  if (!block || !vditor) return
  hideTableToolbar()
  clearBlockSelection()
  hoveredBlock.value = null
  block.remove()
  vditor.vditor.undo?.addToUndoStack(vditor.vditor)
  pendingContent = vditor.getValue()
  scheduleSave()
}

function onBlockSelectionKeydown(event: KeyboardEvent) {
  if (!selectedBlockMeta.value) return
  if (event.key === 'Escape') {
    event.preventDefault()
    event.stopPropagation()
    hideTableToolbar()
    clearBlockSelection()
    hoveredBlock.value = null
    return
  }
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'c') {
    event.preventDefault()
    event.stopPropagation()
    void copySelectedBlock()
    return
  }
  if (event.key === 'Delete' || event.key === 'Backspace') {
    event.preventDefault()
    event.stopPropagation()
    deleteSelectedBlock()
  }
}

function onEditorClick(event: MouseEvent) {
  const target = event.target as Element | null
  if (target?.closest('.table-toolbar, .block-handle')) return

  if (selectedBlockMeta.value?.type === 'table' && isEventOnSelectedBlock(target)) {
    const selected = syncSelectedBlockFromDom()
    if (selected) ensureSelectedTableToolbar(selected)
  } else if (!selectedBlockMeta.value && !target?.closest('table')) {
    hideTableToolbar()
  } else if (selectedBlockMeta.value?.type !== 'table' && !target?.closest('.table-toolbar')) {
    hideTableToolbar()
  }

  const block = findCodeBlock(target)
  if (!block) return
  const rect = block.getBoundingClientRect()
  const inCopyZone = event.clientY - rect.top <= 30 && rect.right - event.clientX <= 64
  if (!inCopyZone) return
  const code = block.querySelector('code')?.textContent || block.textContent || ''
  if (!code.trim()) return
  void copyText(code).then(() => {
    block.classList.add('lb-code-copied')
    window.setTimeout(() => block.classList.remove('lb-code-copied'), 1200)
    toast.success('已复制代码')
  })
}

function getRangeBoundaryElement(range: Range, edge: 'start' | 'end') {
  const container = edge === 'start' ? range.startContainer : range.endContainer
  const offset = edge === 'start' ? range.startOffset : range.endOffset
  let node: Node = container
  if (container.nodeType === Node.ELEMENT_NODE && container.childNodes.length > 0) {
    const childIndex =
      edge === 'end'
        ? Math.min(Math.max(offset - 1, 0), container.childNodes.length - 1)
        : Math.min(offset, container.childNodes.length - 1)
    node = container.childNodes[childIndex] || container
    while (node.childNodes.length > 0) {
      node = edge === 'end' ? node.lastChild! : node.firstChild!
    }
  }
  return node.nodeType === Node.ELEMENT_NODE ? (node as Element) : node.parentElement
}

function closestInEditor(element: Element | null, selector: string) {
  const match = element?.closest(selector) ?? null
  return match && editorEl.value?.contains(match) ? match : null
}

function getSelectionFormatElement(range: Range, command: SelectionFormatCommand, edge: 'start' | 'end') {
  const typeByCommand: Record<Exclude<SelectionFormatCommand, 'quote'>, string> = {
    bold: 'strong',
    italic: 'em',
    strike: 's',
    'inline-code': 'code',
  }
  const selector = command === 'quote' ? 'blockquote' : `[data-type="${typeByCommand[command]}"]`
  return closestInEditor(getRangeBoundaryElement(range, edge), selector)
}

function selectionHasFormat(range: Range, command: SelectionFormatCommand) {
  const startFormat = getSelectionFormatElement(range, command, 'start')
  const endFormat = getSelectionFormatElement(range, command, 'end')
  return Boolean(startFormat && startFormat === endFormat)
}

function getClosestAtRangeEdge(range: Range, edge: 'start' | 'end', selector: string) {
  return closestInEditor(getRangeBoundaryElement(range, edge), selector)
}

function canFormatRange(range: Range) {
  const startBlock = getClosestAtRangeEdge(range, 'start', '[data-block="0"]')
  const endBlock = getClosestAtRangeEdge(range, 'end', '[data-block="0"]')
  if (!startBlock || startBlock !== endBlock) return false
  if (getClosestAtRangeEdge(range, 'start', '[data-type="code-block"]')) return false

  const startCell = getClosestAtRangeEdge(range, 'start', 'td, th')
  const endCell = getClosestAtRangeEdge(range, 'end', 'td, th')
  return (!startCell && !endCell) || startCell === endCell
}

function updateSelectionFormatState(range: Range) {
  selectionFormats.value = {
    bold: selectionHasFormat(range, 'bold'),
    italic: selectionHasFormat(range, 'italic'),
    strike: selectionHasFormat(range, 'strike'),
    'inline-code': selectionHasFormat(range, 'inline-code'),
    quote: selectionHasFormat(range, 'quote'),
  }
  selectionCanFormat.value = canFormatRange(range)
  selectionInsideTable.value = Boolean(getClosestAtRangeEdge(range, 'start', 'table'))
}

function isSelectionFormatDisabled(command: SelectionFormatCommand) {
  return !selectionCanFormat.value || (command === 'quote' && selectionInsideTable.value)
}

function onSelectionChange() {
  // Dragging a selection fires selectionchange several times per frame, and the
  // handler lays out the document (getRangeRect). Resolve once per frame.
  if (selectionChangeFrame != null) return
  selectionChangeFrame = window.requestAnimationFrame(() => {
    selectionChangeFrame = null
    processSelectionChange()
  })
}

function processSelectionChange() {
  if (!editorEl.value) return
  const selection = window.getSelection()
  const range = selection?.rangeCount ? selection.getRangeAt(0) : null
  if (!selection || !range || selection.isCollapsed || !editorEl.value.contains(range.commonAncestorContainer)) {
    hideSelectionToolbar()
    if (selection?.isCollapsed && range && editorEl.value.contains(range.startContainer)) {
      scheduleSlashSelectionUpdate()
    }
    return
  }
  const selectedText = selection.toString()
  if (!selectedText.trim()) {
    hideSelectionToolbar()
    return
  }
  const rect = getRangeRect(range)
  if (!rect) {
    hideSelectionToolbar()
    return
  }
  slashVisible.value = false
  slashRange = null
  slashQuery.value = ''
  hideTableToolbar()
  clearBlockSelection()
  hoveredBlock.value = null
  markBlockHovered(null)
  selectionMode.value = 'text'
  textActionRange = range.cloneRange()
  selectionToolbarRange = range.cloneRange()
  selectedTextForToolbar.value = selectedText
  updateSelectionFormatState(range)
  selectionToolbarPosition.value = clampFloatingToolbar(rect)
  scheduleSelectionToolbar()
}

function hideSelectionToolbar() {
  clearSelectionToolbarTimer()
  selectionToolbarVisible.value = false
  selectedTextForToolbar.value = ''
  selectionFormats.value = emptySelectionFormats()
  selectionCanFormat.value = false
  selectionInsideTable.value = false
  textActionRange = null
  selectionToolbarRange = null
  if (selectionMode.value === 'text') selectionMode.value = 'none'
}

function scheduleSelectionToolbar() {
  clearSelectionToolbarTimer()
  selectionToolbarTimer = window.setTimeout(() => {
    selectionToolbarTimer = null
    if (!selectedTextForToolbar.value || !selectionToolbarRange) return
    selectionToolbarVisible.value = true
    const rect = getRangeRect(selectionToolbarRange)
    if (rect) void measureAndClampSelectionToolbar(rect)
  }, SELECTION_TOOLBAR_DELAY_MS)
}

function clearSelectionToolbarTimer() {
  if (!selectionToolbarTimer) return
  clearTimeout(selectionToolbarTimer)
  selectionToolbarTimer = null
}

function getRangeRect(range: Range) {
  const rects = Array.from(range.getClientRects()).filter((rect) => rect.width > 0 && rect.height > 0)
  return rects[0] || range.getBoundingClientRect() || null
}

function getSelectionToolbarWidth() {
  const measured = selectionToolbarEl.value?.offsetWidth ?? 0
  if (measured > 0) {
    selectionToolbarMeasuredWidth.value = measured
    return measured
  }
  return selectionToolbarMeasuredWidth.value || SELECTION_TOOLBAR_WIDTH
}

function getSelectionToolbarHeight() {
  const measured = selectionToolbarEl.value?.offsetHeight ?? 0
  return measured > 0 ? measured : 36
}

function clampFloatingToolbar(
  rect: DOMRect,
  toolbarWidth = getSelectionToolbarWidth(),
  toolbarHeight = getSelectionToolbarHeight(),
) {
  const margin = 12
  const width = Math.min(Math.max(toolbarWidth, 180), Math.max(window.innerWidth - margin * 2, 180))
  const height = Math.max(toolbarHeight, 36)
  const gap = 8
  const left = Math.min(
    Math.max(rect.left + rect.width / 2 - width / 2, margin),
    Math.max(window.innerWidth - width - margin, margin),
  )
  const preferAbove = rect.top > height + gap + margin + 8
  const top = preferAbove ? rect.top - height - gap : rect.bottom + gap
  return {
    left,
    top: Math.min(Math.max(top, margin), Math.max(window.innerHeight - height - margin, margin)),
  }
}

async function measureAndClampSelectionToolbar(rect: DOMRect) {
  selectionToolbarPosition.value = clampFloatingToolbar(rect)
  await nextTick()
  if (!selectionToolbarVisible.value) return
  const measuredW = selectionToolbarEl.value?.offsetWidth ?? 0
  const measuredH = selectionToolbarEl.value?.offsetHeight ?? 0
  if (measuredW > 0) selectionToolbarMeasuredWidth.value = measuredW
  if (measuredW > 0 || measuredH > 0) {
    selectionToolbarPosition.value = clampFloatingToolbar(
      rect,
      measuredW || selectionToolbarMeasuredWidth.value,
      measuredH || 36,
    )
  }
}

function applySelectionAction(action: (range: Range | null) => void | Promise<void>) {
  const actionRange = textActionRange?.cloneRange() ?? null
  const selection = window.getSelection()
  if (actionRange) {
    selection?.removeAllRanges()
    selection?.addRange(actionRange)
  }
  try {
    const result = action(actionRange)
    hideSelectionToolbar()
    void Promise.resolve(result).catch(() => {
      toast.error('操作失败，请重新选择后重试')
    })
  } catch {
    hideSelectionToolbar()
    toast.error('操作失败，请重新选择后重试')
  }
}

function toggleSelectionFormat(command: SelectionFormatCommand, range: Range | null) {
  if (!vditor || !range || !editorEl.value?.contains(range.commonAncestorContainer)) return
  if (!canFormatRange(range) || (command === 'quote' && getClosestAtRangeEdge(range, 'start', 'table'))) {
    toast.warning('当前选区不支持此格式')
    return
  }

  const actionButton = editorEl.value.querySelector<HTMLElement>(`.vditor-toolbar [data-type="${command}"]`)
  if (!actionButton) {
    toast.error('格式工具暂不可用')
    return
  }

  actionButton.classList.toggle('vditor-menu--current', selectionHasFormat(range, command))
  actionButton.classList.remove('vditor-menu--disabled')
  const eventName = navigator.userAgent.includes('iPhone') ? 'touchstart' : 'click'
  actionButton.dispatchEvent(new Event(eventName, { bubbles: true, cancelable: true }))
}

function showTableToolbar(cell: HTMLElement) {
  const table = cell.closest('table') as HTMLTableElement | null
  if (!table) return
  slashVisible.value = false
  slashRange = null
  slashQuery.value = ''
  hideSelectionToolbar()
  if (selectedBlockMeta.value?.type === 'table') {
    const selected = selectedBlock.value
    if (!selected || selected !== table) {
      markBlockSelected(null)
      selectedBlock.value = null
      selectedBlockMeta.value = null
    }
  } else if (selectedBlockMeta.value) {
    clearBlockSelection()
  }
  selectionMode.value = 'table'
  activeTableCell.value = cell
  tableToolbarVisible.value = true
  positionTableToolbarForBlock(table)
}

function hideTableToolbar() {
  tableToolbarVisible.value = false
  activeTableCell.value = null
  if (selectionMode.value === 'table' && selectedBlockMeta.value?.type !== 'table') {
    selectionMode.value = 'none'
  }
}

function runTableAction(action: (cell: HTMLElement) => void) {
  const cell = activeTableCell.value
  if (!cell) return
  action(cell)
}

async function copySelectedText(text: string) {
  await copyText(text)
  toast.success('已复制')
}

async function cutSelectedText(text: string, range: Range | null) {
  if (!text) return
  await copyText(text)
  if (!range || !editorEl.value?.contains(range.commonAncestorContainer)) {
    toast.success('已复制')
    return
  }
  range.deleteContents()
  if (vditor) {
    const nextValue = vditor.getValue()
    setEditorValue(nextValue)
    pendingContent = nextValue
    scheduleSave()
  }
  toast.success('已剪切')
}

function clampLinkEditor(rect: DOMRect) {
  const margin = 12
  const width = Math.min(360, Math.max(window.innerWidth - margin * 2, 240))
  const height = 118
  const left = Math.min(
    Math.max(rect.left + rect.width / 2 - width / 2, margin),
    Math.max(window.innerWidth - width - margin, margin),
  )
  const preferAbove = rect.top > height + margin + 16
  const top = preferAbove ? rect.top - height - 8 : rect.bottom + 8
  return {
    left,
    top: Math.min(Math.max(top, margin), Math.max(window.innerHeight - height - margin, margin)),
  }
}

function hideLinkEditor() {
  linkEditorVisible.value = false
  linkEditorUrl.value = 'https://'
  linkEditorText.value = ''
  linkEditorRange = null
}

async function openLinkEditor(range: Range | null) {
  if (!vditor || !range || !editorEl.value?.contains(range.commonAncestorContainer)) return
  if (!canFormatRange(range)) {
    toast.warning('当前选区不支持链接')
    return
  }
  const selected = range.toString()
  if (!selected.trim()) return

  const rect = getRangeRect(range)
  if (!rect) return

  linkEditorRange = range.cloneRange()
  linkEditorText.value = selected
  linkEditorUrl.value = 'https://'
  linkEditorPosition.value = clampLinkEditor(rect)
  selectionToolbarVisible.value = false
  clearSelectionToolbarTimer()
  linkEditorVisible.value = true
  await nextTick()
  const input = linkEditorInputEl.value
  if (input) {
    input.focus()
    input.select()
  }
}

// Only these schemes may be written into markdown links; javascript:/data: etc.
// would execute in the (public) preview when a reader clicks the link.
const SAFE_LINK_PROTOCOLS = ['http://', 'https://', 'mailto:']

function isSafeLinkUrl(href: string) {
  const candidate = href.trim()
  if (/^(\/|#)/.test(candidate)) return true
  return SAFE_LINK_PROTOCOLS.some((protocol) => candidate.toLowerCase().startsWith(protocol))
}

function confirmLinkEditor() {
  const range = linkEditorRange
  const selected = linkEditorText.value
  const href = linkEditorUrl.value.trim()
  if (!range || !selected) {
    hideLinkEditor()
    return
  }
  if (!href || href === 'https://' || href === 'http://') {
    toast.warning('请输入有效链接地址')
    linkEditorInputEl.value?.focus()
    return
  }
  if (!isSafeLinkUrl(href)) {
    toast.warning('仅支持 http、https 或 mailto 链接')
    linkEditorInputEl.value?.focus()
    return
  }

  // Restore selection for replacement.
  const selection = window.getSelection()
  selection?.removeAllRanges()
  selection?.addRange(range)

  const escaped = selected.replace(/\\/g, '\\\\').replace(/\[/g, '\\[').replace(/\]/g, '\\]')
  const markdown = `[${escaped}](${href})`
  if (!replaceRangeText(range, selected, markdown)) {
    toast.warning('原选区已发生变化，请重新选择后重试')
  }
  hideLinkEditor()
  hideSelectionToolbar()
}

function onLinkEditorKeydown(event: KeyboardEvent) {
  // A composing input owns Enter; submitting here would drop the candidate.
  if (isComposingKey(event)) return
  if (event.key === 'Escape') {
    event.preventDefault()
    event.stopPropagation()
    hideLinkEditor()
    return
  }
  if (event.key === 'Enter') {
    event.preventDefault()
    event.stopPropagation()
    confirmLinkEditor()
  }
}

function toggleSelectionLink(range: Range | null) {
  void openLinkEditor(range)
}

function replaceRangeText(range: Range | null, expectedText: string, replacement: string) {
  if (!vditor || !range || !editorEl.value?.contains(range.commonAncestorContainer)) return false
  if (range.toString() !== expectedText) return false

  range.deleteContents()
  const node = document.createTextNode(replacement)
  range.insertNode(node)
  range.setStartAfter(node)
  range.collapse(true)
  const selection = window.getSelection()
  selection?.removeAllRanges()
  selection?.addRange(range)
  const nextValue = vditor.getValue()
  setEditorValue(nextValue)
  pendingContent = nextValue
  scheduleSave()
  return true
}

function syncTableMutation(focusCell?: Element | null) {
  if (!vditor) return
  if (focusCell instanceof HTMLElement) {
    activeTableCell.value = focusCell
    showTableToolbar(focusCell)
    const range = document.createRange()
    range.selectNodeContents(focusCell)
    range.collapse(false)
    const selection = window.getSelection()
    selection?.removeAllRanges()
    selection?.addRange(range)
  }
  vditor.vditor.undo?.addToUndoStack(vditor.vditor)
  pendingContent = vditor.getValue()
  scheduleSave()
}

async function aiOperate(operation: string, selectedText: string, range: Range | null) {
  if (!vditor || !selectedText.trim()) return

  const leadingWhitespace = selectedText.match(/^\s*/)?.[0] ?? ''
  const trailingWhitespace = selectedText.match(/\s*$/)?.[0] ?? ''
  const selectedContent = selectedText.slice(leadingWhitespace.length, selectedText.length - trailingWhitespace.length)
  if (!selectedContent) return

  toast.info('AI 处理中...')
  try {
    const result = await operateAiText(operation, selectedContent)
    if (result?.text) {
      const replaced = replaceRangeText(range, selectedText, `${leadingWhitespace}${result.text}${trailingWhitespace}`)
      if (!replaced) {
        toast.warning('原选区已发生变化，请重新选择后重试')
        return
      }
      toast.success('AI 处理完成')
    }
  } catch {
    toast.error('AI 处理失败')
  }
}

async function runAiSlashCommand(operation: string) {
  if (!vditor) return
  const source = vditor.getValue().trim()
  if (!source) {
    toast.warning('笔记为空，无法执行 AI 操作')
    return
  }

  toast.info('AI 处理中...')
  try {
    const result = await operateAiText(operation, source)
    if (result?.text) {
      vditor.insertValue(result.text)
      pendingContent = vditor.getValue()
      scheduleSave()
      toast.success('AI 处理完成')
    }
  } catch {
    toast.error('AI 处理失败')
  }
}

function scrollSelectedSlashIntoView() {
  const menu = slashMenuEl.value
  if (!menu) return
  const selected = menu.querySelector<HTMLElement>('.slash-command.selected')
  selected?.scrollIntoView({ block: 'nearest' })
}

function onEditorKeydown(event: KeyboardEvent) {
  // IMEs commit candidates with Enter/Escape, and those keydowns still fire on
  // Chrome/Windows. Let the composition own them instead of driving the menus.
  if (isComposingKey(event)) return
  if (wikiVisible.value) {
    if (event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      closeWikiMenu()
      return
    }
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault()
      const size = wikiPageResults.value.length
      if (!size) return
      wikiSelectedIndex.value =
        event.key === 'ArrowDown' ? (wikiSelectedIndex.value + 1) % size : (wikiSelectedIndex.value - 1 + size) % size
      return
    }
    if (event.key === 'Enter') {
      const page = wikiPageResults.value[wikiSelectedIndex.value]
      if (page) {
        event.preventDefault()
        applyWikiPage(page)
        return
      }
      closeWikiMenu()
      return
    }
    return
  }
  if (!slashVisible.value) return
  if (event.key === 'Escape') {
    event.preventDefault()
    // Keep Escape scoped to the menu: the workspace-level handler would otherwise
    // close the AI panel on the same keypress.
    event.stopPropagation()
    closeSlashMenu()
    return
  }
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault()
    const size = filteredSlashCommands.value.length
    if (!size) return
    selectedSlashIndex.value =
      event.key === 'ArrowDown' ? (selectedSlashIndex.value + 1) % size : (selectedSlashIndex.value - 1 + size) % size
    void nextTick(() => scrollSelectedSlashIntoView())
    return
  }
  if (event.key === 'Enter' && filteredSlashCommands.value[selectedSlashIndex.value]) {
    event.preventDefault()
    void applySlashCommand(filteredSlashCommands.value[selectedSlashIndex.value])
  }
}

function onEditorKeyup(event: KeyboardEvent) {
  if (
    slashVisible.value ||
    wikiVisible.value ||
    event.key === '/' ||
    event.key === '[' ||
    event.key === ']' ||
    event.key === 'Backspace' ||
    event.key === 'Delete'
  ) {
    scheduleSlashSelectionUpdate()
  }
}

function scheduleSlashSelectionUpdate() {
  if (slashSelectionFrame != null) return
  slashSelectionFrame = window.requestAnimationFrame(() => {
    slashSelectionFrame = null
    updateSlashFromSelection()
  })
}

function cancelSlashSelectionUpdate() {
  if (slashSelectionFrame == null) return
  window.cancelAnimationFrame(slashSelectionFrame)
  slashSelectionFrame = null
}

function scheduleSlashMenuClamp() {
  if (slashClampFrame != null) return
  slashClampFrame = window.requestAnimationFrame(() => {
    slashClampFrame = null
    clampSlashMenuToViewport()
  })
}

function cancelSlashMenuClamp() {
  if (slashClampFrame == null) return
  window.cancelAnimationFrame(slashClampFrame)
  slashClampFrame = null
}

function closeSlashMenu() {
  cancelSlashMenuClamp()
  slashVisible.value = false
  slashQuery.value = ''
  slashRange = null
}

function closeWikiMenu() {
  cancelWikiMenuClamp()
  wikiVisible.value = false
  wikiQuery.value = ''
  wikiRange = null
  wikiRangeText = ''
}

function scheduleWikiMenuClamp() {
  if (wikiClampFrame != null) return
  wikiClampFrame = window.requestAnimationFrame(() => {
    wikiClampFrame = null
    clampWikiMenuToViewport()
  })
}

function cancelWikiMenuClamp() {
  if (wikiClampFrame == null) return
  window.cancelAnimationFrame(wikiClampFrame)
  wikiClampFrame = null
}

function clampMenuPosition(menu: HTMLElement | undefined, position: { left: number; top: number }) {
  if (!menu) return position
  const rect = menu.getBoundingClientRect()
  const margin = 12
  let nextLeft = position.left
  let nextTop = position.top

  if (rect.right > window.innerWidth - margin) {
    nextLeft -= rect.right - window.innerWidth + margin
  }
  if (rect.left < margin) {
    nextLeft += margin - rect.left
  }
  if (rect.top < margin) {
    nextTop += margin - rect.top
  }

  return {
    left: Math.max(margin, nextLeft),
    top: Math.max(margin, nextTop),
  }
}

function clampSlashMenuToViewport() {
  const next = clampMenuPosition(slashMenuEl.value, slashMenuPosition.value)
  if (next.left !== slashMenuPosition.value.left || next.top !== slashMenuPosition.value.top) {
    slashMenuPosition.value = next
  }
}

function clampWikiMenuToViewport() {
  const next = clampMenuPosition(wikiMenuEl.value, wikiMenuPosition.value)
  if (next.left !== wikiMenuPosition.value.left || next.top !== wikiMenuPosition.value.top) {
    wikiMenuPosition.value = next
  }
}

function getRangeTextWithLineBreaks(range: Range) {
  const container = document.createElement('div')
  container.append(range.cloneContents())
  container.querySelectorAll('br').forEach((breakElement) => {
    breakElement.replaceWith(document.createTextNode('\n'))
  })
  return container.textContent || ''
}

function createTextSuffixRange(block: Element, caretRange: Range, suffix: string) {
  const prefixRange = document.createRange()
  prefixRange.selectNodeContents(block)
  prefixRange.setEnd(caretRange.startContainer, caretRange.startOffset)
  const linearPrefix = prefixRange.cloneContents().textContent || ''
  if (!linearPrefix.endsWith(suffix)) return null

  const suffixStart = linearPrefix.length - suffix.length
  const walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT)
  let textOffset = 0
  let textNode = walker.nextNode()
  while (textNode) {
    const nextOffset = textOffset + (textNode.textContent?.length || 0)
    if (suffixStart >= textOffset && suffixStart <= nextOffset) {
      const range = document.createRange()
      range.setStart(textNode, suffixStart - textOffset)
      range.setEnd(caretRange.startContainer, caretRange.startOffset)
      return range
    }
    textOffset = nextOffset
    textNode = walker.nextNode()
  }
  return null
}

/** Shared prelude for the inline menus: caret line inside a plain paragraph. */
function resolveCaretLine(): { block: Element; caretRange: Range; beforeCaret: string } | null {
  if (!editorEl.value || !detail.value) return null
  const selection = window.getSelection()
  const caretRange = selection?.rangeCount ? selection.getRangeAt(0) : null
  if (!selection || !caretRange || !selection.isCollapsed || !editorEl.value.contains(caretRange.startContainer)) {
    return null
  }

  const contextElement = getRangeBoundaryElement(caretRange, 'start')
  // The IR editor root is itself a <pre>, so a generic `pre` check would
  // incorrectly classify every paragraph as code. Only exclude real Vditor
  // code blocks/inline code and table cells.
  if (contextElement?.closest('code, td, th, [data-type="code-block"]')) return null

  const block = closestInEditor(contextElement, '[data-block="0"]')
  if (!block) return null
  const prefixRange = document.createRange()
  prefixRange.selectNodeContents(block)
  prefixRange.setEnd(caretRange.startContainer, caretRange.startOffset)
  const blockPrefix = getRangeTextWithLineBreaks(prefixRange)
  const lineStart = blockPrefix.lastIndexOf('\n') + 1
  // Vditor keeps zero-width placeholders in otherwise empty paragraphs.
  // They are editor internals and must not make a visually empty line non-empty.
  const beforeCaret = blockPrefix.slice(lineStart).replace(/[\u200B\uFEFF]/g, '')
  return { block, caretRange, beforeCaret }
}

function updateSlashFromSelection(): boolean {
  // `[[` wins over `/`: the two triggers share the same trigger pass and
  // cannot both be open at once.
  if (updateWikiFromSelection()) {
    closeSlashMenu()
    return true
  }
  return updateSlashMenuFromSelection()
}

function updateSlashMenuFromSelection(): boolean {
  const context = resolveCaretLine()
  const match = context?.beforeCaret.match(/^(\s*)\/([^\s/]*)$/)
  if (!context || !match) {
    closeSlashMenu()
    return false
  }

  const commandText = `/${match[2]}`
  const range = createTextSuffixRange(context.block, context.caretRange, commandText)
  if (!range) {
    closeSlashMenu()
    return false
  }

  hideSelectionToolbar()
  hideTableToolbar()
  clearBlockSelection()
  slashRange = range
  slashQuery.value = match[2] || ''
  slashVisible.value = true
  positionSlashMenu(range)
  return true
}

function updateWikiFromSelection(): boolean {
  const context = resolveCaretLine()
  const match = context?.beforeCaret.match(/\[\[([^[\]\n]*)$/)
  if (!context || !match || match[1].length > 80) {
    closeWikiMenu()
    return false
  }

  const range = createTextSuffixRange(context.block, context.caretRange, `[[${match[1]}`)
  if (!range) {
    closeWikiMenu()
    return false
  }

  hideSelectionToolbar()
  hideTableToolbar()
  clearBlockSelection()
  wikiRange = range
  wikiRangeText = range.toString()
  wikiQuery.value = match[1]
  wikiVisible.value = true
  positionWikiMenu(range)
  return true
}

function applyWikiPage(page: NoteTreeOption) {
  const range = wikiRange
  const expected = wikiRangeText
  const title = page.title || '\u672A\u547D\u540D\u9875\u9762'
  const escaped = title.replace(/\\/g, '\\\\').replace(/\[/g, '\\[').replace(/\]/g, '\\]')
  closeWikiMenu()
  if (!replaceRangeText(range, expected, `[${escaped}](/notes/${page.id})`)) {
    toast.warning('\u9875\u9762\u94FE\u63A5\u672A\u80FD\u63D2\u5165\uFF0C\u8BF7\u91CD\u65B0\u8F93\u5165')
  }
}

function scrollSelectedWikiIntoView() {
  const menu = wikiMenuEl.value
  if (!menu) return
  const selected = menu.querySelector<HTMLElement>('.wiki-page.selected')
  selected?.scrollIntoView({ block: 'nearest' })
}

function computeMenuPlacement(range: Range | null, menuWidth: number) {
  const host = editorEl.value
  if (!host) {
    return { position: { left: 12, top: 12 }, maxHeight: SLASH_MENU_MAX_HEIGHT }
  }
  const hostRect = host.getBoundingClientRect()
  const rect = range?.getBoundingClientRect()
  const width = Math.min(menuWidth, Math.max(window.innerWidth - 24, 220))
  const anchorLeft = rect && rect.left > 0 ? rect.left : hostRect.left
  const anchorTop = rect && rect.top > 0 ? rect.top : hostRect.top + 12
  const anchorBottom = rect && rect.bottom > 0 ? rect.bottom : hostRect.top + 12
  const maxLeft = Math.max(window.innerWidth - width - 12, 12)
  const gap = 8
  const spaceBelow = Math.max(0, window.innerHeight - anchorBottom - gap - 12)
  const spaceAbove = Math.max(0, anchorTop - gap - 12)
  const shouldOpenUp = spaceBelow < 220 && spaceAbove > spaceBelow
  const availableHeight = shouldOpenUp ? spaceAbove : spaceBelow
  return {
    position: {
      left: Math.min(Math.max(anchorLeft, 12), maxLeft),
      top: shouldOpenUp
        ? Math.max(12, anchorTop - Math.max(96, Math.min(SLASH_MENU_MAX_HEIGHT, availableHeight)) - gap)
        : anchorBottom + gap,
    },
    maxHeight: Math.max(96, Math.min(SLASH_MENU_MAX_HEIGHT, availableHeight)),
  }
}

function positionSlashMenu(range: Range | null) {
  const placement = computeMenuPlacement(range, SLASH_MENU_WIDTH)
  slashMenuMaxHeight.value = placement.maxHeight
  slashMenuPosition.value = placement.position
  scheduleSlashMenuClamp()
}

function positionWikiMenu(range: Range | null) {
  const placement = computeMenuPlacement(range, SLASH_MENU_WIDTH)
  wikiMenuMaxHeight.value = placement.maxHeight
  wikiMenuPosition.value = placement.position
  scheduleWikiMenuClamp()
}

function buildFingerprint(noteTitle: string, contentMd: string, tags: TagResponse[]) {
  return JSON.stringify({
    title: noteTitle,
    contentMd,
    parentId: detail.value?.parentId ?? null,
    sortOrder: detail.value?.sortOrder ?? 0,
    pinned: detail.value?.pinned ?? false,
    tagIds: tags.map((tag) => tag.id),
  })
}

function currentFingerprint() {
  if (!detail.value) {
    return ''
  }
  return buildFingerprint(title.value.trim(), pendingContent, detail.value.tags || [])
}

function hasPendingChanges() {
  return currentFingerprint() !== lastSavedFingerprint
}

const { scheduleDraftSave, persistCurrentDraft, clearDraft, offerDraftRestore, clearDraftTimers, handleBeforeUnload } =
  useNoteDrafts({
    getNoteId: () => detail.value?.id ?? null,
    getTitle: () => title.value,
    getContent: () => pendingContent,
    hasPendingChanges,
    applyDraft: (draft) => {
      syncingState = true
      title.value = draft.title
      pendingContent = draft.contentMd
      if (detail.value) {
        detail.value = { ...detail.value, title: draft.title, contentMd: draft.contentMd }
      }
      setEditorValue(draft.contentMd)
      syncingState = false
      saveStatus.value = 'dirty'
      scheduleSave()
    },
  })

function scheduleSave() {
  if (syncingState || !detail.value) {
    return
  }
  saveStatus.value = 'dirty'
  scheduleDraftSave()
  if (saveTimer) {
    clearTimeout(saveTimer)
  }
  saveTimer = setTimeout(() => {
    void save({ silentValidation: true })
  }, AUTO_SAVE_DELAY_MS)
}

function clearSaveTimer() {
  if (saveTimer) {
    clearTimeout(saveTimer)
    saveTimer = null
  }
}

function cloneNote(note: NoteDetail) {
  return { ...note, tags: [...(note.tags || [])] }
}

function syncSameNoteFromActiveNote(note: NoteDetail) {
  const dirty = hasPendingChanges()
  const incomingContent = note.contentMd ?? ''

  if (incomingContent !== pendingContent && !dirty) {
    syncFromActiveNote(note)
    return
  }

  syncingState = true
  const localTitle = dirty ? title.value : note.title
  detail.value = {
    ...cloneNote(note),
    title: localTitle,
    contentMd: pendingContent,
  }
  title.value = localTitle
  lastSavedFingerprint = buildFingerprint(note.title, incomingContent, note.tags || [])
  saveStatus.value = dirty ? 'dirty' : 'saved'
  syncingState = false
}

function syncFromActiveNote(note: NoteDetail | null) {
  const previousNoteId = detail.value?.id ?? null
  const nextNoteId = note?.id ?? null
  syncingState = true
  if (!note || previousNoteId !== nextNoteId) {
    destroyEditor()
  }
  detail.value = note ? cloneNote(note) : null
  title.value = note?.title ?? ''
  pendingContent = note?.contentMd ?? ''
  lastSavedFingerprint = note ? buildFingerprint(note.title, note.contentMd || '', note.tags || []) : ''
  saveStatus.value = 'saved'
  slashVisible.value = false
  if (editorReady && vditor) {
    setEditorValue(note?.contentMd ?? '')
  } else if (editorEl.value && !vditor) {
    void nextTick(() => initEditor())
  }
  syncingState = false
}

async function save(options: { silentValidation?: boolean } = {}): Promise<boolean> {
  if (!detail.value) {
    return true
  }
  if (conflictDialogOpen.value) {
    // Never autosave into a conflict that is waiting for the user's decision.
    return false
  }
  if (inFlightSave) {
    queuedSave = true
    return inFlightSave
  }

  const nextTitle = title.value.trim()
  if (!nextTitle) {
    if (!options.silentValidation) {
      toast.warning('标题不能为空')
    }
    return false
  }
  if (!hasPendingChanges()) {
    saveStatus.value = 'saved'
    return true
  }

  const noteId = detail.value.id
  const payload = {
    title: nextTitle,
    contentMd: pendingContent,
    parentId: detail.value.parentId ?? null,
    sortOrder: detail.value.sortOrder ?? 0,
    expectedVersion: detail.value.version,
  }

  saveStatus.value = 'saving'
  const payloadFingerprint = buildFingerprint(payload.title, payload.contentMd, detail.value.tags || [])
  inFlightSave = (async () => {
    try {
      const savedNote = await updateNote(noteId, payload)
      // The response only carries the committed version; the content is what we sent.
      const savedContent = payload.contentMd
      const savedTags = detail.value?.tags || []
      const savedFingerprint = buildFingerprint(savedNote.title, savedContent, savedTags)
      const localChangedSinceRequest = currentFingerprint() !== payloadFingerprint
      const updatedAt = savedNote.updatedAt
      if (detail.value?.id === noteId) {
        detail.value = {
          ...detail.value,
          title: localChangedSinceRequest ? title.value : savedNote.title,
          contentMd: localChangedSinceRequest ? pendingContent : savedContent,
          version: savedNote.version,
          updatedAt,
        }
        lastSavedFingerprint = savedFingerprint
      }
      clearDraft(noteId)
      saveStatus.value = localChangedSinceRequest ? 'dirty' : 'saved'
      workspace.touchNoteSummary(noteId, savedNote.title, updatedAt, {
        // The committed version has to reach the store as well: an icon/cover
        // patch replaces activeNote and the watcher below re-syncs detail, so a
        // stale store version would turn the next save into a false 409.
        version: savedNote.version,
        contentMd: savedContent,
        parentId: payload.parentId,
        sortOrder: payload.sortOrder,
        tags: savedTags,
      })
      return true
    } catch (error) {
      if (isHttpStatus(error, 409)) {
        saveStatus.value = 'error'
        persistCurrentDraft()
        await handleSaveConflict()
        return false
      }
      saveStatus.value = 'error'
      persistCurrentDraft()
      return false
    } finally {
      inFlightSave = null
      if (queuedSave) {
        queuedSave = false
        if (saveStatus.value !== 'error' && hasPendingChanges()) {
          void save({ silentValidation: true })
        }
      }
    }
  })()

  return inFlightSave
}

const conflictDialogOpen = ref(false)
const conflictBusy = ref(false)
const conflictCloud = ref<NoteConflictSide | null>(null)
const conflictLocal = ref<NoteConflictSide | null>(null)
let conflictCloudNote: NoteDetail | null = null

async function handleSaveConflict() {
  const noteId = detail.value?.id
  if (!noteId) {
    return
  }
  clearSaveTimer()
  conflictLocal.value = {
    title: title.value.trim(),
    contentMd: pendingContent,
  }
  conflictCloud.value = null
  conflictDialogOpen.value = true
  try {
    const cloud = await getNoteDetail(noteId)
    if (detail.value?.id !== noteId) {
      conflictDialogOpen.value = false
      return
    }
    conflictCloudNote = cloud
    conflictCloud.value = {
      title: cloud.title,
      contentMd: cloud.contentMd ?? '',
      updatedAt: cloud.updatedAt,
      version: cloud.version ?? null,
    }
  } catch {
    conflictDialogOpen.value = false
    toast.error('无法获取云端最新内容，请稍后重试')
  }
}

async function resolveConflict(action: 'overwrite' | 'discard' | 'copy') {
  const noteId = detail.value?.id
  const cloud = conflictCloudNote
  if (!noteId || !cloud) {
    conflictDialogOpen.value = false
    return
  }
  if (action === 'overwrite') {
    conflictBusy.value = true
    try {
      // CAS against the version fetched when the conflict was detected.
      detail.value = { ...detail.value!, version: cloud.version ?? null }
      conflictDialogOpen.value = false
      conflictCloudNote = null
      await save({ silentValidation: true })
    } finally {
      conflictBusy.value = false
    }
    return
  }
  if (action === 'copy') {
    conflictBusy.value = true
    try {
      const local = conflictLocal.value
      const newId = await createNote({
        title: local?.title || '未命名笔记',
        contentMd: local?.contentMd ?? '',
        parentId: detail.value?.parentId ?? null,
        tagIds: (detail.value?.tags || []).map((tag) => tag.id),
      })
      toast.success('已另存为新笔记')
      conflictDialogOpen.value = false
      conflictCloudNote = null
      await workspace.loadNotes(true)
      await workspace.openNote(newId)
    } catch {
      // Error toast is handled by the HTTP interceptor.
    } finally {
      conflictBusy.value = false
    }
    return
  }
  // 'discard': drop local changes and load the committed cloud version.
  syncingState = true
  detail.value = cloneNote(cloud)
  title.value = cloud.title
  pendingContent = cloud.contentMd ?? ''
  if (editorReady && vditor) {
    setEditorValue(pendingContent)
  }
  lastSavedFingerprint = buildFingerprint(cloud.title, pendingContent, cloud.tags || [])
  saveStatus.value = 'saved'
  clearDraft(noteId)
  syncingState = false
  conflictDialogOpen.value = false
  conflictCloudNote = null
  toast.success('已加载云端最新版本')
}

function onConflictDialogClose() {
  conflictDialogOpen.value = false
  conflictCloudNote = null
}

async function flushPendingSave(showValidation = false) {
  clearSaveTimer()
  let silentValidation = !showValidation
  while (true) {
    const saved = inFlightSave ? await inFlightSave : await save({ silentValidation })
    if (!saved) {
      return false
    }
    clearSaveTimer()
    if (!inFlightSave && !hasPendingChanges()) {
      return true
    }
    silentValidation = true
  }
}

async function applySlashCommand(command: SlashCommand) {
  if (!vditor || !detail.value) return
  clearSlashTrigger()
  if (command.run) {
    await command.run()
    return
  }
  if (command.markdown) {
    vditor.focus()
    vditor.insertMD(command.markdown)
    pendingContent = vditor.getValue()
    updateSlashStateFromValue()
    scheduleSave()
  }
}

function clearSlashTrigger() {
  if (!vditor) return
  if (slashRange) {
    const selection = window.getSelection()
    slashRange.deleteContents()
    selection?.removeAllRanges()
    selection?.addRange(slashRange)
    slashRange = null
    pendingContent = vditor.getValue()
    slashVisible.value = false
    scheduleSave()
    return
  }
  const current = vditor.getValue()
  const cleaned = current.replace(/(^|\n)(\s*)\/[^\n/]*$/, '$1$2')
  if (cleaned !== current) {
    setEditorValue(cleaned)
    pendingContent = cleaned
    scheduleSave()
  }
  slashVisible.value = false
}

async function insertImageFromPicker() {
  if (!vditor) return
  const input = document.createElement('input')
  input.type = 'file'
  input.accept = 'image/*'
  input.hidden = true
  document.body.appendChild(input)
  const file = await new Promise<File | null>((resolve) => {
    input.addEventListener('change', () => resolve(input.files?.[0] ?? null), { once: true })
    input.addEventListener('cancel', () => resolve(null), { once: true })
    input.click()
  })
  input.remove()
  if (!file) return
  try {
    const res = await uploadImage(file)
    vditor.insertValue(res.markdown || `![](${res.url})`)
    pendingContent = vditor.getValue()
    scheduleSave()
  } catch {
    toast.error('图片上传失败')
  }
}

async function createSubPage() {
  if (!detail.value) return
  await flushPendingSave(true)
  await workspace.createChildNote(detail.value.id)
}

function createFirstPage() {
  void workspace.createNote()
}

function onTitleInput() {
  scheduleSave()
}

function findParagraphBlock(target: Element | null): HTMLElement | null {
  const block = findTopLevelBlock(target)
  if (!block) return null
  const type = getSelectableBlockType(block)
  if (type !== 'paragraph') return null
  return block
}

function isVisuallyEmptyParagraph(block: HTMLElement) {
  const text = (block.textContent || '').replace(/[\u200B\uFEFF\s]/g, '')
  return text.length === 0
}

function positionBlockPlus(block: HTMLElement) {
  const rect = block.getBoundingClientRect()
  lastPlusParagraph = block
  // Sit to the left of the 6-dot handle (handle uses left-30).
  setFloatingPosition(
    blockPlusPosition,
    Math.max(8, rect.left - 54),
    Math.max(8, rect.top + Math.max(0, (Math.min(rect.height, 28) - 24) / 2)),
  )
}

function clearParagraphHover() {
  hoveredParagraph.value = null
  blockPlusVisible.value = false
  // Keep lastPlusParagraph so a click that races the hide can still resolve.
}

function openSlashAtParagraph(block: HTMLElement) {
  if (!vditor || !detail.value) return
  hideSelectionToolbar()
  hideTableToolbar()
  clearBlockSelection()
  clearParagraphHover()

  // Place caret at start of the block and insert `/` trigger for slash menu.
  const selection = window.getSelection()
  const range = document.createRange()
  range.selectNodeContents(block)
  range.collapse(true)
  selection?.removeAllRanges()
  selection?.addRange(range)

  const empty = isVisuallyEmptyParagraph(block)
  if (empty) {
    // Replace empty paragraph content with slash trigger.
    vditor.focus()
    // Prefer DOM insert so slash detection sees the caret line as `/`.
    try {
      document.execCommand('insertText', false, '/')
    } catch {
      vditor.insertValue('/')
    }
  } else {
    // Insert a new empty line above current paragraph, then open slash.
    const prefix = document.createRange()
    prefix.selectNodeContents(block)
    prefix.collapse(true)
    selection?.removeAllRanges()
    selection?.addRange(prefix)
    vditor.focus()
    try {
      document.execCommand('insertText', false, '/\n')
    } catch {
      vditor.insertValue('/\n')
    }
  }
  pendingContent = vditor.getValue()
  scheduleSave()
  scheduleSlashSelectionUpdate()
  // Force open if detection lags
  window.requestAnimationFrame(() => {
    if (!updateSlashFromSelection()) {
      slashQuery.value = ''
      slashVisible.value = true
      positionSlashMenu(null)
    }
  })
}

function onBlockPlusPointerEnter() {
  cancelHoverClear()
}

function onBlockPlusPointerLeave(event: PointerEvent) {
  if (selectedBlockMeta.value) return
  const next = event.relatedTarget
  if (
    next instanceof Element &&
    (findSelectableBlock(next) || next.closest('.editor-shell, .block-handle, .block-plus'))
  ) {
    return
  }
  scheduleHoverClear()
}

function onBlockPlusClick() {
  cancelHoverClear()
  const candidates = [
    hoveredParagraph.value,
    lastPlusParagraph,
    hoveredBlock.value && getSelectableBlockType(hoveredBlock.value) === 'paragraph' ? hoveredBlock.value : null,
  ]
  const block = candidates.find((item): item is HTMLElement => Boolean(item && item.isConnected))
  if (!block) return
  openSlashAtParagraph(block)
}

function onDocumentPointerDown(event: PointerEvent) {
  const target = event.target as Element | null
  if (coverPickerOpen.value && !target?.closest('.page-cover, .cover-picker')) {
    coverPickerOpen.value = false
  }
  if (selectedBlockMeta.value) {
    const keepSelection = Boolean(target?.closest('.block-handle, .table-toolbar')) || isEventOnSelectedBlock(target)
    if (!keepSelection) {
      hideTableToolbar()
      clearBlockSelection()
      hoveredBlock.value = null
    } else if (selectedBlockMeta.value.type === 'table') {
      const selected = syncSelectedBlockFromDom()
      if (selected) ensureSelectedTableToolbar(selected)
    }
  }
  if (!target?.closest('.selection-toolbar') && !editorEl.value?.contains(target)) {
    hideSelectionToolbar()
  }
  if (linkEditorVisible.value && !target?.closest('.link-editor')) {
    hideLinkEditor()
  }
  if (
    !target?.closest('.table-toolbar') &&
    !editorEl.value?.contains(target) &&
    selectedBlockMeta.value?.type !== 'table'
  ) {
    hideTableToolbar()
  }
  const inlineMenuTarget = Boolean(target?.closest('.slash-menu, .wiki-page-menu'))
  const insideEditor = Boolean(target && editorEl.value?.contains(target))
  if (slashVisible.value && !inlineMenuTarget && !insideEditor) {
    closeSlashMenu()
  }
  if (wikiVisible.value && !inlineMenuTarget && !insideEditor) {
    closeWikiMenu()
  }
}

watch(title, () => {
  if (syncingState) {
    return
  }
  scheduleSave()
})

watch(
  () => [activeNote.value?.id, activeNote.value?.cover] as const,
  ([, cover]) => {
    loadPageCover(cover)
    coverPickerOpen.value = false
  },
  { immediate: true },
)

watch(
  activeNote,
  async (note) => {
    const syncSeq = ++activeNoteSyncSeq
    if (detail.value && (!note || detail.value.id !== note.id)) {
      await flushPendingSave(false)
    }
    if (syncSeq !== activeNoteSyncSeq) return
    if (note && detail.value?.id === note.id) {
      syncSameNoteFromActiveNote(note)
      return
    }
    syncFromActiveNote(note)
    await nextTick()
    initEditor()
    if (note) void offerDraftRestore(note)
  },
  { immediate: true },
)

function refreshSelectionToolbarPosition() {
  if (!selectionToolbarVisible.value || !selectionToolbarRange) return
  if (!editorEl.value?.contains(selectionToolbarRange.commonAncestorContainer)) {
    hideSelectionToolbar()
    return
  }
  const rect = getRangeRect(selectionToolbarRange)
  if (!rect) return
  void measureAndClampSelectionToolbar(rect)
}

function onEditorViewportChange() {
  if (selectedBlockMeta.value || selectedBlock.value) {
    refreshSelectedBlockHandle()
  } else if (hoveredBlock.value) {
    refreshHoveredBlockOverlay()
  }
  if (tableToolbarVisible.value && activeTableCell.value) {
    const table = activeTableCell.value.closest('table')
    if (table instanceof HTMLElement && editorEl.value?.contains(table)) {
      positionTableToolbarForBlock(table)
    }
  }
  refreshSelectionToolbarPosition()
}

/**
 * Hover-only controls are fixed-position, so scrolling moved the block out from
 * under them. Follow the block while it is on screen, and drop the hover when it
 * scrolls away instead of pinning a stale handle to the viewport edge.
 */
function refreshHoveredBlockOverlay() {
  const block = hoveredBlock.value
  if (!block || !block.isConnected || !editorEl.value?.contains(block)) {
    hoveredBlock.value = null
    markBlockHovered(null)
    clearParagraphHover()
    return
  }
  const rect = block.getBoundingClientRect()
  if (rect.bottom <= 0 || rect.top >= window.innerHeight) {
    hoveredBlock.value = null
    markBlockHovered(null)
    clearParagraphHover()
    return
  }
  positionBlockHandle(block)
  if (blockPlusVisible.value && hoveredParagraph.value?.isConnected) {
    positionBlockPlus(hoveredParagraph.value)
  }
}

function scheduleViewportChange() {
  if (viewportFrame != null) return
  viewportFrame = window.requestAnimationFrame(() => {
    viewportFrame = null
    onEditorViewportChange()
  })
}

function onWindowScroll(event: Event) {
  // The capture-phase listener sees every scroll container on the page (AI panel,
  // sidebar, search list). Only an ancestor of the editor can move its floating
  // handle and toolbars, so ignore the rest before scheduling any layout.
  const target = event.target
  const host = editorEl.value
  if (!host) return
  // Ignore the sidebar, AI panel and search list; an ancestor of the editor or a
  // scroller inside it is the only kind of scroll that moves editor content.
  if (target instanceof Node && target !== document && !target.contains(host) && !host.contains(target)) return
  scheduleViewportChange()
}

function onBlockHandlePointerEnter() {
  cancelHoverClear()
  if (selectedBlockMeta.value) {
    syncSelectedBlockFromDom()
    return
  }
  if (hoveredBlock.value) positionBlockHandle(hoveredBlock.value)
}

function onBlockHandlePointerLeave(event: PointerEvent) {
  if (selectedBlockMeta.value) return
  const next = event.relatedTarget
  if (next instanceof Element && (findSelectableBlock(next) || next.closest('.editor-shell'))) {
    return
  }
  scheduleHoverClear()
}

onMounted(() => {
  window.addEventListener('pointerdown', onDocumentPointerDown)
  window.addEventListener('beforeunload', handleBeforeUnload)
  window.addEventListener('resize', scheduleViewportChange)
  window.addEventListener('scroll', onWindowScroll, { capture: true, passive: true })
})

onBeforeUnmount(() => {
  window.removeEventListener('pointerdown', onDocumentPointerDown)
  window.removeEventListener('beforeunload', handleBeforeUnload)
  window.removeEventListener('resize', scheduleViewportChange)
  window.removeEventListener('scroll', onWindowScroll, true)
  if (viewportFrame != null) {
    window.cancelAnimationFrame(viewportFrame)
    viewportFrame = null
  }
  cancelHoverClear()
  cancelHandlePositionFrame()
  clearDraftTimers()
  persistCurrentDraft()
  void flushPendingSave(false)
  destroyEditor()
})

// A search hit stays painted while the page is only being read; the first
// click or keystroke inside the editor dismisses it so the reader is never
// left with a stale highlight.
const SEARCH_HIGHLIGHT_NAME = 'lb-search-match'
// Vditor builds its IR DOM asynchronously the first time a note opens; retry
// at animation speed for roughly two seconds before assuming the match is gone.
const SEARCH_REVEAL_RETRY_MS = 50
const SEARCH_REVEAL_MAX_ATTEMPTS = 40

interface EditorTextSegment {
  node: Text
  start: number
  end: number
}

function locateTextOffset(segments: EditorTextSegment[], offset: number) {
  for (const segment of segments) {
    if (offset >= segment.start && offset <= segment.end) return segment
  }
  return undefined
}

/**
 * Ranges for every occurrence of the keyword, built block by block so a match
 * never spans the boundary between two paragraphs. Vditor splits inline
 * formatting into several text nodes, so each block's text nodes are searched
 * as one string and the hit is mapped back onto the nodes it covers.
 */
function collectSearchRanges(root: HTMLElement, keyword: string): Range[] {
  const needle = keyword.toLocaleLowerCase()
  const ranges: Range[] = []
  for (const block of Array.from(root.children)) {
    const segments: EditorTextSegment[] = []
    let combined = ''
    const walker = document.createTreeWalker(block, NodeFilter.SHOW_TEXT)
    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
      const text = node.nodeValue ?? ''
      if (!text) continue
      segments.push({ node: node as Text, start: combined.length, end: combined.length + text.length })
      combined += text
    }
    if (!combined) continue
    const haystack = combined.toLocaleLowerCase()
    let index = haystack.indexOf(needle)
    while (index >= 0) {
      const end = index + needle.length
      const from = locateTextOffset(segments, index)
      const to = locateTextOffset(segments, end)
      if (from && to) {
        const range = document.createRange()
        range.setStart(from.node, index - from.start)
        range.setEnd(to.node, end - to.start)
        ranges.push(range)
      }
      index = haystack.indexOf(needle, end)
    }
  }
  return ranges
}

function clearSearchHighlight() {
  if (typeof CSS !== 'undefined' && CSS.highlights) {
    CSS.highlights.delete(SEARCH_HIGHLIGHT_NAME)
  }
  if (searchDismissHandler) {
    window.removeEventListener('pointerdown', searchDismissHandler, true)
    window.removeEventListener('input', searchDismissHandler, true)
    searchDismissHandler = null
  }
}

function cancelSearchReveal() {
  searchRevealSeq += 1
  clearSearchHighlight()
}

/** The paint only clears once the reader touches the page, so it survives scrolling. */
function dismissSearchHighlightOnInteraction() {
  if (searchDismissHandler) return
  searchDismissHandler = (event: Event) => {
    const target = event.target
    if (!(target instanceof Node) || !editorEl.value?.contains(target)) return
    clearSearchHighlight()
  }
  window.addEventListener('pointerdown', searchDismissHandler, true)
  window.addEventListener('input', searchDismissHandler, true)
}

/**
 * Paints the matches with the CSS Custom Highlight API. The highlight is a
 * registry entry over read-only ranges, not an element wrapping the text, so
 * it can never leak into the markdown Vditor serializes on the next keystroke.
 */
function paintSearchRanges(ranges: Range[]) {
  if (typeof CSS === 'undefined' || !CSS.highlights || typeof Highlight === 'undefined') return
  CSS.highlights.set(SEARCH_HIGHLIGHT_NAME, new Highlight(...ranges))
  dismissSearchHighlightOnInteraction()
}

function scrollSearchRangeIntoView(range: Range) {
  const start = range.startContainer
  const element = start instanceof Element ? start : start.parentElement
  const line = element?.closest('p, li, h1, h2, h3, h4, h5, h6, blockquote, pre, td, th') ?? element
  line?.scrollIntoView({ behavior: 'smooth', block: 'center' })
}

/**
 * Opens a note at the line matching a search keyword: scrolls the first hit to
 * the middle of the viewport and briefly highlights every hit. Called by the
 * workspace after it has switched to the note; the editor may still be
 * building its DOM, so the lookup retries until the content is there.
 */
function revealSearchMatch(keyword: string) {
  const needle = keyword.trim()
  const seq = ++searchRevealSeq
  clearSearchHighlight()
  if (!needle) return
  void nextTick(() => {
    let attempts = 0
    const attempt = () => {
      if (seq !== searchRevealSeq) return
      // The content root can still hold the previously opened note while the
      // workspace switches; only search once the editor shows the target.
      const synced = detail.value != null && detail.value.id === workspace.activeNoteId
      const root = synced ? getEditorContentRoot() : null
      const ranges = root ? collectSearchRanges(root, needle) : []
      if (ranges.length) {
        paintSearchRanges(ranges)
        scrollSearchRangeIntoView(ranges[0])
        return
      }
      if (attempts++ < SEARCH_REVEAL_MAX_ATTEMPTS) {
        window.setTimeout(attempt, SEARCH_REVEAL_RETRY_MS)
      }
    }
    attempt()
  })
}

function scrollToHeading(index: number) {
  const root = getEditorContentRoot()
  if (!root) return
  const headings = Array.from(root.querySelectorAll<HTMLElement>('h1, h2, h3, h4, h5, h6'))
  const heading = headings[index]
  if (!heading) return
  heading.scrollIntoView({ behavior: 'smooth', block: 'center' })
  heading.classList.add('editor-heading--active')
  window.setTimeout(() => heading.classList.remove('editor-heading--active'), 1200)
}

defineExpose({ flushPendingSave, retrySave: () => flushPendingSave(true), scrollToHeading, revealSearchMatch })
</script>

<template>
  <section ref="editorPaneEl" v-loading="noteLoading" class="editor-pane lb-scroll">
    <template v-if="detail">
      <article class="document-body">
        <EditorCoverBar
          :page-cover="pageCover"
          :picker-open="coverPickerOpen"
          :presets="coverPresets"
          @toggle-picker="toggleCoverPicker"
          @set="applyPageCover"
          @clear="applyPageCover(null)"
        >
          <!-- Empty state keeps the two "add" affordances on one row above the
               title; a chosen icon gets its own larger slot above the title. -->
          <template #actions>
            <PageIconPicker v-if="!detail.icon" :icon="null" @select="applyPageIcon" />
          </template>
        </EditorCoverBar>
        <header class="editor-head">
          <div v-if="detail.icon" class="editor-head__icon">
            <PageIconPicker :icon="detail.icon" @select="applyPageIcon" />
          </div>
          <input
            v-model="title"
            class="title-input"
            name="note-title"
            aria-label="笔记标题"
            autocomplete="off"
            placeholder="未命名笔记"
            @input="onTitleInput"
            @blur="flushPendingSave(true)"
          />
          <div class="editor-meta" aria-label="页面信息">
            <span v-if="detail.updatedAt" class="editor-meta__time"
              >更新于 {{ formatShortTime(detail.updatedAt) }}</span
            >
            <span v-for="tag in (detail.tags || []).slice(0, 4)" :key="tag.id" class="editor-meta__tag">{{
              tag.name
            }}</span>
            <span v-if="(detail.tags || []).length > 4" class="editor-meta__more">+{{ detail.tags.length - 4 }}</span>
          </div>
        </header>

        <PageChildrenNavigation :pages="childPages" :disabled="openingChild || noteLoading" @open="openChildPage" />

        <Teleport to="body">
          <button
            v-show="blockHandleVisible"
            type="button"
            class="block-handle"
            :class="{ 'block-handle--selected': Boolean(selectedBlockMeta || selectedBlock) }"
            :style="blockHandleStyle"
            :aria-label="blockHandleLabel"
            :aria-pressed="Boolean(selectedBlockMeta || selectedBlock)"
            @mousedown.prevent.stop
            @pointerdown.stop
            @pointerenter="onBlockHandlePointerEnter"
            @pointerleave="onBlockHandlePointerLeave"
            @click="toggleBlockSelection"
          >
            <span class="block-handle__dots" aria-hidden="true">
              <i v-for="dot in 6" :key="dot" />
            </span>
          </button>
        </Teleport>

        <Teleport to="body">
          <button
            v-show="blockPlusVisible"
            type="button"
            class="block-plus"
            :style="blockPlusStyle"
            aria-label="在此插入块"
            title="在此插入块"
            @mousedown.prevent.stop
            @pointerdown.prevent.stop
            @pointerenter="onBlockPlusPointerEnter"
            @pointerleave="onBlockPlusPointerLeave"
            @click.stop="onBlockPlusClick"
          >
            +
          </button>
        </Teleport>

        <div class="editor-shell">
          <div ref="editorEl" class="vditor-host"></div>

          <Teleport to="body">
            <div v-if="slashVisible" ref="slashMenuEl" class="slash-menu lb-scroll" :style="slashMenuStyle">
              <div class="slash-menu__search">
                <Sparkles :size="14" />
                <span>{{ slashQuery ? `搜索 ${slashQuery}` : '输入 / 快速插入区块' }}</span>
              </div>
              <div v-for="group in slashCommandGroups" :key="group.label" class="slash-group">
                <div class="slash-group__title">{{ group.label }}</div>
                <button
                  v-for="command in group.commands"
                  :key="command.key"
                  type="button"
                  class="slash-command"
                  :class="{ selected: filteredSlashCommands[selectedSlashIndex]?.key === command.key }"
                  @mousedown.prevent
                  @mouseenter="selectedSlashIndex = filteredSlashCommands.findIndex((item) => item.key === command.key)"
                  @click="applySlashCommand(command)"
                >
                  <span class="slash-command__mark" aria-hidden="true">
                    <component :is="command.icon" :size="15" />
                  </span>
                  <span class="slash-command__body">
                    <strong>{{ command.label }}</strong>
                    <small>{{ command.hint }}</small>
                  </span>
                  <kbd v-if="command.shortcut">{{ command.shortcut }}</kbd>
                </button>
              </div>
            </div>

            <div v-if="wikiVisible" ref="wikiMenuEl" class="slash-menu wiki-page-menu lb-scroll" :style="wikiMenuStyle">
              <div class="slash-menu__search">
                <Link :size="14" />
                <span>{{ wikiQuery ? `搜索页面 ${wikiQuery}` : '输入 [[ 链接到页面' }}</span>
              </div>
              <button
                v-for="(page, index) in wikiPageResults"
                :key="page.id"
                type="button"
                class="slash-command wiki-page"
                :class="{ selected: index === wikiSelectedIndex }"
                @mousedown.prevent
                @mouseenter="wikiSelectedIndex = index"
                @click="applyWikiPage(page)"
              >
                <span class="slash-command__mark" aria-hidden="true">
                  <FileText :size="15" />
                </span>
                <span class="slash-command__body">
                  <strong>{{ page.title || '未命名页面' }}</strong>
                  <small>{{ page.depth > 0 ? '子页面' : '页面' }}</small>
                </span>
              </button>
              <p v-if="wikiPageResults.length === 0" class="wiki-page-empty">
                {{ wikiQuery ? '没有匹配的页面' : '还没有可以链接的页面' }}
              </p>
            </div>

            <div
              v-if="selectionToolbarVisible"
              ref="selectionToolbarEl"
              class="selection-toolbar"
              :style="selectionToolbarStyle"
              @mousedown.prevent
              @pointerdown.stop
            >
              <button
                type="button"
                class="selection-toolbar__action selection-toolbar__action--label"
                title="AI 改写"
                aria-label="AI 改写"
                @click="applySelectionAction((range) => aiOperate('rewrite', selectedTextForToolbar, range))"
              >
                <Sparkles :size="14" />
                <span>改写</span>
              </button>
              <button
                type="button"
                class="selection-toolbar__action selection-toolbar__action--label"
                title="AI 总结"
                aria-label="AI 总结"
                @click="applySelectionAction((range) => aiOperate('summarize', selectedTextForToolbar, range))"
              >
                <MessageCircle :size="14" />
                <span>总结</span>
              </button>
              <button
                type="button"
                class="selection-toolbar__action selection-toolbar__action--label"
                title="AI 翻译"
                aria-label="AI 翻译"
                @click="applySelectionAction((range) => aiOperate('translate', selectedTextForToolbar, range))"
              >
                <Send :size="14" />
                <span>翻译</span>
              </button>
              <span class="selection-toolbar__divider" />
              <button
                type="button"
                class="selection-toolbar__action"
                :title="selectionFormats.bold ? '取消加粗' : '加粗'"
                :class="{ active: selectionFormats.bold }"
                :aria-pressed="selectionFormats.bold"
                :disabled="isSelectionFormatDisabled('bold')"
                @click="applySelectionAction((range) => toggleSelectionFormat('bold', range))"
              >
                <strong>B</strong>
              </button>
              <button
                type="button"
                class="selection-toolbar__action"
                :title="selectionFormats.italic ? '取消斜体' : '斜体'"
                :class="{ active: selectionFormats.italic }"
                :aria-pressed="selectionFormats.italic"
                :disabled="isSelectionFormatDisabled('italic')"
                @click="applySelectionAction((range) => toggleSelectionFormat('italic', range))"
              >
                <em>I</em>
              </button>
              <button
                type="button"
                class="selection-toolbar__action"
                :title="selectionFormats.strike ? '取消删除线' : '删除线'"
                :class="{ active: selectionFormats.strike }"
                :aria-pressed="selectionFormats.strike"
                :disabled="isSelectionFormatDisabled('strike')"
                @click="applySelectionAction((range) => toggleSelectionFormat('strike', range))"
              >
                <span class="text-strike">S</span>
              </button>
              <button
                type="button"
                class="selection-toolbar__action"
                :title="selectionFormats['inline-code'] ? '取消行内代码' : '行内代码'"
                :class="{ active: selectionFormats['inline-code'] }"
                :aria-pressed="selectionFormats['inline-code']"
                :disabled="isSelectionFormatDisabled('inline-code')"
                @click="applySelectionAction((range) => toggleSelectionFormat('inline-code', range))"
              >
                <StickyNote :size="16" />
              </button>
              <button
                type="button"
                class="selection-toolbar__action"
                :title="selectionFormats.quote ? '取消引用' : '引用'"
                :class="{ active: selectionFormats.quote }"
                :aria-pressed="selectionFormats.quote"
                :disabled="isSelectionFormatDisabled('quote')"
                @click="applySelectionAction((range) => toggleSelectionFormat('quote', range))"
              >
                <MessageSquareText :size="16" />
              </button>
              <button
                type="button"
                class="selection-toolbar__action"
                title="链接"
                aria-label="链接"
                :disabled="isSelectionFormatDisabled('bold')"
                @click="applySelectionAction((range) => toggleSelectionLink(range))"
              >
                <Link :size="16" />
              </button>
              <span class="selection-toolbar__divider" />
              <button
                type="button"
                class="selection-toolbar__action selection-toolbar__action--label"
                title="复制"
                aria-label="复制"
                @click="applySelectionAction(() => copySelectedText(selectedTextForToolbar))"
              >
                <Copy :size="14" />
                <span>复制</span>
              </button>
              <button
                type="button"
                class="selection-toolbar__action selection-toolbar__action--label"
                title="剪切"
                aria-label="剪切"
                @click="applySelectionAction((range) => cutSelectedText(selectedTextForToolbar, range))"
              >
                <Scissors :size="14" />
                <span>剪切</span>
              </button>
            </div>

            <div
              v-if="linkEditorVisible"
              class="link-editor"
              :style="linkEditorStyle"
              @mousedown.prevent
              @pointerdown.stop
            >
              <label class="link-editor__label" for="lb-link-editor-url">链接地址</label>
              <input
                id="lb-link-editor-url"
                ref="linkEditorInputEl"
                v-model="linkEditorUrl"
                class="link-editor__input"
                type="url"
                placeholder="https://"
                autocomplete="off"
                spellcheck="false"
                @keydown="onLinkEditorKeydown"
              />
              <div class="link-editor__preview" :title="linkEditorText">{{ linkEditorText }}</div>
              <div class="link-editor__actions">
                <button type="button" class="link-editor__btn" @click="hideLinkEditor">取消</button>
                <button type="button" class="link-editor__btn link-editor__btn--primary" @click="confirmLinkEditor">
                  确定
                </button>
              </div>
            </div>

            <div
              v-if="tableToolbarVisible"
              class="table-toolbar"
              :style="tableToolbarStyle"
              @mousedown.prevent
              @pointerdown.stop
            >
              <button
                type="button"
                :title="activeTableRowIsHeader ? '不能在表头上方插入数据行' : '上方插入行'"
                :disabled="activeTableRowIsHeader"
                @click="runTableAction((cell) => insertTableRow(cell, 'above'))"
              >
                <ArrowUp :size="16" />
              </button>
              <button
                type="button"
                title="下方插入行"
                aria-label="下方插入行"
                @click="runTableAction((cell) => insertTableRow(cell, 'below'))"
              >
                <ArrowDown :size="16" />
              </button>
              <span class="table-toolbar__divider" />
              <button
                type="button"
                title="左侧插入列"
                aria-label="左侧插入列"
                @click="runTableAction((cell) => insertTableColumn(cell, 'left'))"
              >
                <ArrowLeft :size="16" />
              </button>
              <button
                type="button"
                title="右侧插入列"
                aria-label="右侧插入列"
                @click="runTableAction((cell) => insertTableColumn(cell, 'right'))"
              >
                <ArrowRight :size="16" />
              </button>
              <span class="table-toolbar__divider" />
              <button
                type="button"
                class="danger"
                :title="activeTableRowIsHeader ? '表头行不能删除' : '删除行'"
                :disabled="activeTableRowIsHeader"
                @click="runTableAction(deleteTableRow)"
              >
                <Trash2 :size="16" />
              </button>
              <button
                type="button"
                class="danger"
                title="删除列"
                aria-label="删除列"
                @click="runTableAction(deleteTableColumn)"
              >
                <Trash2 :size="16" />
              </button>
            </div>
          </Teleport>
        </div>
      </article>
    </template>

    <div v-else class="empty-state lb-empty-state">
      <span class="lb-empty-state__icon" aria-hidden="true"><FileText :size="20" /></span>
      <strong>开始记录</strong>
      <p>从左侧选择页面，或新建一篇笔记。</p>
      <button type="button" class="lb-empty-state__action" @click="createFirstPage">新建页面</button>
    </div>

    <NoteConflictDialog
      :open="conflictDialogOpen"
      :cloud="conflictCloud"
      :local="conflictLocal"
      :busy="conflictBusy"
      @resolve="resolveConflict"
      @close="onConflictDialogClose"
    />
  </section>
</template>

<style scoped>
.editor-pane {
  display: flex;
  flex-direction: column;
  min-width: 0;
  flex: 1;
  height: 100%;
  background: var(--lb-editor-bg);
  overflow-y: auto;
}

.empty-state {
  min-height: 100%;
  flex: 1;
  gap: 10px;
}

.empty-state .lb-empty-state__icon {
  width: 44px;
  height: 44px;
  font-size: 20px;
}

.empty-state strong {
  font-size: 18px;
}

.empty-state p {
  max-width: 32ch;
}

.document-body {
  width: min(var(--lb-content-max-width), 100%);
  margin: 0 auto;
  padding: 56px 48px 140px;
}

.editor-head {
  padding-bottom: 8px;
}

.editor-shell :deep(.editor-heading--active) {
  border-radius: var(--lb-radius-sm);
  background: color-mix(in srgb, var(--lb-accent) 12%, transparent);
  transition: background-color var(--lb-motion-fast);
}

.editor-head__icon {
  margin: 2px 0 6px;
}

.editor-head__icon :deep(.page-icon__trigger) {
  width: auto;
  height: auto;
  min-width: 0;
  padding: 2px 6px 2px 0;
  border-radius: var(--lb-radius-md);
}

.editor-head__icon :deep(.page-icon__emoji) {
  font-size: 56px;
  line-height: 1.1;
}

.title-input {
  flex: 1;
  min-width: 0;
  width: 100%;
  margin: 2px 0 0;
  border: none;
  outline: none;
  background: transparent;
  color: var(--lb-text-strong);
  font-size: 40px;
  font-weight: 700;
  line-height: 1.1;
  letter-spacing: -0.02em;
}

.title-input::placeholder {
  color: var(--lb-text-faint);
}

.title-input:focus-visible {
  outline: 0;
  box-shadow: inset 0 -1px 0 var(--lb-border-strong);
}

.editor-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-height: 22px;
  margin-top: 6px;
  margin-bottom: 2px;
  color: var(--lb-text-faint);
  font-size: 12px;
}

.editor-meta__time {
  margin-right: 4px;
}

.editor-meta__tag,
.editor-meta__more {
  display: inline-flex;
  align-items: center;
  min-height: 22px;
  border-radius: 999px;
  background: var(--lb-surface-hover);
  padding: 0 8px;
  color: var(--lb-text-muted);
}

.editor-shell {
  position: relative;
  min-height: 480px;
  margin-top: 10px;
  contain: layout;
}

.block-plus {
  position: fixed;
  z-index: var(--lb-z-popover);
  width: 24px;
  height: 24px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface);
  box-shadow: var(--lb-shadow-handle);
  color: var(--lb-text-muted);
  cursor: pointer;
  font-size: 16px;
  font-weight: 500;
  line-height: 1;
  opacity: 0.9;
  transition:
    opacity var(--lb-motion-fast),
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast),
    box-shadow var(--lb-motion-fast);
}

.block-plus:hover,
.block-plus:focus-visible {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
  opacity: 1;
  box-shadow: var(--lb-shadow-handle-hover);
}

.block-handle {
  position: fixed;
  z-index: var(--lb-z-popover);
  width: 26px;
  height: 30px;
  display: grid;
  place-items: center;
  border: 1px solid transparent;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface);
  box-shadow: var(--lb-shadow-handle);
  color: var(--lb-text-faint);
  cursor: pointer;
  opacity: 0.84;
  pointer-events: auto;
  transition:
    opacity var(--lb-motion-fast),
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast),
    border-color var(--lb-motion-fast),
    box-shadow var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.block-handle:hover,
.block-handle:focus-visible {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
  opacity: 1;
  box-shadow: var(--lb-shadow-handle-hover);
}

.block-handle--selected,
.block-handle--selected:hover,
.block-handle--selected:focus-visible {
  outline: 0;
  border-color: color-mix(in srgb, var(--lb-accent) 28%, var(--lb-border));
  background: color-mix(in srgb, var(--lb-accent-soft) 88%, var(--lb-surface));
  color: var(--lb-accent-strong);
  opacity: 1;
  box-shadow:
    0 0 0 1px color-mix(in srgb, var(--lb-accent) 10%, transparent),
    var(--lb-shadow-handle-hover);
}

.block-handle__dots {
  display: grid;
  grid-template-columns: repeat(2, 3px);
  grid-template-rows: repeat(3, 3px);
  gap: 2px;
}

.block-handle__dots i {
  width: 3px;
  height: 3px;
  border-radius: 50%;
  background: currentColor;
}

.vditor-host {
  min-height: 480px;
  height: auto;
  contain: layout;
}

.slash-menu {
  position: fixed;
  z-index: var(--lb-z-popover);
  width: min(320px, calc(100vw - 24px));
  max-height: min(420px, calc(100vh - 24px));
  overflow-y: auto;
  padding: 6px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  box-shadow: var(--lb-shadow-popover);
  animation: slash-in var(--lb-motion-fast);
  contain: layout;
}

.slash-menu__search {
  display: flex;
  align-items: center;
  gap: 6px;
  min-height: 30px;
  margin-bottom: 2px;
  padding: 0 8px;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.slash-group + .slash-group {
  margin-top: 4px;
}

.slash-group__title {
  padding: 6px 8px 2px;
  color: var(--lb-text-faint);
  font-size: 12px;
  font-weight: 600;
}

.slash-command {
  width: 100%;
  min-height: 40px;
  display: grid;
  grid-template-columns: 28px minmax(0, 1fr) auto;
  align-items: center;
  gap: 10px;
  padding: 5px 6px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text);
  text-align: left;
  cursor: pointer;
  transition: background-color var(--lb-motion-fast);
}

.slash-command:hover {
  background: var(--lb-surface-hover);
}

.slash-command.selected {
  background: color-mix(in srgb, var(--lb-accent) 10%, var(--lb-surface-active));
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--lb-accent) 16%, transparent);
}

.slash-command__mark {
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--lb-border-soft);
  border-radius: var(--lb-radius-md);
  background: var(--lb-panel-bg);
  color: var(--lb-text-muted);
  font-size: 15px;
}

.slash-command.selected .slash-command__mark,
.slash-command:hover .slash-command__mark {
  color: var(--lb-text-strong);
  border-color: var(--lb-border);
  background: var(--lb-surface);
}

.slash-command__body {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.slash-command strong {
  overflow: hidden;
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.slash-command small {
  color: var(--lb-text-muted);
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.slash-command kbd {
  color: var(--lb-text-faint);
  font-size: 12px;
  font-family: inherit;
}

.wiki-page-empty {
  margin: 4px 8px 8px;
  color: var(--lb-text-faint);
  font-size: 12px;
}

.selection-toolbar,
.table-toolbar {
  position: fixed;
  z-index: var(--lb-z-popover);
  min-height: 36px;
  height: auto;
  display: inline-flex;
  align-items: center;
  flex-wrap: nowrap;
  gap: 2px;
  padding: 3px;
  border-radius: var(--lb-radius-lg);
  animation: slash-in var(--lb-motion-fast);
}

.selection-toolbar {
  width: auto;
  max-width: calc(100vw - 24px);
  flex-wrap: wrap;
  border: 1px solid var(--lb-inverse-border);
  background: var(--lb-inverse-bg);
  color: var(--lb-inverse-text);
  box-shadow: var(--lb-inverse-shadow);
}

.link-editor {
  position: fixed;
  z-index: var(--lb-z-popover);
  width: min(360px, calc(100vw - 24px));
  display: grid;
  gap: 8px;
  padding: 10px;
  border: 1px solid var(--lb-inverse-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-inverse-bg);
  color: var(--lb-inverse-text);
  box-shadow: var(--lb-inverse-shadow);
  animation: slash-in var(--lb-motion-fast);
}

.link-editor__label {
  color: color-mix(in srgb, var(--lb-inverse-text) 72%, transparent);
  font-size: 12px;
  font-weight: 500;
}

.link-editor__input {
  width: 100%;
  height: 34px;
  border: 1px solid var(--lb-inverse-border);
  border-radius: var(--lb-radius-md);
  background: color-mix(in srgb, var(--lb-inverse-text) 8%, transparent);
  padding: 0 10px;
  color: var(--lb-inverse-text);
  outline: 0;
}

.link-editor__input::placeholder {
  color: color-mix(in srgb, var(--lb-inverse-text) 42%, transparent);
}

.link-editor__input:focus {
  border-color: color-mix(in srgb, var(--lb-accent) 55%, var(--lb-inverse-text));
}

.link-editor__input:focus {
  border-color: color-mix(in srgb, var(--lb-accent) 55%, var(--lb-inverse-text));
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--lb-accent) 28%, transparent);
}

.link-editor__preview {
  overflow: hidden;
  color: color-mix(in srgb, var(--lb-inverse-text) 62%, transparent);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.link-editor__actions {
  display: flex;
  justify-content: flex-end;
  gap: 6px;
}

.link-editor__btn {
  min-height: 30px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  padding: 0 10px;
  color: var(--lb-inverse-text);
  font: inherit;
  font-size: 12px;
  font-weight: 560;
  cursor: pointer;
}

.link-editor__btn:hover,
.link-editor__btn:focus-visible {
  background: var(--lb-inverse-hover);
}

.link-editor__btn--primary {
  background: var(--lb-accent);
  color: var(--lb-inverse-text);
}

.link-editor__btn--primary:hover,
.link-editor__btn--primary:focus-visible {
  background: color-mix(in srgb, var(--lb-accent) 88%, var(--lb-inverse-text));
}

@media (max-width: 640px) {
  .selection-toolbar__action--label span {
    display: none;
  }

  .selection-toolbar__action--label {
    min-width: 30px;
    padding: 0 6px;
  }
}

.table-toolbar {
  min-width: 0;
  border: 1px solid var(--lb-border);
  background: var(--lb-surface);
  color: var(--lb-text);
  box-shadow: var(--lb-shadow-popover);
}

.selection-toolbar button,
.table-toolbar button {
  min-width: 30px;
  height: 30px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: inherit;
  padding: 0 6px;
  font-size: 13px;
  font-weight: 650;
  cursor: pointer;
  white-space: nowrap;
}

.selection-toolbar__action--label {
  min-width: 0;
  padding: 0 8px;
  font-size: 12px;
  font-weight: 560;
}

.selection-toolbar button:hover:not(:disabled),
.selection-toolbar button.active {
  background: var(--lb-inverse-hover);
}

.selection-toolbar button.active {
  box-shadow: inset 0 0 0 1px var(--lb-inverse-border);
}

.table-toolbar button {
  color: var(--lb-text-muted);
}

.table-toolbar button:hover:not(:disabled) {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.table-toolbar button.danger:hover:not(:disabled) {
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
}

.selection-toolbar button:disabled,
.table-toolbar button:disabled {
  opacity: 0.38;
  cursor: not-allowed;
}

.selection-toolbar__divider,
.table-toolbar__divider {
  width: 1px;
  height: 18px;
  margin: 0 2px;
}

.selection-toolbar__divider {
  background: var(--lb-inverse-divider);
}

.table-toolbar__divider {
  background: var(--lb-border);
}

.text-strike {
  text-decoration: line-through;
}

:deep(.vditor) {
  height: auto !important;
  min-height: 480px;
  border: none;
  background: transparent;
}

@keyframes slash-in {
  from {
    opacity: 0;
    transform: translateY(3px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

:deep(.vditor-toolbar) {
  display: none;
}

:deep(.vditor-ir) {
  background: transparent;
}

/* Vditor paints the editable pre with its own light --panel-background-color and
   --textarea-background-color (the latter only swapped under .vditor--dark, which
   this app never adds), so the whole editor stays white at night. Let the page
   surface show through instead. The extra `.vditor` step out-specifies Vditor's
   own rule including its `:focus` variant, without !important; scoped to the
   direct child so code blocks keep their own fill. */
:deep(.vditor .vditor-ir > pre.vditor-reset) {
  background-color: transparent;
}

:deep(.vditor-reset) {
  color: var(--lb-text-strong);
  font-size: 16px;
  line-height: 1.78;
  letter-spacing: 0.002em;
  padding: 0 !important;
}

:deep(.vditor-reset h1),
:deep(.vditor-reset h2),
:deep(.vditor-reset h3) {
  color: var(--lb-text-strong);
  line-height: 1.3;
  font-weight: 650;
  letter-spacing: -0.005em;
}

:deep(.vditor-reset h1) {
  margin: 1.5em 0 0.4em;
  font-size: 30px;
}

:deep(.vditor-reset h2) {
  margin: 1.45em 0 0.35em;
  padding-bottom: 0;
  border-bottom: 0;
  font-size: 22px;
}

:deep(.vditor-reset h3) {
  margin: 1.3em 0 0.3em;
  font-size: 18px;
  letter-spacing: 0.004em;
}

:deep(.vditor-reset p),
:deep(.vditor-reset ul),
:deep(.vditor-reset ol) {
  margin: 0.4em 0;
}

:deep(.vditor-reset li + li) {
  margin-top: 0.28em;
}

:deep(.vditor-reset blockquote) {
  margin: 14px 0;
  padding: 6px 12px;
  border-left: 3px solid var(--lb-border-focus);
  border-radius: 0 var(--lb-radius-sm) var(--lb-radius-sm) 0;
  background: var(--lb-panel-bg);
  color: var(--lb-text-muted);
}

:deep(.vditor-reset table) {
  width: max-content;
  min-width: min(680px, 100%);
  max-width: 100%;
  position: relative;
  margin: 14px 0;
  border: 1px solid var(--lb-border-medium);
  border-radius: var(--lb-radius-sm);
  border-collapse: separate;
  border-spacing: 0;
  display: table;
  overflow: auto;
}

:deep(.vditor-reset th),
:deep(.vditor-reset td) {
  border: 0;
  border-right: 1px solid var(--lb-border-soft);
  border-bottom: 1px solid var(--lb-border-soft);
  height: 36px;
  min-width: 78px;
  padding: 5px 10px;
  vertical-align: middle;
  white-space: normal;
  transition: background-color 0.12s ease;
}

:deep(.vditor-reset th:hover),
:deep(.vditor-reset td:hover),
:deep(.vditor-reset th:focus),
:deep(.vditor-reset td:focus) {
  background: var(--lb-app-bg);
}

:deep(.vditor-reset table:focus-within) {
  box-shadow: 0 0 0 2px var(--lb-accent-ring);
}

:deep(.vditor-reset th:last-child),
:deep(.vditor-reset td:last-child) {
  border-right: 0;
}

:deep(.vditor-reset tr:last-child td) {
  border-bottom: 0;
}

:deep(.vditor-reset th) {
  background: var(--lb-app-bg);
  color: var(--lb-text-muted);
  font-weight: 600;
}

:deep(.vditor-reset table td:first-child::after),
:deep(.vditor-reset table th:first-child::after) {
  content: none;
  display: none;
}

:deep(.vditor-ir__node[data-type='code-block']),
:deep(.vditor-reset pre:not(.vditor-reset)) {
  position: relative;
  margin: 14px 0;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: var(--lb-app-bg);
  overflow: hidden;
}

/* Quiet block hover wash — lighter than selection. */
:deep(.vditor-reset > .lb-block-hover),
:deep(.vditor-reset [data-block='0'].lb-block-hover),
:deep(.vditor-reset table.lb-block-hover),
:deep(.vditor-ir__node[data-type='code-block'].lb-block-hover),
:deep(.vditor-ir__node.lb-block-hover) {
  border-radius: var(--lb-radius-sm);
  background:
    linear-gradient(
      color-mix(in srgb, var(--lb-text) 4%, transparent),
      color-mix(in srgb, var(--lb-text) 4%, transparent)
    ),
    var(--lb-editor-bg, transparent);
  transition: background-color var(--lb-motion-fast);
}

:deep(.vditor-ir__node[data-type='code-block'].lb-block-hover) {
  background:
    linear-gradient(
      color-mix(in srgb, var(--lb-text) 5%, transparent),
      color-mix(in srgb, var(--lb-text) 5%, transparent)
    ),
    var(--lb-app-bg);
}

:deep(.vditor-reset table.lb-block-hover) {
  background:
    linear-gradient(
      color-mix(in srgb, var(--lb-text) 3.5%, transparent),
      color-mix(in srgb, var(--lb-text) 3.5%, transparent)
    ),
    var(--lb-surface, #fff);
}

/* Notion-like block selection: soft inset wash, no outer ring (outer glow gets clipped). */
:deep(.vditor-reset > .lb-block-selected),
:deep(.vditor-reset [data-block='0'].lb-block-selected),
:deep(.vditor-reset table.lb-block-selected),
:deep(.vditor-ir__node[data-type='code-block'].lb-block-selected),
:deep(.vditor-ir__node.lb-block-selected) {
  position: relative;
  border-radius: var(--lb-radius-sm);
  outline: none;
  background:
    linear-gradient(
      color-mix(in srgb, var(--lb-accent) 11%, transparent),
      color-mix(in srgb, var(--lb-accent) 11%, transparent)
    ),
    var(--lb-editor-bg, transparent);
  /* Inset ring stays inside the block box so L/R edges are not clipped. */
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--lb-accent) 18%, transparent);
  overflow: visible;
  transition:
    background-color var(--lb-motion-fast),
    box-shadow var(--lb-motion-fast);
}

/* Code blocks already have a filled surface; keep selection readable. */
:deep(.vditor-ir__node[data-type='code-block'].lb-block-selected) {
  background:
    linear-gradient(
      color-mix(in srgb, var(--lb-accent) 10%, transparent),
      color-mix(in srgb, var(--lb-accent) 10%, transparent)
    ),
    var(--lb-app-bg);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--lb-accent) 20%, transparent);
}

/* Tables keep their own chrome; wash the frame only. */
:deep(.vditor-reset table.lb-block-selected) {
  background:
    linear-gradient(
      color-mix(in srgb, var(--lb-accent) 8%, transparent),
      color-mix(in srgb, var(--lb-accent) 8%, transparent)
    ),
    var(--lb-surface, #fff);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--lb-accent) 16%, transparent);
}

:deep(.vditor-reset table.lb-block-selected th),
:deep(.vditor-reset table.lb-block-selected td) {
  background: transparent;
}

/* Lists/quotes: keep inner markers readable while selection wash shows on host. */
:deep(.vditor-reset > .lb-block-selected > li),
:deep(.vditor-reset > .lb-block-selected > p) {
  border-radius: var(--lb-radius-sm);
}

:deep(.vditor-ir__node[data-type='code-block']) {
  padding-top: 28px;
}

:deep(.vditor-reset pre:not(.vditor-reset)) {
  padding: 28px 0 0;
}

:deep(.vditor-ir__node[data-type='code-block']::before),
:deep(.vditor-reset pre:not(.vditor-reset)::before) {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 28px;
  display: flex;
  align-items: center;
  padding: 0 12px;
  border-bottom: 1px solid var(--lb-border-soft);
  color: var(--lb-text-muted);
  font-size: 12px;
}

:deep(.vditor-ir__node[data-type='code-block']::before) {
  content: '';
}

:deep(.vditor-reset pre:not(.vditor-reset)::before) {
  content: '代码';
}

:deep(.vditor-ir__node[data-type='code-block'] span[data-type='code-block-info']) {
  position: absolute;
  top: 0;
  left: 12px;
  z-index: 1;
  width: auto !important;
  height: 28px !important;
  display: inline-flex !important;
  align-items: center;
  overflow: visible !important;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 28px;
  text-transform: capitalize;
}

:deep(.vditor-ir__node[data-type='code-block'] > pre),
:deep(.vditor-ir__node[data-type='code-block'] pre:not(.vditor-reset)) {
  margin: 0;
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
  overflow: auto;
}

:deep(.vditor-ir__node[data-type='code-block']:not(.vditor-ir__node--expand) .vditor-ir__marker--pre) {
  display: none;
}

:deep(.vditor-ir__node--expand[data-type='code-block'] .vditor-ir__preview) {
  display: none;
}

:deep(.vditor-ir__node[data-type='code-block'] > pre::before),
:deep(.vditor-ir__node[data-type='code-block'] > pre::after),
:deep(.vditor-ir__node[data-type='code-block'] pre:not(.vditor-reset)::before),
:deep(.vditor-ir__node[data-type='code-block'] pre:not(.vditor-reset)::after) {
  content: none;
  display: none;
}

:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-java)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-java)::before) {
  content: 'Java';
}

:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-javascript)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-javascript)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-js)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-js)::before) {
  content: 'JavaScript';
}

:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-typescript)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-typescript)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-ts)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-ts)::before) {
  content: 'TypeScript';
}

:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-sql)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-sql)::before) {
  content: 'SQL';
}

:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-bash)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-bash)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-shell)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-shell)::before) {
  content: 'Shell';
}

:deep(.vditor-ir__node[data-type='code-block']::after),
:deep(.vditor-reset pre:not(.vditor-reset)::after) {
  content: '复制';
  position: absolute;
  top: 0;
  right: 0;
  height: 28px;
  display: flex;
  align-items: center;
  padding: 0 12px;
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  opacity: 0;
  transition:
    opacity var(--lb-motion-fast),
    color var(--lb-motion-fast),
    background-color var(--lb-motion-fast);
}

:deep(.vditor-ir__node[data-type='code-block']:hover::after),
:deep(.vditor-ir__node[data-type='code-block']:focus-within::after),
:deep(.vditor-reset pre:not(.vditor-reset):hover::after),
:deep(.vditor-reset pre:not(.vditor-reset):focus-within::after) {
  opacity: 1;
  color: var(--lb-text-strong);
  background: color-mix(in srgb, var(--lb-surface) 82%, transparent);
}

:deep(.vditor-ir__node[data-type='code-block'].lb-code-copied::after),
:deep(.vditor-reset pre:not(.vditor-reset).lb-code-copied::after) {
  content: '已复制';
  opacity: 1;
  color: var(--lb-green-text);
  background: color-mix(in srgb, var(--lb-green-bg) 88%, transparent);
}

:deep(.vditor-reset pre:not(.vditor-reset) code),
:deep(.vditor-ir__node[data-type='code-block'] code) {
  display: block;
  padding: 10px 12px 12px;
  background: transparent;
  font-size: 13px;
  line-height: 1.6;
  white-space: pre;
  tab-size: 2;
}

:deep(.vditor-ir pre.vditor-reset) {
  padding: 0;
  background: transparent;
}

:deep(.vditor-counter) {
  color: var(--lb-text-faint);
}

@media (max-width: 760px) {
  .document-body {
    width: 100%;
    padding: 36px 20px 104px;
  }

  .page-cover__banner {
    height: 88px;
  }

  .page-cover__actions {
    opacity: 1;
  }

  .title-input {
    font-size: 30px;
  }

  .editor-head__icon :deep(.page-icon__emoji) {
    font-size: 44px;
  }
}

@media (pointer: coarse) {
  .selection-toolbar button,
  .table-toolbar button {
    min-width: 40px;
    height: 40px;
  }

  .block-plus,
  .block-handle {
    min-width: 36px;
    min-height: 36px;
  }
}
</style>
