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
import type { NoteDetail, TagResponse } from '@/types/api'

const AUTO_SAVE_DELAY_MS = 1200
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

const editorEl = ref<HTMLElement>()
const detail = ref<NoteDetail | null>(null)
const title = ref('')
const saving = ref(false)
const slashVisible = ref(false)
const slashQuery = ref('')
const selectedSlashIndex = ref(0)
const slashMenuPosition = ref({ left: 0, top: 12 })
const slashMenuEl = ref<HTMLElement>()
const selectionToolbarVisible = ref(false)
const selectionToolbarPosition = ref({ left: 0, top: 0 })
const selectedTextForToolbar = ref('')
const tableToolbarVisible = ref(false)
const tableToolbarPosition = ref({ left: 0, top: 0 })
const activeTableCell = ref<HTMLElement | null>(null)
const imageInputEl = ref<HTMLInputElement>()

let vditor: Vditor | null = null
let editorReady = false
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
let textActionRange: Range | null = null
let selectionToolbarTimer: number | null = null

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
}))

const selectionToolbarStyle = computed(() => ({
  left: `${selectionToolbarPosition.value.left}px`,
  top: `${selectionToolbarPosition.value.top}px`,
}))

const tableToolbarStyle = computed(() => ({
  left: `${tableToolbarPosition.value.left}px`,
  top: `${tableToolbarPosition.value.top}px`,
}))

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
      updateSlashStateFromValue(value)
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

function updateSlashStateFromValue(value: string) {
  if (slashRange && slashVisible.value) {
    return
  }
  const match = value.match(/(?:^|\n)\/([^\n/]*)$/)
  slashVisible.value = Boolean(match)
  slashQuery.value = match?.[1] ?? ''
  slashRange = null
  if (match) {
    scheduleSlashSelectionUpdate()
  }
}

function bindEditorEvents() {
  if (!editorEl.value || editorEventsBound) return
  editorEventTarget = editorEl.value
  editorEventTarget.addEventListener('keydown', onEditorKeydown)
  editorEventTarget.addEventListener('keyup', onEditorKeyup)
  editorEventTarget.addEventListener('mouseup', scheduleSlashSelectionUpdate)
  editorEventTarget.addEventListener('click', onEditorClick)
  document.addEventListener('selectionchange', onSelectionChange)
  editorEventsBound = true
}

function unbindEditorEvents() {
  if (!editorEventTarget || !editorEventsBound) return
  editorEventTarget.removeEventListener('keydown', onEditorKeydown)
  editorEventTarget.removeEventListener('keyup', onEditorKeyup)
  editorEventTarget.removeEventListener('mouseup', scheduleSlashSelectionUpdate)
  editorEventTarget.removeEventListener('click', onEditorClick)
  document.removeEventListener('selectionchange', onSelectionChange)
  cancelSlashSelectionUpdate()
  editorEventsBound = false
  editorEventTarget = null
}

function destroyEditor() {
  unbindEditorEvents()
  vditor?.destroy()
  vditor = null
  editorReady = false
  editorSyncSeq += 1
  syncingEditor = false
  slashRange = null
  slashVisible.value = false
  cancelSlashMenuClamp()
}

function onEditorClick(event: MouseEvent) {
  const target = event.target as Element | null
  const tableCell = target?.closest('td, th')
  if (tableCell instanceof HTMLElement && editorEl.value?.contains(tableCell)) {
    showTableToolbar(tableCell)
  } else if (!target?.closest('.table-toolbar')) {
    hideTableToolbar()
  }
  const block = target?.closest('.vditor-ir__node[data-type="code-block"], .vditor-reset pre:not(.vditor-reset)')
  if (!(block instanceof HTMLElement)) return
  const rect = block.getBoundingClientRect()
  const inCopyZone = event.clientY - rect.top <= 36 && rect.right - event.clientX <= 64
  if (!inCopyZone) return
  const code = block.querySelector('code')?.textContent || block.textContent || ''
  if (!code.trim()) return
  void copyText(code).then(() => ElMessage.success('已复制代码'))
}

function onSelectionChange() {
  if (!editorEl.value) return
  const selection = window.getSelection()
  const range = selection?.rangeCount ? selection.getRangeAt(0) : null
  if (!selection || !range || selection.isCollapsed || !editorEl.value.contains(range.commonAncestorContainer)) {
    hideSelectionToolbar()
    return
  }
  const selectedText = selection.toString().trim()
  if (!selectedText) {
    hideSelectionToolbar()
    return
  }
  const rect = getRangeRect(range)
  if (!rect) {
    hideSelectionToolbar()
    return
  }
  textActionRange = range.cloneRange()
  selectedTextForToolbar.value = selectedText
  selectionToolbarPosition.value = clampFloatingToolbar(rect)
  scheduleSelectionToolbar()
}

function hideSelectionToolbar() {
  clearSelectionToolbarTimer()
  selectionToolbarVisible.value = false
  selectedTextForToolbar.value = ''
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

function applySelectionAction(action: () => void | Promise<void>) {
  const selection = window.getSelection()
  if (textActionRange) {
    selection?.removeAllRanges()
    selection?.addRange(textActionRange)
  }
  void Promise.resolve(action()).finally(() => {
    hideSelectionToolbar()
  })
}

function showTableToolbar(cell: HTMLElement) {
  const table = cell.closest('table') as HTMLTableElement | null
  if (!table) return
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

function replaceSelectionWithMarkdown(selectedText: string, markdown: string) {
  if (!vditor || !selectedText) return
  if (textActionRange && editorEl.value?.contains(textActionRange.commonAncestorContainer)) {
    const selection = window.getSelection()
    textActionRange.deleteContents()
    const node = document.createTextNode(markdown)
    textActionRange.insertNode(node)
    textActionRange.setStartAfter(node)
    textActionRange.collapse(true)
    selection?.removeAllRanges()
    selection?.addRange(textActionRange)
    const nextValue = vditor.getValue()
    setEditorValue(nextValue)
    pendingContent = nextValue
    textActionRange = null
    scheduleSave()
    return
  }
  const value = vditor.getValue()
  const idx = value.indexOf(selectedText)
  if (idx === -1) {
    vditor.insertMD(markdown)
    pendingContent = vditor.getValue()
    scheduleSave()
    return
  }
  const nextValue = value.slice(0, idx) + markdown + value.slice(idx + selectedText.length)
  setEditorValue(nextValue)
  pendingContent = nextValue
  scheduleSave()
}

function quoteMarkdown(text: string) {
  return text
    .split('\n')
    .map((line) => `> ${line}`)
    .join('\n')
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
  pendingContent = vditor.getValue()
  scheduleSave()
}

async function aiOperate(operation: string, selectedText: string) {
  if (!vditor || !selectedText) return

  ElMessage.info('AI 处理中...')
  try {
    const result = await operateAiText(operation, selectedText)
    if (result?.text) {
      const value = vditor.getValue()
      const idx = value.indexOf(selectedText)
      if (idx !== -1) {
        const newValue = value.substring(0, idx) + result.text + value.substring(idx + selectedText.length)
        vditor.setValue(newValue)
        pendingContent = newValue
        scheduleSave()
      } else {
        vditor.insertValue(result.text)
        pendingContent = vditor.getValue()
        scheduleSave()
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
    slashVisible.value = false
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
  if (rect.bottom > window.innerHeight - margin) {
    nextTop -= rect.bottom - window.innerHeight + margin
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

function updateSlashFromSelection(): boolean {
  if (!editorEl.value || !detail.value) return false
  const selection = window.getSelection()
  const node = selection?.anchorNode
  if (!selection || !node || !selection.isCollapsed || !editorEl.value.contains(node)) {
    return false
  }
  if (node.nodeType !== Node.TEXT_NODE) {
    return false
  }

  const text = node.textContent || ''
  const offset = selection.anchorOffset
  const lineStart = text.lastIndexOf('\n', Math.max(0, offset - 1)) + 1
  const beforeCaret = text.slice(lineStart, offset)
  const match = beforeCaret.match(/\/([^\s/]*)$/)
  if (!match) {
    slashRange = null
    slashVisible.value = false
    slashQuery.value = ''
    return false
  }

  const range = document.createRange()
  range.setStart(node, offset - match[0].length)
  range.setEnd(node, offset)
  slashRange = range
  slashQuery.value = match[1] || ''
  slashVisible.value = true
  positionSlashMenu(range)
  return true
}

function positionSlashMenu(range: Range | null) {
  if (!editorEl.value) return
  const hostRect = editorEl.value.getBoundingClientRect()
  const rect = range?.getBoundingClientRect()
  const menuWidth = Math.min(SLASH_MENU_WIDTH, Math.max(window.innerWidth - 24, 220))
  const menuHeight = Math.min(SLASH_MENU_MAX_HEIGHT, Math.max(window.innerHeight - 24, 220))
  const anchorLeft = rect && rect.left > 0 ? rect.left : hostRect.left
  const anchorTop = rect && rect.top > 0 ? rect.top : hostRect.top + 12
  const anchorBottom = rect && rect.bottom > 0 ? rect.bottom : hostRect.top + 12
  const maxLeft = Math.max(window.innerWidth - menuWidth - 12, 12)
  const bottomTop = anchorBottom + 8
  const topTop = anchorTop - menuHeight - 8
  const shouldOpenUp = bottomTop + menuHeight > window.innerHeight - 12 && topTop >= 12
  slashMenuPosition.value = {
    left: Math.min(Math.max(anchorLeft, 12), maxLeft),
    top: shouldOpenUp
      ? topTop
      : Math.min(Math.max(bottomTop, 12), Math.max(window.innerHeight - menuHeight - 12, 12)),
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
      return false
    } finally {
      saving.value = false
      inFlightSave = null
      if (queuedSave) {
        queuedSave = false
        if (hasPendingChanges()) {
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
    updateSlashStateFromValue(pendingContent)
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
    return
  }
  const current = vditor.getValue()
  const cleaned = current.replace(/(^|\n)\/[^\n/]*$/, '$1')
  if (cleaned !== current) {
    setEditorValue(cleaned)
    pendingContent = cleaned
  }
  slashVisible.value = false
}

async function createSubPage() {
  if (!detail.value) return
  await flushPendingSave(true)
  await workspace.createChildNote(detail.value.id)
}

function onDocumentPointerDown(event: PointerEvent) {
  const target = event.target as Element | null
  if (!target?.closest('.selection-toolbar') && !editorEl.value?.contains(target)) {
    hideSelectionToolbar()
  }
  if (!target?.closest('.table-toolbar') && !editorEl.value?.contains(target)) {
    hideTableToolbar()
  }
  if (!slashVisible.value) return
  if (target?.closest('.slash-menu')) return
  if (target && editorEl.value?.contains(target)) return
  slashVisible.value = false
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
    void nextTick(() => initEditor())
  },
  { immediate: true },
)

onMounted(() => {
  window.addEventListener('pointerdown', onDocumentPointerDown)
})

onBeforeUnmount(() => {
  window.removeEventListener('pointerdown', onDocumentPointerDown)
  void flushPendingSave(false)
  destroyEditor()
})

defineExpose({ flushPendingSave })
</script>

<template>
  <section v-loading="noteLoading" class="editor-pane">
    <template v-if="detail">
      <article class="document-body">
        <header class="editor-head">
          <input
            v-model="title"
            class="title-input"
            placeholder="未命名笔记"
            @blur="flushPendingSave(true)"
          />
        </header>

        <div class="editor-shell">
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
              <button type="button" class="slash-close" @mousedown.prevent @click="slashVisible = false">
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
              <button type="button" title="AI 改写" @click="applySelectionAction(() => aiOperate('rewrite', selectedTextForToolbar))">
                <el-icon><ChatDotRound /></el-icon>
                <span>AI 改写</span>
              </button>
              <span class="selection-toolbar__divider" />
              <button type="button" title="加粗" @click="applySelectionAction(() => replaceSelectionWithMarkdown(selectedTextForToolbar, `**${selectedTextForToolbar}**`))">
                <strong>B</strong>
                <span>加粗</span>
              </button>
              <button type="button" title="斜体" @click="applySelectionAction(() => replaceSelectionWithMarkdown(selectedTextForToolbar, `*${selectedTextForToolbar}*`))">
                <em>I</em>
                <span>斜体</span>
              </button>
              <button type="button" title="删除线" @click="applySelectionAction(() => replaceSelectionWithMarkdown(selectedTextForToolbar, `~~${selectedTextForToolbar}~~`))">
                <span class="text-strike">S</span>
                <span>删除线</span>
              </button>
              <button type="button" title="行内代码" @click="applySelectionAction(() => replaceSelectionWithMarkdown(selectedTextForToolbar, '`' + selectedTextForToolbar.replace(/`/g, '\\`') + '`'))">
                <el-icon><Memo /></el-icon>
                <span>代码</span>
              </button>
              <button type="button" title="引用" @click="applySelectionAction(() => replaceSelectionWithMarkdown(selectedTextForToolbar, quoteMarkdown(selectedTextForToolbar)))">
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
              <button type="button" title="上方插入行" @click="runTableAction((cell) => insertTableRow(cell, 'above'))">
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
              <button type="button" class="danger" title="删除行" @click="runTableAction(deleteTableRow)">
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
      <h2>选择或新建一个页面</h2>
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

.document-body {
  width: min(860px, 100%);
  margin: 0 auto;
  padding: 96px 32px 160px;
}

.editor-head {
  padding-bottom: 18px;
}

.title-input {
  width: 100%;
  border: none;
  outline: none;
  background: transparent;
  color: var(--lb-text-strong);
  font-size: 48px;
  font-weight: 700;
  line-height: 1.08;
  letter-spacing: 0;
}

.title-input::placeholder {
  color: var(--lb-text-faint);
}

.editor-tools {
  position: sticky;
  top: 12px;
  z-index: 12;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  min-height: 34px;
  margin: 0 0 10px;
  opacity: 0.96;
  pointer-events: none;
}

.editor-tools button {
  min-height: 30px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0 9px;
  border: 1px solid rgba(15, 23, 42, 0.06);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.92);
  color: var(--lb-text-muted);
  font-size: 12px;
  box-shadow: 0 8px 18px rgba(15, 23, 42, 0.06);
  -webkit-backdrop-filter: blur(10px) saturate(1.05);
  backdrop-filter: blur(10px) saturate(1.05);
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
  border: 1px solid var(--lb-glass-border);
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.94);
  -webkit-backdrop-filter: blur(18px) saturate(1.08);
  backdrop-filter: blur(18px) saturate(1.08);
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
  border-radius: 10px;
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
  border-radius: 12px;
  background: rgba(36, 36, 34, 0.94);
  color: #f7f7f2;
  -webkit-backdrop-filter: blur(14px) saturate(1.12);
  backdrop-filter: blur(14px) saturate(1.12);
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

.selection-toolbar button:hover {
  background: rgba(255, 255, 255, 0.12);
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
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.94);
  color: var(--lb-text);
  -webkit-backdrop-filter: blur(16px) saturate(1.08);
  backdrop-filter: blur(16px) saturate(1.08);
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

.table-toolbar button:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.table-toolbar button.danger:hover {
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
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
  margin: 22px 0;
  border: 1px solid rgba(15, 23, 42, 0.08);
  border-radius: 8px;
  border-collapse: separate;
  border-spacing: 0;
  display: table;
  overflow: auto;
}

:deep(.vditor-reset table::before) {
  content: "⋮⋮";
  position: absolute;
  left: -28px;
  top: 8px;
  width: 20px;
  height: 28px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 7px;
  background: rgba(247, 247, 245, 0.86);
  color: var(--lb-text-faint);
  opacity: 0;
  transition:
    opacity 0.12s ease,
    background-color 0.12s ease;
}

:deep(.vditor-reset table:hover::before) {
  opacity: 1;
}

:deep(.vditor-reset th),
:deep(.vditor-reset td) {
  border: 0;
  border-right: 1px solid rgba(15, 23, 42, 0.06);
  border-bottom: 1px solid rgba(15, 23, 42, 0.06);
  height: 46px;
  min-width: 78px;
  padding: 8px 12px;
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
  margin: 24px 0;
  border: 1px solid rgba(15, 23, 42, 0.06);
  border-radius: 12px;
  background: #f7f7f5;
  overflow: hidden;
}

:deep(.vditor-ir__node[data-type="code-block"]) {
  padding-top: 36px;
}

:deep(.vditor-reset pre:not(.vditor-reset)) {
  padding: 36px 0 0;
}

:deep(.vditor-ir__node[data-type="code-block"]::before),
:deep(.vditor-reset pre:not(.vditor-reset)::before) {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 36px;
  display: flex;
  align-items: center;
  padding: 0 12px;
  border-bottom: 1px solid rgba(15, 23, 42, 0.06);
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
  height: 36px !important;
  display: inline-flex !important;
  align-items: center;
  overflow: visible !important;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 36px;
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
  height: 36px;
  display: flex;
  align-items: center;
  padding: 0 12px;
  color: var(--lb-text-muted);
  font-size: 12px;
  cursor: pointer;
}

:deep(.vditor-reset pre:not(.vditor-reset) code),
:deep(.vditor-ir__node[data-type="code-block"] code) {
  display: block;
  padding: 14px 16px;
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
    padding: 56px 20px 120px;
  }

  .title-input {
    font-size: 36px;
  }
}
</style>




