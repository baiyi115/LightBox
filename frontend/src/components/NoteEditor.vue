<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { ElMessage } from 'element-plus/es/components/message/index'
import { MagicStick, Picture } from '@element-plus/icons-vue'
import Vditor from 'vditor'
import 'vditor/dist/index.css'
import { updateNote } from '@/api/note'
import { uploadImage } from '@/api/file'
import { useWorkspaceStore } from '@/stores/workspace'
import { copyText } from '@/utils/clipboard'
import { operateAiText } from '@/api/agent'
import { showContextMenu } from '@/composables/useContextMenu'
import type { NoteDetail, TagResponse } from '@/types/api'

const AUTO_SAVE_DELAY_MS = 1200
const SLASH_MENU_WIDTH = 320
const SLASH_MENU_MAX_HEIGHT = 420

interface SlashCommand {
  key: string
  label: string
  hint: string
  markdown?: string
  run?: () => Promise<void>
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

const slashCommands = computed<SlashCommand[]>(() => [
  {
    key: 'heading',
    label: '����',
    hint: '�����������',
    markdown: '## ����\n',
  },
  {
    key: 'todo',
    label: '����',
    hint: '���������嵥',
    markdown: '- [ ] ��������\n',
  },
  {
    key: 'quote',
    label: '����',
    hint: '�������ÿ�',
    markdown: '> ��������\n',
  },
  {
    key: 'callout',
    label: '��ʾ��',
    hint: '�������﷨ģ�� callout',
    markdown: '> [!NOTE]\n> �ص�˵��\n',
  },
  {
    key: 'code',
    label: '�����',
    hint: '���� fenced code block',
    markdown: '```java\n\n```\n',
  },
  {
    key: 'table',
    label: '����',
    hint: '���� Markdown ����',
    markdown: '| �� A | �� B |\n| --- | --- |\n| ���� | ���� |\n',
  },
  {
    key: 'divider',
    label: '�ָ���',
    hint: '����ˮƽ�ָ���',
    markdown: '\n---\n',
  },
  {
    key: 'subpage',
    label: '子页面',
    hint: '在当前页面下新建子页面',
    run: createSubPage,
  },
  {
    key: 'ai-summarize',
    label: 'AI 总结',
    hint: '总结当前笔记，结果插入光标处',
    run: () => runAiSlashCommand('summarize'),
  },
  {
    key: 'ai-translate',
    label: 'AI 翻译',
    hint: '翻译当前笔记为英文',
    run: () => runAiSlashCommand('translate'),
  },
  {
    key: 'ai-expand',
    label: 'AI 扩写',
    hint: '基于当前笔记扩展内容',
    run: () => runAiSlashCommand('expand'),
  },
  {
    key: 'ai-continue',
    label: 'AI 续写',
    hint: '基于当前笔记续写',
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

watch(filteredSlashCommands, () => {
  selectedSlashIndex.value = 0
})

function initEditor() {
  if (!editorEl.value || vditor) {
    return
  }
  vditor = new Vditor(editorEl.value, {
    mode: 'ir',
    placeholder: '���� / ���������ֱ�ӿ�ʼ��¼',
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
          ElMessage.error('ͼƬ�ϴ�ʧ��')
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
  editorEventTarget.addEventListener('contextmenu', onEditorContextMenu)
  editorEventsBound = true
}

function unbindEditorEvents() {
  if (!editorEventTarget || !editorEventsBound) return
  editorEventTarget.removeEventListener('keydown', onEditorKeydown)
  editorEventTarget.removeEventListener('keyup', onEditorKeyup)
  editorEventTarget.removeEventListener('mouseup', scheduleSlashSelectionUpdate)
  editorEventTarget.removeEventListener('click', onEditorClick)
  editorEventTarget.removeEventListener('contextmenu', onEditorContextMenu)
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
  const block = target?.closest('.vditor-ir__node[data-type="code-block"], .vditor-reset pre:not(.vditor-reset)')
  if (!(block instanceof HTMLElement)) return
  const rect = block.getBoundingClientRect()
  const inCopyZone = event.clientY - rect.top <= 36 && rect.right - event.clientX <= 64
  if (!inCopyZone) return
  const code = block.querySelector('code')?.textContent || block.textContent || ''
  if (!code.trim()) return
  void copyText(code).then(() => ElMessage.success('�Ѹ��ƴ���'))
}


function onEditorContextMenu(event: MouseEvent) {
  const selection = window.getSelection()
  if (!selection || selection.isCollapsed) return

  const selectedText = selection.toString().trim()
  if (!selectedText) return

  event.preventDefault()
  event.stopPropagation()

  showContextMenu(event, [
    {
      id: 'bold',
      label: '�Ӵ�',
      hint: 'Ctrl+B',
      action: () => {
        document.execCommand('bold')
      },
    },
    {
      id: 'italic',
      label: 'б��',
      hint: 'Ctrl+I',
      action: () => {
        document.execCommand('italic')
      },
    },
    {
      id: 'strikethrough',
      label: 'ɾ����',
      action: () => {
        document.execCommand('strikeThrough')
      },
    },
    {
      id: 'code',
      label: '���ڴ���',
      action: () => wrapInlineCode(),
    },
    {
      id: 'sep1',
      separator: true,
    },
    {
      id: 'ai-rewrite',
      label: 'AI ��д',
      hint: '��ɫѡ���ı�',
      action: () => aiOperate('rewrite', selectedText),
    },
    {
      id: 'ai-translate',
      label: 'AI ����',
      hint: '����ΪӢ��',
      action: () => aiOperate('translate', selectedText),
    },
    {
      id: 'ai-expand',
      label: 'AI ��д',
      hint: '����ϸ��������',
      action: () => aiOperate('expand', selectedText),
    },
    {
      id: 'ai-continue',
      label: 'AI ��д',
      action: () => aiOperate('continue', selectedText),
    },
  ])
}

function wrapInlineCode() {
  const selection = window.getSelection()
  if (!selection || selection.isCollapsed) return
  const range = selection.getRangeAt(0)
  const text = range.toString()
  if (!text) return
  const wrapped = '`' + text + '`'
  range.deleteContents()
  range.insertNode(document.createTextNode(wrapped))
  range.setStartAfter(range.endContainer)
  range.collapse(true)
  selection.removeAllRanges()
  selection.addRange(range)
}

async function aiOperate(operation: string, selectedText: string) {
  if (!vditor || !selectedText) return

  ElMessage.info('AI �����С�')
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
      ElMessage.success('AI �������')
    }
  } catch {
    ElMessage.error('AI ����ʧ��')
  }
}

/**
 * AI slash command handler. Slash commands fire with a collapsed caret, so
 * there is no live selection: the whole note is used as context and the AI
 * result is inserted at the caret where the slash trigger was.
 */
async function runAiSlashCommand(operation: string) {
  if (!vditor) return
  const source = vditor.getValue().trim()
  if (!source) {
    ElMessage.warning('�ʼ�Ϊ�գ��޷����� AI ����')
    return
  }

  ElMessage.info('AI �����С�')
  try {
    const result = await operateAiText(operation, source)
    if (result?.text) {
      vditor.insertValue(result.text)
      pendingContent = vditor.getValue()
      scheduleSave()
      ElMessage.success('AI �������')
    }
  } catch {
    ElMessage.error('AI ����ʧ��')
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
      ElMessage.warning('���ⲻ��Ϊ��')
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
  inFlightSave = (async () => {
    try {
      await updateNote(noteId, payload)
      const updatedAt = new Date().toISOString()
      if (detail.value?.id === noteId) {
        detail.value = {
          ...detail.value,
          title: payload.title,
          contentMd: payload.contentMd,
          updatedAt,
        }
        lastSavedFingerprint = buildFingerprint(payload.title, payload.contentMd, detail.value.tags || [])
      }
      workspace.touchNoteSummary(noteId, payload.title, updatedAt, {
        contentMd: payload.contentMd,
        folderId: payload.folderId,
        parentId: payload.parentId,
        sortOrder: payload.sortOrder,
        pinned: payload.pinned,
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
  return save({ silentValidation: !showValidation })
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
    ElMessage.error('ͼƬ�ϴ�ʧ��')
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
    vditor.insertValue(command.markdown)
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
  if (!slashVisible.value) return
  const target = event.target as Element | null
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
            placeholder="δ�����ʼ�"
            @blur="flushPendingSave(true)"
          />
        </header>

        <div class="editor-shell">
          <div class="editor-tools" aria-label="�༭����">
            <button type="button" @click="openInsertMenu">
              <el-icon><MagicStick /></el-icon>
              ����
            </button>
            <button type="button" @click="chooseImage">
              <el-icon><Picture /></el-icon>
              ͼƬ
            </button>
            <input ref="imageInputEl" type="file" accept="image/*" hidden @change="uploadSelectedImage" />
          </div>
          <div ref="editorEl" class="vditor-host"></div>

          <Teleport to="body">
            <div v-if="slashVisible" ref="slashMenuEl" class="slash-menu lb-scroll" :style="slashMenuStyle">
              <div class="slash-menu__head">
                <el-icon><MagicStick /></el-icon>
                <span>��������</span>
              </div>
              <button
                v-for="command in filteredSlashCommands"
                :key="command.key"
                type="button"
                class="slash-command"
                :class="{ selected: filteredSlashCommands[selectedSlashIndex]?.key === command.key }"
                @mouseenter="selectedSlashIndex = filteredSlashCommands.findIndex((item) => item.key === command.key)"
                @click="applySlashCommand(command)"
              >
                <span>{{ command.label }}</span>
                <small>{{ command.hint }}</small>
              </button>
            </div>
          </Teleport>
        </div>
      </article>
    </template>

    <div v-else class="empty-state">
      <h2>ѡ����½�һ��ҳ��</h2>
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
  width: min(320px, calc(100vw - 24px));
  max-height: min(420px, calc(100vh - 24px));
  overflow-y: auto;
  padding: 8px;
  border: 1px solid var(--lb-glass-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-glass-bg);
  -webkit-backdrop-filter: var(--lb-glass-blur);
  backdrop-filter: var(--lb-glass-blur);
  box-shadow: var(--lb-shadow-popover);
  animation: slash-in var(--lb-motion-fast);
  contain: layout;
  will-change: opacity, transform;
}

.slash-menu__head {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 6px 8px;
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 700;
}

.slash-command {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px;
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

.slash-command span {
  font-size: 13px;
  font-weight: 600;
}

.slash-command small {
  color: var(--lb-text-muted);
  font-size: 12px;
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
  width: 100%;
  margin: 20px 0;
  border: 1px solid rgba(15, 23, 42, 0.08);
  border-radius: 12px;
  border-collapse: separate;
  border-spacing: 0;
  overflow: hidden;
}

:deep(.vditor-reset th),
:deep(.vditor-reset td) {
  border: 0;
  border-right: 1px solid rgba(15, 23, 42, 0.06);
  border-bottom: 1px solid rgba(15, 23, 42, 0.06);
  padding: 8px 10px;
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
  content: "����";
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

/* �Ǳ༭ֻ̬��ʾԤ���㣬�༭ֻ̬��ʾԴ��㣬��������ͬʱ���� */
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
  content: "����";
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




