<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { ElMessage } from 'element-plus/es/components/message/index'
import {
  ArrowDown,
  ArrowLeft,
  ArrowRight,
  ArrowUp,
  ChatDotRound,
  CopyDocument,
  Delete,
  MagicStick,
  Memo,
  Picture,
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
const SLASH_MENU_WIDTH = 320
const SLASH_MENU_MAX_HEIGHT = 420
const SELECTION_TOOLBAR_WIDTH = 520
const SELECTION_TOOLBAR_DELAY_MS = 360

interface SlashCommand {
  key: string
  label: string
  hint: string
  group: string
  mark: string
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
type EditorSelectionMode = 'none' | 'text' | 'table' | 'code-block'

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
const saving = ref(false)
const saveStatus = ref<SaveStatus>('saved')
const slashVisible = ref(false)
const slashQuery = ref('')
const selectedSlashIndex = ref(0)
const slashMenuPosition = ref({ left: 0, top: 12 })
const slashMenuMaxHeight = ref(SLASH_MENU_MAX_HEIGHT)
const slashMenuEl = ref<HTMLElement>()
const selectionToolbarVisible = ref(false)
const selectionToolbarPosition = ref({ left: 0, top: 0 })
const selectedTextForToolbar = ref('')
const selectionFormats = ref(emptySelectionFormats())
const selectionCanFormat = ref(false)
const selectionInsideTable = ref(false)
const tableToolbarVisible = ref(false)
const tableToolbarPosition = ref({ left: 0, top: 0 })
const activeTableCell = ref<HTMLElement | null>(null)
const selectionMode = ref<EditorSelectionMode>('none')
const hoveredBlock = ref<HTMLElement | null>(null)
const selectedBlock = ref<HTMLElement | null>(null)
const blockHandlePosition = ref({ left: 0, top: 0 })
const imageInputEl = ref<HTMLInputElement>()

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

const slashCommands = computed<SlashCommand[]>(() => [
  {
    key: 'heading',
    label: '标题 2',
    hint: '中等大小的章节标题',
    group: '基础区块',
    mark: 'H2',
    shortcut: '##',
    markdown: '## 标题\n',
  },
  {
    key: 'heading-1',
    label: '标题 1',
    hint: '页面中的大标题',
    group: '基础区块',
    mark: 'H1',
    shortcut: '#',
    markdown: '# 标题\n',
  },
  {
    key: 'heading-3',
    label: '标题 3',
    hint: '更轻量的小标题',
    group: '基础区块',
    mark: 'H3',
    shortcut: '###',
    markdown: '### 标题\n',
  },
  {
    key: 'todo',
    label: '待办',
    hint: '插入待办清单',
    group: '列表',
    mark: '☐',
    shortcut: '[]',
    markdown: '- [ ] 待办事项\n',
  },
  {
    key: 'list',
    label: '项目符号列表',
    hint: '创建简单列表',
    group: '列表',
    mark: '•',
    shortcut: '-',
    markdown: '- 列表项\n',
  },
  {
    key: 'ordered-list',
    label: '有序列表',
    hint: '创建编号列表',
    group: '列表',
    mark: '1.',
    shortcut: '1.',
    markdown: '1. 列表项\n',
  },
  {
    key: 'quote',
    label: '引用',
    hint: '插入引用块',
    group: '基础区块',
    mark: '“',
    shortcut: '>',
    markdown: '> 引用内容\n',
  },
  {
    key: 'callout',
    label: '提示块',
    hint: '插入 callout 提示',
    group: '基础区块',
    mark: '!',
    markdown: '> [!NOTE]\n> 重点说明\n',
  },
  {
    key: 'code',
    label: '代码块',
    hint: '插入 fenced code block',
    group: '基础区块',
    mark: '</>',
    shortcut: '```',
    markdown: '```java\n\n```\n',
  },
  {
    key: 'table',
    label: '表格',
    hint: '插入可编辑 Markdown 表格',
    group: '媒体与数据',
    mark: '▦',
    markdown: '| 列 A | 列 B | 列 C | 列 D |\n| --- | --- | --- | --- |\n|  |  |  |  |\n|  |  |  |  |\n|  |  |  |  |\n|  |  |  |  |\n',
  },
  {
    key: 'divider',
    label: '分割线',
    hint: '插入水平分割线',
    group: '基础区块',
    mark: '—',
    shortcut: '---',
    markdown: '\n---\n',
  },
  {
    key: 'subpage',
    label: '子页面',
    hint: '在当前页面下新建子页面',
    group: '媒体与数据',
    mark: '↳',
    run: createSubPage,
  },
  {
    key: 'ai-summarize',
    label: 'AI 总结',
    hint: '总结当前笔记，结果插入光标处',
    group: 'AI',
    mark: 'AI',
    run: () => runAiSlashCommand('summarize'),
  },
  {
    key: 'ai-translate',
    label: 'AI 翻译',
    hint: '翻译当前笔记为英文',
    group: 'AI',
    mark: 'AI',
    run: () => runAiSlashCommand('translate'),
  },
  {
    key: 'ai-expand',
    label: 'AI 扩写',
    hint: '基于当前笔记扩展内容',
    group: 'AI',
    mark: 'AI',
    run: () => runAiSlashCommand('expand'),
  },
  {
    key: 'ai-continue',
    label: 'AI 续写',
    hint: '基于当前笔记续写',
    group: 'AI',
    mark: 'AI',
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

const tableToolbarStyle = computed(() => ({
  left: `${tableToolbarPosition.value.left}px`,
  top: `${tableToolbarPosition.value.top}px`,
}))
const activeTableRowIsHeader = computed(() => Boolean(activeTableCell.value?.closest('thead')))
const blockHandleStyle = computed(() => ({
  left: `${blockHandlePosition.value.left}px`,
  top: `${blockHandlePosition.value.top}px`,
}))
const activeBlock = computed(() => selectedBlock.value ?? hoveredBlock.value)
const blockHandleVisible = computed(() => Boolean(activeBlock.value) && selectionMode.value !== 'text')
const blockHandleLabel = computed(() =>
  getSelectableBlockType(activeBlock.value) === 'table' ? '选择整个表格区块' : '选择整个代码区块')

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
    placeholder: '输入 / 使用命令，或直接开始记录',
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
  document.removeEventListener('selectionchange', onSelectionChange)
  window.removeEventListener('keydown', onBlockSelectionKeydown, true)
  cancelSlashSelectionUpdate()
  editorEventsBound = false
  editorEventTarget = null
}

function destroyEditor() {
  unbindEditorEvents()
  hideSelectionToolbar()
  hideTableToolbar()
  clearBlockSelection()
  hoveredBlock.value = null
  vditor?.destroy()
  vditor = null
  editorReady = false
  editorSyncSeq += 1
  syncingEditor = false
  slashRange = null
  slashVisible.value = false
  cancelSlashMenuClamp()
}

function getSelectableBlockType(block: HTMLElement | null) {
  if (!block) return null
  return block.tagName === 'TABLE' ? 'table' : 'code-block'
}

function findSelectableBlock(target: Element | null) {
  const block = target?.closest(
    'table, .vditor-ir__node[data-type="code-block"], .vditor-reset pre:not(.vditor-reset)',
  )
  return block instanceof HTMLElement && editorEl.value?.contains(block) ? block : null
}

function positionBlockHandle(block: HTMLElement, shell: HTMLElement) {
  const blockRect = block.getBoundingClientRect()
  const shellRect = shell.getBoundingClientRect()
  blockHandlePosition.value = {
    left: Math.max(0, blockRect.left - shellRect.left - 28),
    top: Math.max(0, blockRect.top - shellRect.top + 4),
  }
}

function onEditorShellPointerMove(event: PointerEvent) {
  const target = event.target as Element | null
  if (target?.closest('.block-handle') || selectedBlock.value || selectionMode.value === 'text') return
  const block = findSelectableBlock(target)
  hoveredBlock.value = block
  if (block) positionBlockHandle(block, event.currentTarget as HTMLElement)
}

function onEditorShellPointerLeave() {
  if (!selectedBlock.value) hoveredBlock.value = null
}

function clearBlockSelection() {
  selectedBlock.value?.classList.remove('lb-block-selected')
  selectedBlock.value = null
  if (selectionMode.value === 'code-block') selectionMode.value = 'none'
}

function toggleBlockSelection() {
  const block = activeBlock.value
  if (!block) return
  if (selectedBlock.value === block) {
    clearBlockSelection()
    hideTableToolbar()
    return
  }

  hideSelectionToolbar()
  hideTableToolbar()
  clearBlockSelection()
  window.getSelection()?.removeAllRanges()
  selectedBlock.value = block
  hoveredBlock.value = block
  block.classList.add('lb-block-selected')

  if (getSelectableBlockType(block) === 'table') {
    const firstCell = block.querySelector<HTMLElement>('th, td')
    if (firstCell) showTableToolbar(firstCell)
    selectionMode.value = 'table'
  } else {
    selectionMode.value = 'code-block'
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
  const block = selectedBlock.value
  if (!block) return
  const markdown = getBlockMarkdown(block)
  if (!markdown) return
  await copyText(markdown)
  ElMessage.success('已复制整个区块')
}

function deleteSelectedBlock() {
  const block = selectedBlock.value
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
  if (!selectedBlock.value) return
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
  if (!target?.closest('.table-toolbar')) {
    hideTableToolbar()
  }
  const block = target?.closest('.vditor-ir__node[data-type="code-block"], .vditor-reset pre:not(.vditor-reset)')
  if (!(block instanceof HTMLElement)) return
  const rect = block.getBoundingClientRect()
  const inCopyZone = event.clientY - rect.top <= 30 && rect.right - event.clientX <= 64
  if (!inCopyZone) return
  const code = block.querySelector('code')?.textContent || block.textContent || ''
  if (!code.trim()) return
  void copyText(code).then(() => ElMessage.success('已复制代码'))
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
  selectionMode.value = 'text'
  textActionRange = range.cloneRange()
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
  if (selectionMode.value === 'text') selectionMode.value = 'none'
}

function scheduleSelectionToolbar() {
  clearSelectionToolbarTimer()
  selectionToolbarTimer = window.setTimeout(() => {
    selectionToolbarVisible.value = Boolean(selectedTextForToolbar.value)
    selectionToolbarTimer = null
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

function clampFloatingToolbar(rect: DOMRect) {
  const margin = 12
  const left = Math.min(
    Math.max(rect.left + rect.width / 2 - SELECTION_TOOLBAR_WIDTH / 2, margin),
    Math.max(window.innerWidth - SELECTION_TOOLBAR_WIDTH - margin, margin),
  )
  const top = rect.top > 68 ? rect.top - 46 : rect.bottom + 8
  return {
    left,
    top: Math.min(Math.max(top, margin), Math.max(window.innerHeight - 52, margin)),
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
  selectionMode.value = 'table'
  activeTableCell.value = cell
  const rect = table.getBoundingClientRect()
  tableToolbarVisible.value = true
  tableToolbarPosition.value = {
    left: Math.min(Math.max(rect.left, 12), Math.max(window.innerWidth - 520, 12)),
    top: Math.max(rect.top - 44, 12),
  }
}

function hideTableToolbar() {
  tableToolbarVisible.value = false
  activeTableCell.value = null
  if (selectionMode.value === 'table') selectionMode.value = 'none'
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

function openInsertMenu() {
  updateSlashFromSelection()
  slashRange = null
  slashQuery.value = ''
  slashVisible.value = true
  selectedSlashIndex.value = 0
  positionSlashMenu(null)
}

function chooseImage() {
  imageInputEl.value?.click()
}

async function uploadSelectedImage(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || !vditor) return
  try {
    const res = await uploadImage(file)
    vditor.insertValue(res.markdown || `![](${res.url})`)
    pendingContent = vditor.getValue()
    scheduleSave()
  } catch {
    ElMessage.error('图片上传失败')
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

async function createSubPage() {
  if (!detail.value) return
  await flushPendingSave(true)
  await workspace.createChildNote(detail.value.id)
}

function createFirstPage() {
  void workspace.createNote()
}

function onDocumentPointerDown(event: PointerEvent) {
  const target = event.target as Element | null
  if (!target?.closest('.block-handle, .table-toolbar')) {
    clearBlockSelection()
  }
  if (!target?.closest('.selection-toolbar') && !editorEl.value?.contains(target)) {
    hideSelectionToolbar()
  }
  if (!target?.closest('.table-toolbar') && !editorEl.value?.contains(target)) {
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

onMounted(() => {
  window.addEventListener('pointerdown', onDocumentPointerDown)
  window.addEventListener('beforeunload', handleBeforeUnload)
})

onBeforeUnmount(() => {
  window.removeEventListener('pointerdown', onDocumentPointerDown)
  window.removeEventListener('beforeunload', handleBeforeUnload)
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
        <header class="editor-head">
          <input
            v-model="title"
            class="title-input"
            name="note-title"
            aria-label="笔记标题"
            autocomplete="off"
            placeholder="未命名笔记"
            @blur="flushPendingSave(true)"
          />
        </header>

        <div
          class="editor-shell"
          @pointermove="onEditorShellPointerMove"
          @pointerleave="onEditorShellPointerLeave"
        >
          <button
            v-if="blockHandleVisible"
            type="button"
            class="block-handle"
            :class="{ 'block-handle--selected': Boolean(selectedBlock) }"
            :style="blockHandleStyle"
            :aria-label="blockHandleLabel"
            :aria-pressed="Boolean(selectedBlock)"
            @mousedown.prevent.stop
            @pointerdown.stop
            @click="toggleBlockSelection"
          >
            <span class="block-handle__dots" aria-hidden="true">
              <i v-for="dot in 6" :key="dot" />
            </span>
          </button>
          <div class="editor-tools" aria-label="编辑工具">
            <button type="button" @click="openInsertMenu">
              <el-icon><MagicStick /></el-icon>
              插入
            </button>
            <button type="button" @click="chooseImage">
              <el-icon><Picture /></el-icon>
              图片
            </button>
            <input ref="imageInputEl" type="file" accept="image/*" hidden @change="uploadSelectedImage" />
          </div>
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
                  <span class="slash-command__mark">{{ command.mark }}</span>
                  <span class="slash-command__body">
                    <strong>{{ command.label }}</strong>
                    <small>{{ command.hint }}</small>
                  </span>
                  <kbd v-if="command.shortcut">{{ command.shortcut }}</kbd>
                </button>
              </div>
              <button type="button" class="slash-close" @mousedown.prevent @click="closeSlashMenu">
                关闭菜单 <span>esc</span>
              </button>
            </div>

            <div
              v-if="selectionToolbarVisible"
              class="selection-toolbar"
              :style="selectionToolbarStyle"
              @mousedown.prevent
              @pointerdown.stop
            >
              <button type="button" title="AI 改写" @click="applySelectionAction((range) => aiOperate('rewrite', selectedTextForToolbar, range))">
                <el-icon><ChatDotRound /></el-icon>
                <span>AI 改写</span>
              </button>
              <span class="selection-toolbar__divider" />
              <button
                type="button"
                :title="selectionFormats.bold ? '取消加粗' : '加粗'"
                :class="{ active: selectionFormats.bold }"
                :aria-pressed="selectionFormats.bold"
                :disabled="isSelectionFormatDisabled('bold')"
                @click="applySelectionAction((range) => toggleSelectionFormat('bold', range))"
              >
                <strong>B</strong>
                <span>加粗</span>
              </button>
              <button
                type="button"
                :title="selectionFormats.italic ? '取消斜体' : '斜体'"
                :class="{ active: selectionFormats.italic }"
                :aria-pressed="selectionFormats.italic"
                :disabled="isSelectionFormatDisabled('italic')"
                @click="applySelectionAction((range) => toggleSelectionFormat('italic', range))"
              >
                <em>I</em>
                <span>斜体</span>
              </button>
              <button
                type="button"
                :title="selectionFormats.strike ? '取消删除线' : '删除线'"
                :class="{ active: selectionFormats.strike }"
                :aria-pressed="selectionFormats.strike"
                :disabled="isSelectionFormatDisabled('strike')"
                @click="applySelectionAction((range) => toggleSelectionFormat('strike', range))"
              >
                <span class="text-strike">S</span>
                <span>删除线</span>
              </button>
              <button
                type="button"
                :title="selectionFormats['inline-code'] ? '取消行内代码' : '行内代码'"
                :class="{ active: selectionFormats['inline-code'] }"
                :aria-pressed="selectionFormats['inline-code']"
                :disabled="isSelectionFormatDisabled('inline-code')"
                @click="applySelectionAction((range) => toggleSelectionFormat('inline-code', range))"
              >
                <el-icon><Memo /></el-icon>
                <span>代码</span>
              </button>
              <button
                type="button"
                :title="selectionFormats.quote ? '取消引用' : '引用'"
                :class="{ active: selectionFormats.quote }"
                :aria-pressed="selectionFormats.quote"
                :disabled="isSelectionFormatDisabled('quote')"
                @click="applySelectionAction((range) => toggleSelectionFormat('quote', range))"
              >
                <el-icon><ArrowRight /></el-icon>
                <span>引用</span>
              </button>
              <span class="selection-toolbar__divider" />
              <button type="button" title="复制" @click="applySelectionAction(() => copySelectedText(selectedTextForToolbar))">
                <el-icon><CopyDocument /></el-icon>
                <span>复制</span>
              </button>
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
                <span>上方行</span>
              </button>
              <button type="button" title="下方插入行" @click="runTableAction((cell) => insertTableRow(cell, 'below'))">
                <el-icon><ArrowDown /></el-icon>
                <span>下方行</span>
              </button>
              <span class="table-toolbar__divider" />
              <button type="button" title="左侧插入列" @click="runTableAction((cell) => insertTableColumn(cell, 'left'))">
                <el-icon><ArrowLeft /></el-icon>
                <span>左侧列</span>
              </button>
              <button type="button" title="右侧插入列" @click="runTableAction((cell) => insertTableColumn(cell, 'right'))">
                <el-icon><ArrowRight /></el-icon>
                <span>右侧列</span>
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
                <span>删行</span>
              </button>
              <button type="button" class="danger" title="删除列" @click="runTableAction(deleteTableColumn)">
                <el-icon><Delete /></el-icon>
                <span>删列</span>
              </button>
            </div>
          </Teleport>
        </div>
      </article>
    </template>

    <div v-else class="empty-state">
      <el-icon class="empty-state__icon"><MagicStick /></el-icon>
      <h2>开始记录你的知识</h2>
      <p>从左侧选择页面，或创建一篇新的笔记。</p>
      <button type="button" @click="createFirstPage">新建页面</button>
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
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  color: var(--lb-text-muted);
  text-align: center;
}

.empty-state__icon {
  color: var(--lb-accent-strong);
  font-size: 24px;
}

.empty-state h2 {
  margin: 14px 0 0;
  color: var(--lb-text-strong);
  font-family: Georgia, 'Songti SC', serif;
  font-size: 22px;
}

.empty-state p {
  margin: 7px 0 18px;
  font-size: 13px;
}

.empty-state button {
  min-height: 38px;
  border: 0;
  border-radius: 8px;
  background: var(--lb-text-strong);
  padding: 0 14px;
  color: #fff;
  cursor: pointer;
}

.document-body {
  width: min(760px, 100%);
  margin: 0 auto;
  padding: 52px 32px 120px;
}

.editor-head {
  padding-bottom: 14px;
}

.title-input {
  width: 100%;
  border: none;
  outline: none;
  background: transparent;
  color: var(--lb-text-strong);
  font-size: 36px;
  font-weight: 650;
  line-height: 1.12;
  letter-spacing: 0;
  box-shadow: inset 0 -1px 0 transparent;
  transition: box-shadow var(--lb-motion-fast);
}

.title-input::placeholder {
  color: var(--lb-text-faint);
}

.title-input:focus-visible {
  outline: 0;
  box-shadow: inset 0 -1px 0 var(--lb-border-strong);
}

.editor-tools {
  position: absolute;
  top: -4px;
  right: 0;
  z-index: 12;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  min-height: 30px;
  margin: 0;
  opacity: 0;
  transform: translateY(-3px);
  pointer-events: none;
  transition:
    opacity var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.editor-shell:hover .editor-tools,
.editor-shell:focus-within .editor-tools {
  opacity: 1;
  transform: translateY(0);
}

.editor-tools button {
  min-height: 28px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0 9px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: color-mix(in srgb, var(--lb-surface) 92%, transparent);
  color: var(--lb-text-muted);
  font-size: 12px;
  pointer-events: auto;
  cursor: pointer;
}

.editor-tools button:hover {
  border-color: var(--lb-border);
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.editor-shell {
  position: relative;
  min-height: 520px;
  contain: layout;
}

.block-handle {
  position: absolute;
  z-index: 14;
  width: 24px;
  height: 30px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-faint);
  cursor: pointer;
  opacity: 0.66;
  transition:
    opacity var(--lb-motion-fast),
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast),
    transform var(--lb-motion-fast);
  animation: block-handle-in var(--lb-motion-fast);
}

.block-handle:hover,
.block-handle:focus-visible,
.block-handle--selected {
  outline: 0;
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
  opacity: 1;
}

.block-handle:active {
  transform: scale(0.94);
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

@keyframes block-handle-in {
  from {
    opacity: 0;
    transform: translateX(3px);
  }
}

.vditor-host {
  min-height: 520px;
  height: calc(100vh - 390px);
  contain: layout;
}

.slash-menu {
  position: fixed;
  z-index: var(--lb-z-popover);
  width: min(360px, calc(100vw - 24px));
  max-height: min(420px, calc(100vh - 24px));
  overflow-y: auto;
  padding: 8px 8px 0;
  border: 1px solid var(--lb-border);
  border-radius: 12px;
  background: var(--lb-surface);
  box-shadow: var(--lb-shadow-popover);
  animation: slash-in var(--lb-motion-fast);
  contain: layout;
  will-change: opacity, transform;
}

.slash-menu::after {
  content: "";
  position: sticky;
  left: 0;
  right: 0;
  bottom: 0;
  height: 18px;
  display: block;
  margin: 0 -8px;
  pointer-events: none;
  background: linear-gradient(to bottom, rgba(255, 255, 255, 0), rgba(255, 255, 255, 0.96));
}

.slash-menu__search {
  display: flex;
  align-items: center;
  gap: 6px;
  min-height: 36px;
  margin-bottom: 4px;
  padding: 0 8px;
  border: 1px solid var(--lb-border);
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.8);
  color: var(--lb-text-muted);
  font-size: 12px;
}

.slash-group + .slash-group {
  margin-top: 8px;
}

.slash-group__title {
  padding: 7px 8px 4px;
  color: var(--lb-text-faint);
  font-size: 12px;
  font-weight: 600;
}

.slash-command {
  width: 100%;
  min-height: 46px;
  display: grid;
  grid-template-columns: 34px minmax(0, 1fr) auto;
  align-items: center;
  gap: 9px;
  padding: 6px 8px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text);
  text-align: left;
  cursor: pointer;
}

.slash-command:hover {
  background: var(--lb-surface-hover);
}

.slash-command.selected {
  background: var(--lb-surface-active);
}

.slash-command__mark {
  width: 30px;
  height: 30px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 1px solid var(--lb-border);
  border-radius: 8px;
  background: #fbfbfa;
  color: var(--lb-text-strong);
  font-size: 13px;
  font-weight: 700;
}

.slash-command__body {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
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

.slash-command kbd,
.slash-close span {
  color: var(--lb-text-faint);
  font-size: 12px;
  font-family: inherit;
}

.slash-close {
  position: sticky;
  bottom: 0;
  z-index: 1;
  width: calc(100% + 16px);
  min-height: 38px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 8px -8px 0;
  padding: 0 14px;
  border: 0;
  border-top: 1px solid var(--lb-border);
  background: rgba(255, 255, 255, 0.96);
  color: var(--lb-text-muted);
  font-size: 13px;
  text-align: left;
  cursor: pointer;
}

.slash-close:hover {
  color: var(--lb-text-strong);
}

.selection-toolbar {
  position: fixed;
  z-index: var(--lb-z-popover);
  width: 520px;
  height: 38px;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px;
  border: 1px solid rgba(15, 23, 42, 0.1);
  border-radius: 8px;
  background: #2f2f2c;
  color: #f7f7f2;
  box-shadow: 0 14px 34px rgba(15, 15, 15, 0.22);
  animation: slash-in var(--lb-motion-fast);
}

.selection-toolbar button {
  min-width: 0;
  height: 30px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: inherit;
  padding: 0 9px;
  font-size: 13px;
  font-weight: 650;
  cursor: pointer;
  white-space: nowrap;
}

.selection-toolbar button:hover:not(:disabled),
.selection-toolbar button.active {
  background: rgba(255, 255, 255, 0.12);
}

.selection-toolbar button.active {
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.12);
}

.selection-toolbar button:disabled {
  opacity: 0.38;
  cursor: not-allowed;
}

.selection-toolbar__divider {
  width: 1px;
  height: 20px;
  background: rgba(255, 255, 255, 0.16);
}

.table-toolbar {
  position: fixed;
  z-index: var(--lb-z-popover);
  min-width: 520px;
  height: 38px;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px;
  border: 1px solid rgba(15, 23, 42, 0.1);
  border-radius: 8px;
  background: var(--lb-surface);
  color: var(--lb-text);
  box-shadow: var(--lb-shadow-popover);
  animation: slash-in var(--lb-motion-fast);
}

.table-toolbar button {
  height: 30px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--lb-text-muted);
  padding: 0 9px;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
}

.table-toolbar button:hover:not(:disabled) {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.table-toolbar button.danger:hover:not(:disabled) {
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
}

.table-toolbar button:disabled {
  opacity: 0.38;
  cursor: not-allowed;
}

.table-toolbar__divider {
  width: 1px;
  height: 20px;
  background: var(--lb-border);
}

.text-strike {
  text-decoration: line-through;
}

.empty-state {
  display: flex;
  flex: 1;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 24px;
  color: var(--lb-text-muted);
  text-align: center;
}

.empty-state h2 {
  margin: 0 0 8px;
  color: var(--lb-text-strong);
  font-size: 20px;
}

:deep(.vditor) {
  height: 100% !important;
  border: none;
  background: transparent;
}

@keyframes slash-in {
  from {
    opacity: 0;
    transform: translateY(6px) scale(0.98);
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
  line-height: 1.75;
}

:deep(.vditor-reset h1),
:deep(.vditor-reset h2),
:deep(.vditor-reset h3) {
  color: var(--lb-text-strong);
  line-height: 1.28;
}

:deep(.vditor-reset h2) {
  margin: 30px 0 10px;
  padding-bottom: 0;
  border-bottom: 0;
  font-size: 24px;
}

:deep(.vditor-reset blockquote) {
  margin: 18px 0;
  padding: 8px 14px;
  border-left: 3px solid rgba(15, 23, 42, 0.16);
  border-radius: 0 var(--lb-radius-sm) var(--lb-radius-sm) 0;
  background: #fbfbfa;
  color: var(--lb-text-muted);
}

:deep(.vditor-reset table) {
  width: max-content;
  min-width: min(680px, 100%);
  max-width: 100%;
  position: relative;
  margin: 18px 0;
  border: 1px solid rgba(15, 23, 42, 0.08);
  border-radius: 4px;
  border-collapse: separate;
  border-spacing: 0;
  display: table;
  overflow: auto;
}

:deep(.vditor-reset th),
:deep(.vditor-reset td) {
  border: 0;
  border-right: 1px solid rgba(15, 23, 42, 0.06);
  border-bottom: 1px solid rgba(15, 23, 42, 0.06);
  height: 38px;
  min-width: 78px;
  padding: 6px 10px;
  vertical-align: middle;
  white-space: normal;
  transition: background-color 0.12s ease;
}

:deep(.vditor-reset th:hover),
:deep(.vditor-reset td:hover),
:deep(.vditor-reset th:focus),
:deep(.vditor-reset td:focus) {
  background: #f7f7f5;
}

:deep(.vditor-reset table:focus-within) {
  box-shadow: 0 0 0 2px rgba(47, 111, 237, 0.12);
}

:deep(.vditor-reset th:last-child),
:deep(.vditor-reset td:last-child) {
  border-right: 0;
}

:deep(.vditor-reset tr:last-child td) {
  border-bottom: 0;
}

:deep(.vditor-reset th) {
  background: #f7f7f5;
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
  margin: 18px 0;
  border: 0;
  border-radius: 6px;
  background: #f7f7f5;
  overflow: hidden;
}

:deep(.vditor-reset table.lb-block-selected),
:deep(.vditor-ir__node[data-type="code-block"].lb-block-selected),
:deep(.vditor-reset pre:not(.vditor-reset).lb-block-selected) {
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--lb-accent) 24%, transparent);
}

:deep(.vditor-ir__node[data-type="code-block"]) {
  padding-top: 30px;
}

:deep(.vditor-reset pre:not(.vditor-reset)) {
  padding: 30px 0 0;
}

:deep(.vditor-ir__node[data-type="code-block"]::before),
:deep(.vditor-reset pre:not(.vditor-reset)::before) {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 30px;
  display: flex;
  align-items: center;
  padding: 0 12px;
  border-bottom: 1px solid rgba(15, 23, 42, 0.045);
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
  height: 30px !important;
  display: inline-flex !important;
  align-items: center;
  overflow: visible !important;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 30px;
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
  height: 30px;
  display: flex;
  align-items: center;
  padding: 0 12px;
  color: var(--lb-text-muted);
  font-size: 12px;
  cursor: pointer;
  opacity: 0;
  transition: opacity var(--lb-motion-fast);
}

:deep(.vditor-ir__node[data-type="code-block"]:hover::after),
:deep(.vditor-ir__node[data-type="code-block"]:focus-within::after),
:deep(.vditor-reset pre:not(.vditor-reset):hover::after),
:deep(.vditor-reset pre:not(.vditor-reset):focus-within::after) {
  opacity: 1;
}

:deep(.vditor-reset pre:not(.vditor-reset) code),
:deep(.vditor-ir__node[data-type="code-block"] code) {
  display: block;
  padding: 12px 14px 14px;
  background: transparent;
  font-size: 13px;
  line-height: 1.65;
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
    padding: 40px 20px 104px;
  }

  .title-input {
    font-size: 32px;
  }
}
</style>




