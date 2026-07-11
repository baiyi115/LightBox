<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, type Component } from 'vue'
import { storeToRefs } from 'pinia'
import { ElMessage } from 'element-plus/es/components/message/index'
import {
  ArrowDown,
  ArrowLeft,
  ArrowRight,
  ArrowUp,
  ChatDotRound,
  ChatLineRound,
  CopyDocument,
  Cpu,
  Delete,
  Document,
  DocumentAdd,
  EditPen,
  Grid,
  Link,
  List,
  MagicStick,
  Memo,
  Minus,
  Picture,
  Promotion,
  Reading,
  Scissor,
  Select,
  Sort,
  WarningFilled,
} from '@element-plus/icons-vue'
import Vditor from 'vditor'
import 'vditor/dist/index.css'
import { updateNote } from '@/api/note'
import { uploadImage } from '@/api/file'
import { useWorkspaceStore } from '@/stores/workspace'
import { copyText } from '@/utils/clipboard'
import { operateAiText } from '@/api/agent'
import { confirmAction } from '@/composables/useConfirm'
import type { NoteDetail, TagResponse } from '@/types/api'

const AUTO_SAVE_DELAY_MS = 1200
const DRAFT_SAVE_DELAY_MS = 2500
const DRAFT_MAX_CONTENT_LENGTH = 500_000
const DRAFT_MAX_COUNT = 8
const DRAFT_INDEX_KEY = 'lightbox_note_draft_index'
const DRAFT_KEY_PREFIX = 'lightbox_note_draft_'
const COVER_KEY_PREFIX = 'lightbox_note_cover_'
const SLASH_MENU_WIDTH = 320
const SLASH_MENU_MAX_HEIGHT = 420
const SELECTION_TOOLBAR_WIDTH = 520
const SELECTION_TOOLBAR_DELAY_MS = 220

interface SlashCommand {
  key: string
  label: string
  hint: string
  group: string
  icon: Component
  shortcut?: string
  markdown?: string
  run?: () => Promise<void>
}

interface SlashCommandGroup {
  label: string
  commands: SlashCommand[]
}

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

interface NoteDraft {
  noteId: number
  title: string
  contentMd: string
  updatedAt: string
}

const editorEl = ref<HTMLElement>()
const detail = ref<NoteDetail | null>(null)
const title = ref('')
const blockPlusPosition = ref({ left: 0, top: 0 })
const blockPlusVisible = ref(false)
const hoveredParagraph = ref<HTMLElement | null>(null)
let lastPlusParagraph: HTMLElement | null = null

const COVER_PRESETS = [
  { id: 'slate', label: 'slate', value: 'linear-gradient(135deg, #d7dbe2 0%, #eef1f5 55%, #f7f7f5 100%)' },
  { id: 'sand', label: 'sand', value: 'linear-gradient(135deg, #e8dfd0 0%, #f4eee4 55%, #faf7f2 100%)' },
  { id: 'mist', label: 'mist', value: 'linear-gradient(135deg, #c9d7ea 0%, #e4edf8 55%, #f5f8fc 100%)' },
  { id: 'sage', label: 'sage', value: 'linear-gradient(135deg, #c9ddd0 0%, #e4f0e8 55%, #f4faf6 100%)' },
  { id: 'blush', label: 'blush', value: 'linear-gradient(135deg, #ebcfcf 0%, #f6e8e8 55%, #fcf6f6 100%)' },
  { id: 'lavender', label: 'lavender', value: 'linear-gradient(135deg, #d8d0ea 0%, #ece7f7 55%, #f8f6fc 100%)' },
  { id: 'amber', label: 'amber', value: 'linear-gradient(135deg, #ecd7ad 0%, #f7ebcf 55%, #fcf7ea 100%)' },
  { id: 'solid-soft', label: 'soft', value: '#f0f0ed' },
] as const

const pageCover = ref<string | null>(null)
const coverPickerOpen = ref(false)
const coverPickerEl = ref<HTMLElement>()
const coverPresets = COVER_PRESETS
const saving = ref(false)
const saveStatus = ref<SaveStatus>('saved')
const slashVisible = ref(false)
const slashQuery = ref('')
const selectedSlashIndex = ref(0)
const slashMenuPosition = ref({ left: 0, top: 12 })
const slashMenuMaxHeight = ref(SLASH_MENU_MAX_HEIGHT)
const slashMenuEl = ref<HTMLElement>()
const selectionToolbarVisible = ref(false)
const selectionToolbarEl = ref<HTMLElement>()
const selectionToolbarPosition = ref({ left: 0, top: 0 })
const selectionToolbarMeasuredWidth = ref(SELECTION_TOOLBAR_WIDTH)
const selectedTextForToolbar = ref('')
const linkEditorVisible = ref(false)
const linkEditorEl = ref<HTMLElement>()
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

let vditor: Vditor | null = null
let editorReady = false
let syncingEditor = false
let syncingState = false
let pendingContent = ''
let lastSavedFingerprint = ''
let saveTimer: ReturnType<typeof setTimeout> | null = null
let draftTimer: ReturnType<typeof setTimeout> | null = null
let draftIdleHandle: number | null = null
let inFlightSave: Promise<boolean> | null = null
let queuedSave = false
let editorEventsBound = false
let editorEventTarget: HTMLElement | null = null
let editorSyncSeq = 0
let activeNoteSyncSeq = 0
let slashRange: Range | null = null
let slashSelectionFrame: number | null = null
let slashClampFrame: number | null = null
let textActionRange: Range | null = null
let selectionToolbarTimer: number | null = null
const checkedDraftIds = new Set<number>()

watch(saveStatus, (status) => emit('save-status', status), { immediate: true })
watch(selectedSlashIndex, () => {
  if (!slashVisible.value) return
  void nextTick(() => scrollSelectedSlashIntoView())
})

const slashCommands = computed<SlashCommand[]>(() => [
  {
    key: 'heading',
    label: '标题 2',
    hint: '中等大小的章节标题',
    group: '基础区块',
    icon: EditPen,
    shortcut: '##',
    markdown: '## 标题\n',
  },
  {
    key: 'heading-1',
    label: '标题 1',
    hint: '页面中的大标题',
    group: '基础区块',
    icon: Reading,
    shortcut: '#',
    markdown: '# 标题\n',
  },
  {
    key: 'heading-3',
    label: '标题 3',
    hint: '更轻量的小标题',
    group: '基础区块',
    icon: Memo,
    shortcut: '###',
    markdown: '### 标题\n',
  },
  {
    key: 'todo',
    label: '待办',
    hint: '插入待办清单',
    group: '列表',
    icon: Select,
    shortcut: '[]',
    markdown: '- [ ] 待办事项\n',
  },
  {
    key: 'list',
    label: '项目符号列表',
    hint: '创建简单列表',
    group: '列表',
    icon: List,
    shortcut: '-',
    markdown: '- 列表项\n',
  },
  {
    key: 'ordered-list',
    label: '有序列表',
    hint: '创建编号列表',
    group: '列表',
    icon: Sort,
    shortcut: '1.',
    markdown: '1. 列表项\n',
  },
  {
    key: 'quote',
    label: '引用',
    hint: '插入引用块',
    group: '基础区块',
    icon: ChatLineRound,
    shortcut: '>',
    markdown: '> 引用内容\n',
  },
  {
    key: 'callout',
    label: '提示块',
    hint: '插入 callout 提示',
    group: '基础区块',
    icon: WarningFilled,
    markdown: '> [!NOTE]\n> 重点说明\n',
  },
  {
    key: 'code',
    label: '代码块',
    hint: '插入 fenced code block',
    group: '基础区块',
    icon: Cpu,
    shortcut: '```',
    markdown: '```java\n\n```\n',
  },
  {
    key: 'table',
    label: '表格',
    hint: '插入可编辑 Markdown 表格',
    group: '媒体与数据',
    icon: Grid,
    markdown: '| 列 A | 列 B | 列 C | 列 D |\n| --- | --- | --- | --- |\n|  |  |  |  |\n|  |  |  |  |\n|  |  |  |  |\n|  |  |  |  |\n',
  },
  {
    key: 'image',
    label: '图片',
    hint: '上传图片并插入',
    group: '媒体与数据',
    icon: Picture,
    run: insertImageFromPicker,
  },
  {
    key: 'divider',
    label: '分割线',
    hint: '插入水平分割线',
    group: '基础区块',
    icon: Minus,
    shortcut: '---',
    markdown: '\n---\n',
  },
  {
    key: 'subpage',
    label: '子页面',
    hint: '在当前页面下新建子页面',
    group: '媒体与数据',
    icon: DocumentAdd,
    run: createSubPage,
  },
  {
    key: 'ai-summarize',
    label: 'AI 总结',
    hint: '总结当前笔记，结果插入光标处',
    group: 'AI',
    icon: MagicStick,
    run: () => runAiSlashCommand('summarize'),
  },
  {
    key: 'ai-translate',
    label: 'AI 翻译',
    hint: '翻译当前笔记为英文',
    group: 'AI',
    icon: Promotion,
    run: () => runAiSlashCommand('translate'),
  },
  {
    key: 'ai-expand',
    label: 'AI 扩写',
    hint: '基于当前笔记扩展内容',
    group: 'AI',
    icon: ChatDotRound,
    run: () => runAiSlashCommand('expand'),
  },
  {
    key: 'ai-continue',
    label: 'AI 续写',
    hint: '基于当前笔记续写',
    group: 'AI',
    icon: Document,
    run: () => runAiSlashCommand('continue'),
  },
])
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

const slashCommandGroups = computed<SlashCommandGroup[]>(() => {
  const groups = new Map<string, SlashCommand[]>()
  filteredSlashCommands.value.forEach((command) => {
    groups.set(command.group, [...(groups.get(command.group) || []), command])
  })
  return Array.from(groups.entries()).map(([label, commands]) => ({ label, commands }))
})

watch(filteredSlashCommands, () => {
  selectedSlashIndex.value = 0
})

function initEditor() {
  if (!editorEl.value || vditor) {
    return
  }
  vditor = new Vditor(editorEl.value, {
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
          ElMessage.error('图片上传失败')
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
      bindEditorEvents()
      if (detail.value) {
        setEditorValue(detail.value.contentMd || '')
      }
    },
  })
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
}

function updateSlashStateFromValue() {
  scheduleSlashSelectionUpdate()
}

function bindEditorEvents() {
  if (!editorEl.value || editorEventsBound) return
  editorEventTarget = editorEl.value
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
  editorEventsBound = false
  editorEventTarget = null
}

function destroyEditor() {
  unbindEditorEvents()
  hideSelectionToolbar()
  hideLinkEditor()
  hideTableToolbar()
  clearBlockSelection()
  cancelHoverClear()
  cancelHandlePositionFrame()
  hoveredBlock.value = null
  markBlockHovered(null)
  vditor?.destroy()
  vditor = null
  editorReady = false
  editorSyncSeq += 1
  syncingEditor = false
  slashRange = null
  slashVisible.value = false
  cancelSlashMenuClamp()
}

const CODE_BLOCK_SELECTOR = '.vditor-ir__node[data-type="code-block"], [data-type="code-block"]'
const SELECTABLE_BLOCK_SELECTOR = `table, ${CODE_BLOCK_SELECTOR}`

/** Vditor IR content root; top-level children are the real selectable blocks. */
function getEditorContentRoot(): HTMLElement | null {
  if (!editorEl.value) return null
  const candidates = [
    editorEl.value.querySelector('.vditor-ir pre.vditor-reset'),
    editorEl.value.querySelector('.vditor-ir .vditor-reset'),
    editorEl.value.querySelector('pre.vditor-reset'),
    editorEl.value.querySelector('.vditor-reset'),
    editorEl.value.querySelector('[contenteditable="true"]'),
  ]
  for (const node of candidates) {
    if (node instanceof HTMLElement) return node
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
    let el: HTMLElement | null =
      target instanceof HTMLElement ? target : target.parentElement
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
  let node: HTMLElement | null =
    target instanceof HTMLElement ? target : target.parentElement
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
    ? Array.from(root.children).filter(
        (el): el is HTMLElement => el instanceof HTMLElement && el.tagName !== 'BR',
      )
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

function positionBlockHandle(block: HTMLElement) {
  const blockRect = block.getBoundingClientRect()
  const lineHeight = Math.min(Math.max(blockRect.height, 24), 32)
  blockHandlePosition.value = {
    left: Math.max(8, blockRect.left - 30),
    top: Math.max(8, blockRect.top + Math.max(0, (lineHeight - 30) / 2)),
  }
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
  editorEl.value
    .querySelectorAll('.lb-block-selected')
    .forEach((el) => el.classList.remove('lb-block-selected'))
  if (block) {
    block.classList.remove('lb-block-hover')
    block.classList.add('lb-block-selected')
  }
}

function markBlockHovered(block: HTMLElement | null) {
  if (!editorEl.value) return
  editorEl.value
    .querySelectorAll('.lb-block-hover')
    .forEach((el) => {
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
  const target = event.target as Element | null

  if (selectedBlockMeta.value) {
    syncSelectedBlockFromDom()
    clearParagraphHover()
    return
  }

  if (target?.closest('.block-handle, .block-plus') || selectionMode.value === 'text') {
    cancelHoverClear()
    return
  }

  let block = findSelectableBlock(target)
  if (!block && typeof event.clientX === 'number') {
    // When hovering padding/gap pixels, resolve via hit-test under the pointer.
    const hit = document.elementFromPoint(event.clientX, event.clientY)
    if (hit instanceof Element) block = findSelectableBlock(hit)
  }
  if (block) {
    cancelHoverClear()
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
    return
  }

  const paragraph = findParagraphBlock(target)
  if (paragraph) {
    cancelHoverClear()
    // Non-special blocks get both the 6-dot handle and the insert-plus affordance.
    hoveredBlock.value = paragraph
    markBlockHovered(paragraph)
    positionBlockHandle(paragraph)
    hoveredParagraph.value = paragraph
    positionBlockPlus(paragraph)
    blockPlusVisible.value = true
    return
  }

  markBlockHovered(null)
  scheduleHoverClear()
}

function onEditorShellPointerLeave(event: PointerEvent) {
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
  if (
    selectionMode.value === 'code-block' ||
    selectionMode.value === 'table' ||
    selectionMode.value === 'paragraph'
  ) {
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
  ElMessage.success('已复制整个区块')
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
    ElMessage.success('已复制代码')
  })
}

function getRangeBoundaryElement(range: Range, edge: 'start' | 'end') {
  const container = edge === 'start' ? range.startContainer : range.endContainer
  const offset = edge === 'start' ? range.startOffset : range.endOffset
  let node: Node = container
  if (container.nodeType === Node.ELEMENT_NODE && container.childNodes.length > 0) {
    const childIndex = edge === 'end'
      ? Math.min(Math.max(offset - 1, 0), container.childNodes.length - 1)
      : Math.min(offset, container.childNodes.length - 1)
    node = container.childNodes[childIndex] || container
    while (node.childNodes.length > 0) {
      node = edge === 'end' ? node.lastChild! : node.firstChild!
    }
  }
  return node.nodeType === Node.ELEMENT_NODE ? node as Element : node.parentElement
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
      ElMessage.error('操作失败，请重新选择后重试')
    })
  } catch {
    hideSelectionToolbar()
    ElMessage.error('操作失败，请重新选择后重试')
  }
}

function toggleSelectionFormat(command: SelectionFormatCommand, range: Range | null) {
  if (!vditor || !range || !editorEl.value?.contains(range.commonAncestorContainer)) return
  if (!canFormatRange(range) || (command === 'quote' && getClosestAtRangeEdge(range, 'start', 'table'))) {
    ElMessage.warning('当前选区不支持此格式')
    return
  }

  const actionButton = editorEl.value.querySelector<HTMLElement>(`.vditor-toolbar [data-type="${command}"]`)
  if (!actionButton) {
    ElMessage.error('格式工具暂不可用')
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
  ElMessage.success('已复制')
}

async function cutSelectedText(text: string, range: Range | null) {
  if (!text) return
  await copyText(text)
  if (!range || !editorEl.value?.contains(range.commonAncestorContainer)) {
    ElMessage.success('已复制')
    return
  }
  range.deleteContents()
  if (vditor) {
    const nextValue = vditor.getValue()
    setEditorValue(nextValue)
    pendingContent = nextValue
    scheduleSave()
  }
  ElMessage.success('已剪切')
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
    ElMessage.warning('当前选区不支持链接')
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

function confirmLinkEditor() {
  const range = linkEditorRange
  const selected = linkEditorText.value
  const href = linkEditorUrl.value.trim()
  if (!range || !selected) {
    hideLinkEditor()
    return
  }
  if (!href || href === 'https://' || href === 'http://') {
    ElMessage.warning('请输入有效链接地址')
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
    ElMessage.warning('原选区已发生变化，请重新选择后重试')
  }
  hideLinkEditor()
  hideSelectionToolbar()
}

function onLinkEditorKeydown(event: KeyboardEvent) {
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

function getTableRows(table: HTMLTableElement) {
  return Array.from(table.querySelectorAll('tr')) as HTMLTableRowElement[]
}

function getMaxColumnCount(table: HTMLTableElement) {
  return Math.max(0, ...getTableRows(table).map((row) => row.cells.length))
}

function getCellIndex(cell: HTMLElement) {
  const row = cell.closest('tr') as HTMLTableRowElement | null
  if (!row) return -1
  return Array.from(row.cells).findIndex((item) => item === cell)
}

function createEmptyCell(referenceCell?: HTMLTableCellElement) {
  const cell = document.createElement(referenceCell?.tagName.toLowerCase() === 'th' ? 'th' : 'td')
  cell.appendChild(document.createElement('wbr'))
  return cell
}

function createEmptyTableRow(columnCount: number) {
  const row = document.createElement('tr')
  for (let i = 0; i < columnCount; i += 1) {
    row.appendChild(createEmptyCell())
  }
  return row
}

function insertTableRow(cell: HTMLElement, position: 'above' | 'below') {
  const row = cell.closest('tr') as HTMLTableRowElement | null
  const table = cell.closest('table') as HTMLTableElement | null
  if (!row || !table) return
  if (row.parentElement?.tagName === 'THEAD' && position === 'above') {
    ElMessage.warning('不能在表头上方插入数据行')
    return
  }
  const nextRow = createEmptyTableRow(getMaxColumnCount(table))
  if (row.parentElement?.tagName === 'THEAD') {
    const body = table.tBodies[0] ?? table.createTBody()
    body.insertBefore(nextRow, body.firstElementChild)
  } else {
    row.insertAdjacentElement(position === 'above' ? 'beforebegin' : 'afterend', nextRow)
  }
  syncTableMutation(nextRow.cells[Math.max(0, getCellIndex(cell))] || nextRow.cells[0])
}

function insertTableColumn(cell: HTMLElement, position: 'left' | 'right') {
  const table = cell.closest('table') as HTMLTableElement | null
  const columnIndex = getCellIndex(cell)
  if (!table || columnIndex < 0) return
  const insertIndex = position === 'left' ? columnIndex : columnIndex + 1
  getTableRows(table).forEach((row) => {
    const referenceCell = row.cells[Math.min(columnIndex, row.cells.length - 1)]
    const nextCell = createEmptyCell(referenceCell)
    row.insertBefore(nextCell, row.cells[insertIndex] ?? null)
  })
  syncTableMutation(table.rows[0]?.cells[insertIndex])
}

function deleteTableRow(cell: HTMLElement) {
  const row = cell.closest('tr') as HTMLTableRowElement | null
  const table = cell.closest('table') as HTMLTableElement | null
  if (!row || !table || getTableRows(table).length <= 1) return
  if (row.parentElement?.tagName === 'THEAD') {
    ElMessage.warning('表头行不能删除')
    return
  }
  const fallbackRow = row.nextElementSibling || row.previousElementSibling
  row.remove()
  syncTableMutation((fallbackRow as HTMLTableRowElement | null)?.cells[0])
}

function deleteTableColumn(cell: HTMLElement) {
  const table = cell.closest('table') as HTMLTableElement | null
  const columnIndex = getCellIndex(cell)
  if (!table || columnIndex < 0 || getMaxColumnCount(table) <= 1) return
  getTableRows(table).forEach((row) => row.cells[columnIndex]?.remove())
  syncTableMutation(table.rows[0]?.cells[Math.max(0, columnIndex - 1)] || table.rows[0]?.cells[0])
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
  const selectedContent = selectedText.slice(
    leadingWhitespace.length,
    selectedText.length - trailingWhitespace.length,
  )
  if (!selectedContent) return

  ElMessage.info('AI 处理中...')
  try {
    const result = await operateAiText(operation, selectedContent)
    if (result?.text) {
      const replaced = replaceRangeText(
        range,
        selectedText,
        `${leadingWhitespace}${result.text}${trailingWhitespace}`,
      )
      if (!replaced) {
        ElMessage.warning('原选区已发生变化，请重新选择后重试')
        return
      }
      ElMessage.success('AI 处理完成')
    }
  } catch {
    ElMessage.error('AI 处理失败')
  }
}

async function runAiSlashCommand(operation: string) {
  if (!vditor) return
  const source = vditor.getValue().trim()
  if (!source) {
    ElMessage.warning('笔记为空，无法执行 AI 操作')
    return
  }

  ElMessage.info('AI 处理中...')
  try {
    const result = await operateAiText(operation, source)
    if (result?.text) {
      vditor.insertValue(result.text)
      pendingContent = vditor.getValue()
      scheduleSave()
      ElMessage.success('AI 处理完成')
    }
  } catch {
    ElMessage.error('AI 处理失败')
  }
}

function scrollSelectedSlashIntoView() {
  const menu = slashMenuEl.value
  if (!menu) return
  const selected = menu.querySelector<HTMLElement>('.slash-command.selected')
  selected?.scrollIntoView({ block: 'nearest' })
}

function onEditorKeydown(event: KeyboardEvent) {
  if (!slashVisible.value) return
  if (event.key === 'Escape') {
    event.preventDefault()
    closeSlashMenu()
    return
  }
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault()
    const size = filteredSlashCommands.value.length
    if (!size) return
    selectedSlashIndex.value =
      event.key === 'ArrowDown'
        ? (selectedSlashIndex.value + 1) % size
        : (selectedSlashIndex.value - 1 + size) % size
    void nextTick(() => scrollSelectedSlashIntoView())
    return
  }
  if (event.key === 'Enter' && filteredSlashCommands.value[selectedSlashIndex.value]) {
    event.preventDefault()
    void applySlashCommand(filteredSlashCommands.value[selectedSlashIndex.value])
  }
}

function onEditorKeyup(event: KeyboardEvent) {
  if (slashVisible.value || event.key === '/' || event.key === 'Backspace' || event.key === 'Delete') {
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

function clampSlashMenuToViewport() {
  const menu = slashMenuEl.value
  if (!menu) return
  const rect = menu.getBoundingClientRect()
  const margin = 12
  let nextLeft = slashMenuPosition.value.left
  let nextTop = slashMenuPosition.value.top

  if (rect.right > window.innerWidth - margin) {
    nextLeft -= rect.right - window.innerWidth + margin
  }
  if (rect.left < margin) {
    nextLeft += margin - rect.left
  }
  if (rect.top < margin) {
    nextTop += margin - rect.top
  }

  nextLeft = Math.max(margin, nextLeft)
  nextTop = Math.max(margin, nextTop)
  if (nextLeft !== slashMenuPosition.value.left || nextTop !== slashMenuPosition.value.top) {
    slashMenuPosition.value = { left: nextLeft, top: nextTop }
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

function updateSlashFromSelection(): boolean {
  if (!editorEl.value || !detail.value) return false
  const selection = window.getSelection()
  const caretRange = selection?.rangeCount ? selection.getRangeAt(0) : null
  if (!selection || !caretRange || !selection.isCollapsed || !editorEl.value.contains(caretRange.startContainer)) {
    closeSlashMenu()
    return false
  }

  const contextElement = getRangeBoundaryElement(caretRange, 'start')
  // The IR editor root is itself a <pre>, so a generic `pre` check would
  // incorrectly classify every paragraph as code. Only exclude real Vditor
  // code blocks/inline code and table cells.
  if (contextElement?.closest('code, td, th, [data-type="code-block"]')) {
    closeSlashMenu()
    return false
  }

  const block = closestInEditor(contextElement, '[data-block="0"]')
  if (!block) {
    closeSlashMenu()
    return false
  }
  const prefixRange = document.createRange()
  prefixRange.selectNodeContents(block)
  prefixRange.setEnd(caretRange.startContainer, caretRange.startOffset)
  const blockPrefix = getRangeTextWithLineBreaks(prefixRange)
  const lineStart = blockPrefix.lastIndexOf('\n') + 1
  // Vditor keeps zero-width placeholders in otherwise empty paragraphs.
  // They are editor internals and must not make a visually empty line non-empty.
  const beforeCaret = blockPrefix.slice(lineStart).replace(/[\u200B\uFEFF]/g, '')
  const match = beforeCaret.match(/^(\s*)\/([^\s/]*)$/)
  if (!match) {
    closeSlashMenu()
    return false
  }


  const commandText = `/${match[2]}`
  const range = createTextSuffixRange(block, caretRange, commandText)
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

function positionSlashMenu(range: Range | null) {
  if (!editorEl.value) return
  const hostRect = editorEl.value.getBoundingClientRect()
  const rect = range?.getBoundingClientRect()
  const menuWidth = Math.min(SLASH_MENU_WIDTH, Math.max(window.innerWidth - 24, 220))
  const anchorLeft = rect && rect.left > 0 ? rect.left : hostRect.left
  const anchorTop = rect && rect.top > 0 ? rect.top : hostRect.top + 12
  const anchorBottom = rect && rect.bottom > 0 ? rect.bottom : hostRect.top + 12
  const maxLeft = Math.max(window.innerWidth - menuWidth - 12, 12)
  const gap = 8
  const spaceBelow = Math.max(0, window.innerHeight - anchorBottom - gap - 12)
  const spaceAbove = Math.max(0, anchorTop - gap - 12)
  const shouldOpenUp = spaceBelow < 220 && spaceAbove > spaceBelow
  const availableHeight = shouldOpenUp ? spaceAbove : spaceBelow
  const menuHeight = Math.max(96, Math.min(SLASH_MENU_MAX_HEIGHT, availableHeight))
  slashMenuMaxHeight.value = menuHeight
  slashMenuPosition.value = {
    left: Math.min(Math.max(anchorLeft, 12), maxLeft),
    top: shouldOpenUp
      ? Math.max(12, anchorTop - menuHeight - gap)
      : anchorBottom + gap,
  }
  scheduleSlashMenuClamp()
}

function buildFingerprint(noteTitle: string, contentMd: string, tags: TagResponse[]) {
  return JSON.stringify({
    title: noteTitle,
    contentMd,
    folderId: detail.value?.folderId ?? null,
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

function scheduleDraftSave() {
  if (!detail.value) return
  if (draftTimer) clearTimeout(draftTimer)
  draftTimer = setTimeout(() => {
    draftTimer = null
    scheduleDraftIdleWrite()
  }, DRAFT_SAVE_DELAY_MS)
}

function scheduleDraftIdleWrite() {
  if (draftIdleHandle != null && 'cancelIdleCallback' in window) {
    window.cancelIdleCallback(draftIdleHandle)
  }
  if ('requestIdleCallback' in window) {
    draftIdleHandle = window.requestIdleCallback(() => {
      draftIdleHandle = null
      persistCurrentDraft()
    }, { timeout: 1000 })
  } else {
    persistCurrentDraft()
  }
}

function persistCurrentDraft() {
  if (!detail.value || !hasPendingChanges()) return
  if (pendingContent.length > DRAFT_MAX_CONTENT_LENGTH) return
  const draft: NoteDraft = {
    noteId: detail.value.id,
    title: title.value,
    contentMd: pendingContent,
    updatedAt: new Date().toISOString(),
  }
  try {
    localStorage.setItem(draftKey(draft.noteId), JSON.stringify(draft))
    const index = readDraftIndex().filter((item) => item.noteId !== draft.noteId)
    index.unshift({ noteId: draft.noteId, updatedAt: draft.updatedAt })
    for (const expired of index.slice(DRAFT_MAX_COUNT)) {
      localStorage.removeItem(draftKey(expired.noteId))
    }
    localStorage.setItem(DRAFT_INDEX_KEY, JSON.stringify(index.slice(0, DRAFT_MAX_COUNT)))
  } catch {
    // The server save remains primary when browser storage is unavailable or full.
  }
}

function readDraftIndex(): Array<{ noteId: number; updatedAt: string }> {
  try {
    const value = JSON.parse(localStorage.getItem(DRAFT_INDEX_KEY) || '[]')
    return Array.isArray(value) ? value.filter((item) => Number.isFinite(item?.noteId)) : []
  } catch {
    return []
  }
}

function loadDraft(noteId: number): NoteDraft | null {
  try {
    const value = JSON.parse(localStorage.getItem(draftKey(noteId)) || 'null') as NoteDraft | null
    return value?.noteId === noteId ? value : null
  } catch {
    return null
  }
}

function clearDraft(noteId: number) {
  try {
    localStorage.removeItem(draftKey(noteId))
    const index = readDraftIndex().filter((item) => item.noteId !== noteId)
    localStorage.setItem(DRAFT_INDEX_KEY, JSON.stringify(index))
  } catch {
    // Draft cleanup failure must not turn a successful server save into an error.
  }
}

function draftKey(noteId: number) {
  return `${DRAFT_KEY_PREFIX}${noteId}`
}

async function offerDraftRestore(note: NoteDetail) {
  if (checkedDraftIds.has(note.id)) return
  checkedDraftIds.add(note.id)
  const draft = loadDraft(note.id)
  if (!draft) return
  if (draft.title === note.title && draft.contentMd === (note.contentMd || '')) {
    clearDraft(note.id)
    return
  }
  const restore = await confirmAction({
    title: '恢复本地草稿',
    message: '检测到这篇笔记存在尚未同步的本地内容，是否恢复并继续编辑？',
    confirmText: '恢复草稿',
    cancelText: '放弃草稿',
  })
  if (detail.value?.id !== note.id) return
  if (!restore) {
    clearDraft(note.id)
    return
  }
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
  ElMessage.info('已恢复本地草稿')
}

function handleBeforeUnload() {
  persistCurrentDraft()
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
  lastSavedFingerprint = note
    ? buildFingerprint(note.title, note.contentMd || '', note.tags || [])
    : ''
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
  if (inFlightSave) {
    queuedSave = true
    return inFlightSave
  }

  const nextTitle = title.value.trim()
  if (!nextTitle) {
    if (!options.silentValidation) {
      ElMessage.warning('标题不能为空')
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
    folderId: detail.value.folderId ?? null,
    parentId: detail.value.parentId ?? null,
    sortOrder: detail.value.sortOrder ?? 0,
    pinned: detail.value.pinned ?? false,
    tagIds: (detail.value.tags || []).map((tag) => tag.id),
  }

  saving.value = true
  saveStatus.value = 'saving'
  const payloadFingerprint = buildFingerprint(payload.title, payload.contentMd, detail.value.tags || [])
  inFlightSave = (async () => {
    try {
      const savedNote = await updateNote(noteId, payload)
      const savedContent = savedNote.contentMd ?? payload.contentMd
      const savedTags = savedNote.tags || detail.value?.tags || []
      const savedFingerprint = buildFingerprint(savedNote.title, savedContent, savedTags)
      const localChangedSinceRequest = currentFingerprint() !== payloadFingerprint
      const updatedAt = savedNote.updatedAt
      if (detail.value?.id === noteId) {
        detail.value = {
          ...detail.value,
          ...savedNote,
          title: localChangedSinceRequest ? title.value : savedNote.title,
          contentMd: localChangedSinceRequest ? pendingContent : savedContent,
          updatedAt,
        }
        lastSavedFingerprint = savedFingerprint
      }
      clearDraft(noteId)
      saveStatus.value = localChangedSinceRequest ? 'dirty' : 'saved'
      workspace.touchNoteSummary(noteId, savedNote.title, updatedAt, {
        contentMd: savedContent,
        folderId: savedNote.folderId,
        parentId: savedNote.parentId,
        sortOrder: savedNote.sortOrder,
        pinned: savedNote.pinned,
        tags: savedTags,
      })
      return true
    } catch {
      saveStatus.value = 'error'
      persistCurrentDraft()
      return false
    } finally {
      saving.value = false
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
    ElMessage.error('图片上传失败')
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



function coverKey(noteId: number) {
  return `${COVER_KEY_PREFIX}${noteId}`
}

function loadPageCover(noteId: number | null | undefined) {
  if (noteId == null) {
    pageCover.value = null
    return
  }
  try {
    pageCover.value = localStorage.getItem(coverKey(noteId))
  } catch {
    pageCover.value = null
  }
}

function setPageCover(value: string | null) {
  pageCover.value = value
  coverPickerOpen.value = false
  const noteId = detail.value?.id ?? activeNote.value?.id
  if (noteId == null) return
  try {
    if (value) localStorage.setItem(coverKey(noteId), value)
    else localStorage.removeItem(coverKey(noteId))
  } catch {
    /* ignore quota / private mode */
  }
}

function toggleCoverPicker() {
  coverPickerOpen.value = !coverPickerOpen.value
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
  blockPlusPosition.value = {
    left: Math.max(8, rect.left - 54),
    top: Math.max(8, rect.top + Math.max(0, (Math.min(rect.height, 28) - 24) / 2)),
  }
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
    hoveredBlock.value && getSelectableBlockType(hoveredBlock.value) === 'paragraph'
      ? hoveredBlock.value
      : null,
  ]
  const block = candidates.find((item): item is HTMLElement => Boolean(item && item.isConnected))
  if (!block) return
  openSlashAtParagraph(block)
}

function formatMetaTime(value?: string | null) {
  if (!value) return ''
  return value.replace('T', ' ').slice(5, 16)
}

function onDocumentPointerDown(event: PointerEvent) {
  const target = event.target as Element | null
  if (coverPickerOpen.value && !target?.closest('.page-cover, .cover-picker')) {
    coverPickerOpen.value = false
  }
  if (selectedBlockMeta.value) {
    const keepSelection =
      Boolean(target?.closest('.block-handle, .table-toolbar')) ||
      isEventOnSelectedBlock(target)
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
  if (!slashVisible.value) return
  if (target?.closest('.slash-menu')) return
  if (target && editorEl.value?.contains(target)) return
  closeSlashMenu()
}

watch(title, () => {
  if (syncingState) {
    return
  }
  scheduleSave()
})

watch(
  () => activeNote.value?.id,
  (id) => {
    loadPageCover(id)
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
  }
  if (tableToolbarVisible.value && activeTableCell.value) {
    const table = activeTableCell.value.closest('table')
    if (table instanceof HTMLElement && editorEl.value?.contains(table)) {
      positionTableToolbarForBlock(table)
    }
  }
  refreshSelectionToolbarPosition()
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
  window.addEventListener('resize', onEditorViewportChange)
  window.addEventListener('scroll', onEditorViewportChange, true)
})

onBeforeUnmount(() => {
  window.removeEventListener('pointerdown', onDocumentPointerDown)
  window.removeEventListener('beforeunload', handleBeforeUnload)
  window.removeEventListener('resize', onEditorViewportChange)
  window.removeEventListener('scroll', onEditorViewportChange, true)
  cancelHoverClear()
  cancelHandlePositionFrame()
  if (draftTimer) clearTimeout(draftTimer)
  if (draftIdleHandle != null && 'cancelIdleCallback' in window) {
    window.cancelIdleCallback(draftIdleHandle)
  }
  persistCurrentDraft()
  void flushPendingSave(false)
  destroyEditor()
})

defineExpose({ flushPendingSave, retrySave: () => flushPendingSave(true) })
</script>

<template>
  <section v-loading="noteLoading" class="editor-pane lb-scroll">
    <template v-if="detail">
      <article class="document-body">
        <div class="page-cover" :class="{ 'page-cover--empty': !pageCover }">
          <div
            v-if="pageCover"
            class="page-cover__banner"
            :style="{ background: pageCover }"
            aria-hidden="true"
          />
          <div class="page-cover__actions">
            <button
              type="button"
              class="page-cover__btn"
              :aria-expanded="coverPickerOpen"
              :aria-label="pageCover ? 'change cover' : 'add cover'"
              @click.stop="toggleCoverPicker"
            >{{ pageCover ? '更换封面' : '添加封面' }}</button>
            <button
              v-if="pageCover"
              type="button"
              class="page-cover__btn"
              aria-label="remove cover"
              @click.stop="setPageCover(null)"
            >移除</button>
            <div v-if="coverPickerOpen" ref="coverPickerEl" class="cover-picker" role="listbox" aria-label="cover colors">
              <div class="cover-picker__head">
                <span>封面颜色</span>
                <button type="button" class="cover-picker__clear" @click.stop="setPageCover(null)">清除</button>
              </div>
              <div class="cover-picker__grid">
                <button
                  v-for="preset in coverPresets"
                  :key="preset.id"
                  type="button"
                  class="cover-picker__swatch"
                  :class="{ 'cover-picker__swatch--active': pageCover === preset.value }"
                  :style="{ background: preset.value }"
                  role="option"
                  :aria-selected="pageCover === preset.value"
                  :aria-label="preset.label"
                  :title="preset.label"
                  @click.stop="setPageCover(preset.value)"
                />
              </div>
            </div>
          </div>
        </div>
        <header class="editor-head">
          <div class="title-row">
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
          </div>
          <div class="editor-meta" aria-label="页面信息">
            <span v-if="detail.updatedAt" class="editor-meta__time">更新于 {{ formatMetaTime(detail.updatedAt) }}</span>
            <span
              v-for="tag in (detail.tags || []).slice(0, 4)"
              :key="tag.id"
              class="editor-meta__tag"
            >{{ tag.name }}</span>
            <span v-if="(detail.tags || []).length > 4" class="editor-meta__more">+{{ detail.tags.length - 4 }}</span>
          </div>
        </header>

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
          >+</button>
        </Teleport>

        <div
          class="editor-shell"
          @pointermove="onEditorShellPointerMove"
          @pointerleave="onEditorShellPointerLeave"
        >
          <div ref="editorEl" class="vditor-host"></div>

          <Teleport to="body">
            <div v-if="slashVisible" ref="slashMenuEl" class="slash-menu lb-scroll" :style="slashMenuStyle">
              <div class="slash-menu__search">
                <el-icon><MagicStick /></el-icon>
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
                    <el-icon><component :is="command.icon" /></el-icon>
                  </span>
                  <span class="slash-command__body">
                    <strong>{{ command.label }}</strong>
                    <small>{{ command.hint }}</small>
                  </span>
                  <kbd v-if="command.shortcut">{{ command.shortcut }}</kbd>
                </button>
              </div>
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
                <el-icon><MagicStick /></el-icon>
                <span>改写</span>
              </button>
              <button
                type="button"
                class="selection-toolbar__action selection-toolbar__action--label"
                title="AI 总结"
                aria-label="AI 总结"
                @click="applySelectionAction((range) => aiOperate('summarize', selectedTextForToolbar, range))"
              >
                <el-icon><ChatDotRound /></el-icon>
                <span>总结</span>
              </button>
              <button
                type="button"
                class="selection-toolbar__action selection-toolbar__action--label"
                title="AI 翻译"
                aria-label="AI 翻译"
                @click="applySelectionAction((range) => aiOperate('translate', selectedTextForToolbar, range))"
              >
                <el-icon><Promotion /></el-icon>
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
                <el-icon><Memo /></el-icon>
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
                <el-icon><ChatLineRound /></el-icon>
              </button>
              <button
                type="button"
                class="selection-toolbar__action"
                title="链接"
                aria-label="链接"
                :disabled="isSelectionFormatDisabled('bold')"
                @click="applySelectionAction((range) => toggleSelectionLink(range))"
              >
                <el-icon><Link /></el-icon>
              </button>
              <span class="selection-toolbar__divider" />
              <button
                type="button"
                class="selection-toolbar__action selection-toolbar__action--label"
                title="复制"
                aria-label="复制"
                @click="applySelectionAction(() => copySelectedText(selectedTextForToolbar))"
              >
                <el-icon><CopyDocument /></el-icon>
                <span>复制</span>
              </button>
              <button
                type="button"
                class="selection-toolbar__action selection-toolbar__action--label"
                title="剪切"
                aria-label="剪切"
                @click="applySelectionAction((range) => cutSelectedText(selectedTextForToolbar, range))"
              >
                <el-icon><Scissor /></el-icon>
                <span>剪切</span>
              </button>
            </div>

            <div
              v-if="linkEditorVisible"
              ref="linkEditorEl"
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
                <button type="button" class="link-editor__btn link-editor__btn--primary" @click="confirmLinkEditor">确定</button>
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
                <el-icon><ArrowUp /></el-icon>
              </button>
              <button type="button" title="下方插入行" aria-label="下方插入行" @click="runTableAction((cell) => insertTableRow(cell, 'below'))">
                <el-icon><ArrowDown /></el-icon>
              </button>
              <span class="table-toolbar__divider" />
              <button type="button" title="左侧插入列" aria-label="左侧插入列" @click="runTableAction((cell) => insertTableColumn(cell, 'left'))">
                <el-icon><ArrowLeft /></el-icon>
              </button>
              <button type="button" title="右侧插入列" aria-label="右侧插入列" @click="runTableAction((cell) => insertTableColumn(cell, 'right'))">
                <el-icon><ArrowRight /></el-icon>
              </button>
              <span class="table-toolbar__divider" />
              <button
                type="button"
                class="danger"
                :title="activeTableRowIsHeader ? '表头行不能删除' : '删除行'"
                :disabled="activeTableRowIsHeader"
                @click="runTableAction(deleteTableRow)"
              >
                <el-icon><Delete /></el-icon>
              </button>
              <button type="button" class="danger" title="删除列" aria-label="删除列" @click="runTableAction(deleteTableColumn)">
                <el-icon><Delete /></el-icon>
              </button>
            </div>
          </Teleport>
        </div>
      </article>
    </template>

    <div v-else class="empty-state lb-empty-state">
      <span class="lb-empty-state__icon" aria-hidden="true"><el-icon><Document /></el-icon></span>
      <strong>开始记录</strong>
      <p>从左侧选择页面，或新建一篇笔记。</p>
      <button type="button" class="lb-empty-state__action" @click="createFirstPage">新建页面</button>
    </div>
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
  padding: 40px 48px 120px;
}


.page-cover {
  position: relative;
  margin: -4px 0 4px;
  min-height: 24px;
}

.page-cover--empty {
  min-height: 0;
  margin-bottom: 0;
}

.page-cover__banner {
  height: 112px;
  margin: 0 0 8px;
  border-radius: var(--lb-radius-lg);
  border: 1px solid var(--lb-border-soft);
}

.page-cover__actions {
  position: relative;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-height: 22px;
  margin-bottom: 2px;
  opacity: 0;
  transition: opacity var(--lb-motion-fast);
}

.page-cover:hover .page-cover__actions,
.page-cover:focus-within .page-cover__actions,
.page-cover--empty .page-cover__actions {
  opacity: 1;
}

.page-cover__btn {
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  padding: 3px 7px;
  color: var(--lb-text-faint);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}

.page-cover:hover .page-cover__btn,
.page-cover:focus-within .page-cover__btn,
.page-cover--empty .page-cover__btn {
  background: var(--lb-surface-hover);
  color: var(--lb-text-muted);
}

.page-cover__btn:hover,
.page-cover__btn:focus-visible {
  outline: 0;
  color: var(--lb-text-strong);
  background: var(--lb-surface-active);
}

.cover-picker {
  position: absolute;
  top: calc(100% + 6px);
  left: 0;
  z-index: 50;
  width: min(320px, 100%);
  padding: 8px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  box-shadow: var(--lb-shadow-popover);
}

.cover-picker__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.cover-picker__clear {
  border: 0;
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
}

.cover-picker__clear:hover {
  color: var(--lb-text-strong);
}

.cover-picker__grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}

.cover-picker__swatch {
  height: 40px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  cursor: pointer;
  padding: 0;
}

.cover-picker__swatch--active,
.cover-picker__swatch:hover,
.cover-picker__swatch:focus-visible {
  outline: 0;
  box-shadow: 0 0 0 2px var(--lb-accent-ring);
  border-color: var(--lb-accent);
}

.editor-head {
  padding-bottom: 8px;
}

.title-row {
  display: block;
}

.title-input {
  width: 100%;
  margin: 2px 0 0;
  border: none;
  outline: none;
  background: transparent;
  color: var(--lb-text-strong);
  font-size: 36px;
  font-weight: 650;
  line-height: 1.15;
  letter-spacing: -0.01em;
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
  outline: 0;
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
  outline: 0;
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
  font-size: 11px;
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
  font-size: 11px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.slash-command kbd {
  color: var(--lb-text-faint);
  font-size: 11px;
  font-family: inherit;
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
  color: rgba(247, 247, 242, 0.72);
  font-size: 12px;
  font-weight: 500;
}

.link-editor__input {
  width: 100%;
  height: 34px;
  border: 1px solid var(--lb-inverse-border);
  border-radius: var(--lb-radius-md);
  background: rgba(255, 255, 255, 0.08);
  padding: 0 10px;
  color: var(--lb-inverse-text);
  outline: 0;
}

.link-editor__input::placeholder {
  color: rgba(247, 247, 242, 0.42);
}

.link-editor__input:focus {
  border-color: color-mix(in srgb, var(--lb-accent) 55%, white);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--lb-accent) 28%, transparent);
}

.link-editor__preview {
  overflow: hidden;
  color: rgba(247, 247, 242, 0.62);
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
  outline: 0;
  background: var(--lb-inverse-hover);
}

.link-editor__btn--primary {
  background: color-mix(in srgb, var(--lb-accent) 78%, white);
  color: #fff;
}

.link-editor__btn--primary:hover,
.link-editor__btn--primary:focus-visible {
  background: color-mix(in srgb, var(--lb-accent) 88%, white);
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

.selection-toolbar__action--label .el-icon {
  font-size: 14px;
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
    transform: translateY(4px) scale(0.985);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

:deep(.vditor-toolbar) {
  display: none;
}

:deep(.vditor-ir) {
  background: transparent;
}

:deep(.vditor-reset) {
  color: var(--lb-text-strong);
  font-size: 16px;
  line-height: 1.65;
  padding: 0 !important;
}

:deep(.vditor-reset h1),
:deep(.vditor-reset h2),
:deep(.vditor-reset h3) {
  color: var(--lb-text-strong);
  line-height: 1.28;
  font-weight: 650;
}

:deep(.vditor-reset h1) {
  margin: 1.4em 0 0.35em;
  font-size: 30px;
}

:deep(.vditor-reset h2) {
  margin: 1.35em 0 0.3em;
  padding-bottom: 0;
  border-bottom: 0;
  font-size: 24px;
}

:deep(.vditor-reset h3) {
  margin: 1.2em 0 0.25em;
  font-size: 20px;
}

:deep(.vditor-reset p),
:deep(.vditor-reset ul),
:deep(.vditor-reset ol) {
  margin: 0.15em 0;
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

:deep(.vditor-ir__node[data-type="code-block"]),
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
:deep(.vditor-reset [data-block="0"].lb-block-hover),
:deep(.vditor-reset table.lb-block-hover),
:deep(.vditor-ir__node[data-type="code-block"].lb-block-hover),
:deep(.vditor-ir__node.lb-block-hover) {
  border-radius: 4px;
  background:
    linear-gradient(
      color-mix(in srgb, var(--lb-text) 4%, transparent),
      color-mix(in srgb, var(--lb-text) 4%, transparent)
    ),
    var(--lb-editor-bg, transparent);
  transition: background-color var(--lb-motion-fast);
}

:deep(.vditor-ir__node[data-type="code-block"].lb-block-hover) {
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
:deep(.vditor-reset [data-block="0"].lb-block-selected),
:deep(.vditor-reset table.lb-block-selected),
:deep(.vditor-ir__node[data-type="code-block"].lb-block-selected),
:deep(.vditor-ir__node.lb-block-selected) {
  position: relative;
  border-radius: 4px;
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
:deep(.vditor-ir__node[data-type="code-block"].lb-block-selected) {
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
  border-radius: 2px;
}

:deep(.vditor-ir__node[data-type="code-block"]) {
  padding-top: 28px;
}

:deep(.vditor-reset pre:not(.vditor-reset)) {
  padding: 28px 0 0;
}

:deep(.vditor-ir__node[data-type="code-block"]::before),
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

:deep(.vditor-ir__node[data-type="code-block"]::before) {
  content: "";
}

:deep(.vditor-reset pre:not(.vditor-reset)::before) {
  content: "代码";
}

:deep(.vditor-ir__node[data-type="code-block"] span[data-type="code-block-info"]) {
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

:deep(.vditor-ir__node[data-type="code-block"] > pre),
:deep(.vditor-ir__node[data-type="code-block"] pre:not(.vditor-reset)) {
  margin: 0;
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
  overflow: auto;
}

:deep(.vditor-ir__node[data-type="code-block"]:not(.vditor-ir__node--expand) .vditor-ir__marker--pre) {
  display: none;
}

:deep(.vditor-ir__node--expand[data-type="code-block"] .vditor-ir__preview) {
  display: none;
}

:deep(.vditor-ir__node[data-type="code-block"] > pre::before),
:deep(.vditor-ir__node[data-type="code-block"] > pre::after),
:deep(.vditor-ir__node[data-type="code-block"] pre:not(.vditor-reset)::before),
:deep(.vditor-ir__node[data-type="code-block"] pre:not(.vditor-reset)::after) {
  content: none;
  display: none;
}

:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-java)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-java)::before) {
  content: "Java";
}

:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-javascript)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-javascript)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-js)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-js)::before) {
  content: "JavaScript";
}

:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-typescript)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-typescript)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-ts)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-ts)::before) {
  content: "TypeScript";
}

:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-sql)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-sql)::before) {
  content: "SQL";
}

:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-bash)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-bash)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.language-shell)::before),
:deep(.vditor-reset pre:not(.vditor-reset):has(code.lang-shell)::before) {
  content: "Shell";
}

:deep(.vditor-ir__node[data-type="code-block"]::after),
:deep(.vditor-reset pre:not(.vditor-reset)::after) {
  content: "复制";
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

:deep(.vditor-ir__node[data-type="code-block"]:hover::after),
:deep(.vditor-ir__node[data-type="code-block"]:focus-within::after),
:deep(.vditor-reset pre:not(.vditor-reset):hover::after),
:deep(.vditor-reset pre:not(.vditor-reset):focus-within::after) {
  opacity: 1;
  color: var(--lb-text-strong);
  background: color-mix(in srgb, var(--lb-surface) 82%, transparent);
}

:deep(.vditor-ir__node[data-type="code-block"].lb-code-copied::after),
:deep(.vditor-reset pre:not(.vditor-reset).lb-code-copied::after) {
  content: "已复制";
  opacity: 1;
  color: var(--lb-green-text);
  background: color-mix(in srgb, var(--lb-green-bg) 88%, transparent);
}

:deep(.vditor-reset pre:not(.vditor-reset) code),
:deep(.vditor-ir__node[data-type="code-block"] code) {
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
}
</style>
