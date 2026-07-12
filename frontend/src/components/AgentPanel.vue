<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import {
  ChatDotRound,
  Clock,
  Close,
  CopyDocument,
  Delete,
  EditPen,
  FullScreen,
  MoreFilled,
  Plus,
  Promotion,
  Refresh,
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus/es/components/message/index'
import {
  approveAgentAction,
  createAgentConversation,
  deleteAgentConversation,
  listAgentConversations,
  listAgentMessages,
  rejectAgentAction,
  streamAgentChat,
  updateAgentConversation,
  type AgentActionRequest,
  type AgentConversation,
  type AgentEvent,
  type AgentMessageRecord,
} from '@/api/agent'
import { confirmAction } from '@/composables/useConfirm'
import { useDetailsDismiss } from '@/composables/useDetailsDismiss'
import { copyText } from '@/utils/clipboard'
import { isHttpStatus } from '@/api/http'
import AgentMarkdown from '@/components/AgentMarkdown.vue'
import { displayNoteTitle } from '@/utils/noteTitle'

const props = withDefaults(defineProps<{
  modelValue: boolean
  currentNoteId?: number | null
  currentNoteTitle?: string | null
  unavailableNoteIds?: number[]
}>(), {
  currentNoteId: null,
  currentNoteTitle: null,
  unavailableNoteIds: () => [],
})

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'open-note', noteId: number): void
  (e: 'toggle-fullscreen'): void
}>()

interface AgentSource {
  noteId: number
  title: string
  excerpt?: string
}

interface ToolStep {
  id: string
  name: string
  status: 'running' | 'completed' | 'failed' | 'waiting_confirmation' | 'cancelled' | 'expired'
  summary: string
  input?: string
  output?: string
}

interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  content: string
  status: 'completed' | 'generating' | 'failed' | 'cancelled'
  tools: ToolStep[]
  sources: AgentSource[]
  actions: AgentActionRequest[]
}

const CURRENT_CONVERSATION_KEY = 'lightbox_agent_conversation_id'
const conversations = ref<AgentConversation[]>([])
const conversationPage = ref(1)
const conversationTotal = ref(0)
const conversationsLoading = ref(false)
const conversationsError = ref('')
const historyOpen = ref(false)
const currentConversationId = ref<number | null>(readStoredConversationId())
const messages = ref<ChatMessage[]>([])
const messagePage = ref(1)
const messageTotal = ref(0)
const messagesLoading = ref(false)
const messagesError = ref('')
const loadingOlder = ref(false)
const initialized = ref(false)
const composer = ref('')
const generating = ref(false)
const errorMessage = ref('')
const actionBusy = ref<Record<string, boolean>>({})
const actionErrors = ref<Record<string, string>>({})
const renaming = ref(false)
const renameSaving = ref(false)
const renameCancelled = ref(false)
const moreMenuRef = ref<HTMLDetailsElement | null>(null)
const { close: closeMoreMenu } = useDetailsDismiss(moreMenuRef)
const expandedSources = ref<Set<string>>(new Set())
const includeCurrentNote = ref(true)
const renameValue = ref('')
const chatBodyRef = ref<HTMLElement | null>(null)
const composerRef = ref<HTMLTextAreaElement | null>(null)
let abortController: AbortController | null = null

const currentConversation = computed(() =>
  conversations.value.find((item) => item.id === currentConversationId.value) || null)
const currentTitle = computed(() => currentConversation.value?.title || '新对话')
const hasOlderMessages = computed(() => messages.value.length < messageTotal.value)
const hasMoreConversations = computed(() => conversations.value.length < conversationTotal.value)
const suggestions = computed(() => props.currentNoteId
  ? ['总结当前笔记', '查找与当前笔记相关的页面', '改进当前笔记的结构']
  : ['搜索我的 Java 笔记', '总结最近更新的内容', '帮我整理知识库'])
const liveAnnouncement = computed(() => {
  if (generating.value) return 'LightBox AI 正在生成回答'
  const latestAssistant = [...messages.value].reverse().find((message) => message.role === 'assistant')
  if (latestAssistant?.status === 'failed') return 'LightBox AI 回答失败，可以重试'
  if (latestAssistant?.status === 'cancelled') return 'LightBox AI 已停止生成'
  return latestAssistant?.status === 'completed' ? 'LightBox AI 回答已完成' : ''
})

watch(
  () => props.modelValue,
  (open) => {
    if (!open) {
      clearPinBottomTimers()
      pinBottomUntil = 0
      return
    }
    void (async () => {
      await initialize()
      await nextTick()
      ensureChatBodyObserver()
      // Open should land on latest messages/composer without manual scrolling.
      pinThreadToBottom()
      composerRef.value?.focus()
      resizeComposer()
      pinThreadToBottom()
    })()
  },
)

watch(currentConversationId, (value) => {
  if (value == null) {
    localStorage.removeItem(CURRENT_CONVERSATION_KEY)
  } else {
    localStorage.setItem(CURRENT_CONVERSATION_KEY, String(value))
  }
})

watch(() => props.currentNoteId, () => {
  includeCurrentNote.value = true
})

watch(
  () => [props.modelValue, messages.value.length, messagesLoading.value] as const,
  ([open, length, loading], previous) => {
    if (!open) return
    // Snap to bottom when panel is open and the thread first becomes ready.
    if (loading) return
    const wasLoading = previous?.[2]
    if (wasLoading || (length > 0 && (previous?.[1] ?? 0) === 0) || (length > 0 && previous?.[0] === false)) {
      ensureChatBodyObserver()
      pinThreadToBottom()
    }
  },
)

onMounted(() => {
  if (props.modelValue) {
    void (async () => {
      await initialize()
      ensureChatBodyObserver()
      pinThreadToBottom()
    })()
  }
})

onBeforeUnmount(() => {
  abortController?.abort()
  clearPinBottomTimers()
  pinBottomUntil = 0
  chatBodyResizeObserver?.disconnect()
  chatBodyResizeObserver = null
})

async function initialize() {
  if (initialized.value) {
    // Panel reopened with retained state: still land on latest messages.
    ensureChatBodyObserver()
    pinThreadToBottom()
    return
  }
  initialized.value = true
  await loadConversations(true)
  const storedExists = currentConversationId.value != null
    && conversations.value.some((item) => item.id === currentConversationId.value)
  if (!storedExists) {
    currentConversationId.value = conversations.value[0]?.id ?? null
  }
  if (currentConversationId.value != null) {
    await loadMessages(currentConversationId.value, true)
  }
  ensureChatBodyObserver()
  pinThreadToBottom()
}

async function loadConversations(reset: boolean) {
  if (conversationsLoading.value) return
  conversationsLoading.value = true
  conversationsError.value = ''
  if (reset) conversationPage.value = 1
  try {
    const page = await listAgentConversations(conversationPage.value, 20)
    conversations.value = reset ? page.records : [...conversations.value, ...page.records]
    conversationTotal.value = page.total
  } catch {
    conversationsError.value = '对话历史加载失败'
    if (!reset) conversationPage.value = Math.max(1, conversationPage.value - 1)
  } finally {
    conversationsLoading.value = false
  }
}

async function loadMoreConversations() {
  if (!hasMoreConversations.value || conversationsLoading.value) return
  conversationPage.value += 1
  await loadConversations(false)
}

async function loadMessages(conversationId: number, reset: boolean) {
  if (messagesLoading.value || loadingOlder.value) return
  if (reset) {
    messagesLoading.value = true
    messagesError.value = ''
    messagePage.value = 1
    messages.value = []
  } else {
    loadingOlder.value = true
    messagesError.value = ''
  }
  const body = chatBodyRef.value
  const previousHeight = body?.scrollHeight || 0
  try {
    const page = await listAgentMessages(conversationId, messagePage.value, 50)
    const loaded = page.records
      .filter((item) => item.role === 'user' || item.role === 'assistant')
      .map(toChatMessage)
    messages.value = reset ? loaded : [...loaded, ...messages.value]
    messageTotal.value = page.total
    await nextTick()
    if (reset) {
      ensureChatBodyObserver()
      pinThreadToBottom()
    } else if (body) {
      body.scrollTop = body.scrollHeight - previousHeight
    }
  } catch {
    messagesError.value = '消息记录加载失败'
    if (!reset) messagePage.value = Math.max(1, messagePage.value - 1)
  } finally {
    messagesLoading.value = false
    loadingOlder.value = false
  }
}

async function retryConversations() {
  await loadConversations(true)
  if (conversationsError.value) return
  if (currentConversationId.value == null || !conversations.value.some((item) => item.id === currentConversationId.value)) {
    currentConversationId.value = conversations.value[0]?.id ?? null
  }
  if (currentConversationId.value != null) {
    await loadMessages(currentConversationId.value, true)
  }
}

async function retryMessages() {
  if (currentConversationId.value != null) {
    await loadMessages(currentConversationId.value, true)
  }
}

async function loadOlderMessages() {
  if (!currentConversationId.value || !hasOlderMessages.value || loadingOlder.value) return
  messagePage.value += 1
  await loadMessages(currentConversationId.value, false)
}

function toChatMessage(record: AgentMessageRecord): ChatMessage {
  const metadata = parseMetadata(record.metadataJson)
  const interrupted = record.status === 'generating'
  return reactive({
    id: `server-${record.id}`,
    role: record.role as 'user' | 'assistant',
    content: interrupted && !record.content ? '上次生成未正常完成。' : record.content,
    status: interrupted ? 'failed' : record.status,
    tools: metadata.tools,
    sources: metadata.sources,
    actions: metadata.actions,
  })
}

function parseMetadata(raw?: string | null) {
  const fallback = { tools: [] as ToolStep[], sources: [] as AgentSource[], actions: [] as AgentActionRequest[] }
  if (!raw) return fallback
  try {
    const value = JSON.parse(raw) as {
      tools?: Array<{ id?: string; name?: string; status?: string; summary?: string; input?: string; output?: string }>
      references?: Array<Partial<AgentSource>>
      actions?: AgentActionRequest[]
    }
    const actions = Array.isArray(value.actions)
      ? value.actions.filter((action) => action.actionId
        && (!action.status || action.status === 'pending')
        && !isActionExpired(action))
      : []
    const pendingToolIds = new Set(
      actions
        .map((action) => action.toolCallId)
        .filter((id): id is string => Boolean(id)),
    )
    return {
      tools: Array.isArray(value.tools) ? value.tools.map((step, index) => {
        const id = step.id || ('stored-tool-' + index)
        const waiting = pendingToolIds.has(id)
        return {
          id,
          name: step.name || 'unknown',
          status: step.status === 'failed'
            ? 'failed' as const
            : waiting
              ? 'waiting_confirmation' as const
              : 'completed' as const,
          summary: waiting ? '等待你确认后执行' : (step.summary || ''),
          input: step.input || '',
          output: step.output || '',
        }
      }) : [],
      sources: normalizeSources(value.references),
      actions,
    }
  } catch {
    return fallback
  }
}

async function createConversation() {
  if (generating.value) return
  try {
    const conversation = await createAgentConversation()
    conversations.value = [conversation, ...conversations.value]
    conversationTotal.value += 1
    currentConversationId.value = conversation.id
    messages.value = []
    messageTotal.value = 0
    historyOpen.value = false
    errorMessage.value = ''
    await nextTick()
    composerRef.value?.focus()
  } catch {
    errorMessage.value = '新建对话失败'
  }
}

async function selectConversation(conversation: AgentConversation) {
  if (generating.value || conversation.id === currentConversationId.value) {
    historyOpen.value = false
    return
  }
  currentConversationId.value = conversation.id
  historyOpen.value = false
  errorMessage.value = ''
  await loadMessages(conversation.id, true)
}

function startRename() {
  if (!currentConversation.value) return
  renameValue.value = currentConversation.value.title
  renameCancelled.value = false
  renaming.value = true
}

function cancelRename() {
  renameCancelled.value = true
  renaming.value = false
}

async function saveRename() {
  if (renameSaving.value || renameCancelled.value) return
  const title = renameValue.value.trim()
  if (!currentConversationId.value || !title) {
    renaming.value = false
    return
  }
  renameSaving.value = true
  try {
    const updated = await updateAgentConversation(currentConversationId.value, { title })
    replaceConversation(updated)
    renaming.value = false
  } catch {
    errorMessage.value = '对话重命名失败，请重试'
    renaming.value = true
  } finally {
    renameSaving.value = false
  }
}

async function removeConversation(conversation: AgentConversation) {
  const confirmed = await confirmAction({
    title: '删除对话',
    message: `确定删除“${conversation.title}”及其全部消息吗？`,
    confirmText: '删除',
    tone: 'danger',
  })
  if (!confirmed) return
  try {
    await deleteAgentConversation(conversation.id)
    conversations.value = conversations.value.filter((item) => item.id !== conversation.id)
    conversationTotal.value = Math.max(0, conversationTotal.value - 1)
    if (currentConversationId.value === conversation.id) {
      currentConversationId.value = conversations.value[0]?.id ?? null
      messages.value = []
      messageTotal.value = 0
      if (currentConversationId.value != null) {
        await loadMessages(currentConversationId.value, true)
      }
    }
  } catch {
    errorMessage.value = '对话删除失败，请重试'
  }
}

async function sendMessage(raw?: string) {
  const query = (raw ?? composer.value).trim()
  if (!query || generating.value) return
  errorMessage.value = ''
  composer.value = ''
  generating.value = true
  resizeComposer()
  let assistantMessage: ChatMessage | null = null

  try {
    if (currentConversationId.value == null) {
      const created = await createAgentConversation(query.slice(0, 48))
      conversations.value = [created, ...conversations.value]
      conversationTotal.value += 1
      currentConversationId.value = created.id
    }

    const userMessage = reactive<ChatMessage>({
      id: crypto.randomUUID(),
      role: 'user',
      content: query,
      status: 'completed',
      tools: [],
      sources: [],
      actions: [],
    })
    assistantMessage = reactive<ChatMessage>({
      id: crypto.randomUUID(),
      role: 'assistant',
      content: '',
      status: 'generating',
      tools: [],
      sources: [],
      actions: [],
    })
    messages.value.push(userMessage, assistantMessage)
    messageTotal.value += 2
    abortController = new AbortController()
    scrollToBottom(true)
    // Hold the reactive proxy so answer_delta / tool updates re-render during SSE.
    const streamMessage = assistantMessage

    const resolvedId = await streamAgentChat(
      query,
      currentConversationId.value,
      includeCurrentNote.value ? props.currentNoteId ?? null : null,
      (event) => handleAgentEvent(event, streamMessage),
      abortController.signal,
    )
    if (resolvedId != null) currentConversationId.value = resolvedId
    if (assistantMessage.status === 'generating') {
      assistantMessage.status = 'completed'
    }
    if (assistantMessage.status === 'failed') {
      if (!composer.value) composer.value = query
      resizeComposer()
    } else {
      touchCurrentConversation(query)
    }
  } catch (error) {
    if ((error as Error)?.name === 'AbortError') {
      if (assistantMessage) {
        assistantMessage.status = 'cancelled'
        assistantMessage.content ||= '已停止生成。'
      }
    } else {
      if (assistantMessage) assistantMessage.status = 'failed'
      if (!composer.value) composer.value = query
      errorMessage.value = assistantMessage ? 'AI 助手暂时不可用' : '新对话创建失败，请重试'
      resizeComposer()
    }
  } finally {
    generating.value = false
    abortController = null
    scrollToBottom(false)
  }
}

function handleAgentEvent(event: AgentEvent, message: ChatMessage) {
  switch (event.type) {
    case 'conversation_id':
    case 'session_id': {
      const id = Number(event.data)
      if (Number.isFinite(id)) currentConversationId.value = id
      break
    }
    case 'thinking':
      message.tools.push(reactive({
        id: event.id || `thinking-${crypto.randomUUID()}`,
        name: 'thinking',
        status: 'running' as const,
        summary: event.data,
      }))
      break
    case 'tool_call':
      completeThinkingSteps(message)
      // A tool round supersedes any speculative prose streamed before tool_calls arrived.
      if (message.status === 'generating' && message.content) {
        message.content = ''
      }
      message.tools.push(reactive({
        id: event.id || crypto.randomUUID(),
        name: event.name || 'unknown',
        status: 'running' as const,
        summary: toolLabel(event.name || 'unknown'),
        input: event.data,
      }))
      break
    case 'tool_result': {
      const running = [...message.tools].reverse().find((step) =>
        (event.id && step.id === event.id) || (step.name === event.name && step.status === 'running'))
      if (running) {
        const pendingAction = message.actions.find((action) => action.toolCallId === running.id && !isActionExpired(action))
        running.status = event.data.startsWith('Tool execution error')
          ? 'failed'
          : pendingAction ? 'waiting_confirmation' : 'completed'
        running.summary = pendingAction ? '等待你确认后执行' : summarizeToolResult(event.name, event.data)
        running.output = event.data
      }
      break
    }
    case 'references':
      message.sources = mergeSources(message.sources, parseSources(event.data))
      break
    case 'action_request': {
      const action = parseAction(event.data)
      if (action) {
        action.toolCallId ||= event.id
        if (isActionExpired(action)) action.status = 'expired'
        message.actions.push(action)
        const step = message.tools.find((item) => item.id === action.toolCallId)
        if (step) {
          step.status = action.status === 'expired' ? 'expired' : 'waiting_confirmation'
          step.summary = action.status === 'expired' ? '确认操作已过期' : '等待你确认后执行'
        }
      }
      break
    }
    case 'answer_delta':
      completeThinkingSteps(message)
      message.content = `${message.content || ''}${event.data || ''}`
      message.status = 'generating'
      break
    case 'answer':
      completeThinkingSteps(message)
      if (event.data) {
        message.content = event.data
      }
      message.status = 'completed'
      break
    case 'error':
      completeThinkingSteps(message)
      message.tools.filter((step) => step.status === 'running').forEach((step) => {
        step.status = 'failed'
      })
      message.status = 'failed'
      message.content ||= event.data
      errorMessage.value = event.data
      break
  }
  scrollToBottom(false)
}

function completeThinkingSteps(message: ChatMessage) {
  message.tools
    .filter((step) => step.name === 'thinking' && step.status === 'running')
    .forEach((step) => {
      step.status = 'completed'
    })
}

function stopGenerating() {
  abortController?.abort()
}

async function approveAction(action: AgentActionRequest) {
  if (actionBusy.value[action.actionId]) return
  clearActionError(action.actionId)
  actionBusy.value = { ...actionBusy.value, [action.actionId]: true }
  try {
    const result = await approveAgentAction(action.actionId)
    updateActionStep(action, 'completed', action.type === 'create_note' ? '页面已创建' : '页面已更新')
    removeActionFromMessages(action.actionId)
    ElMessage.success(action.type === 'create_note' ? '页面已创建' : '页面已更新')
    emit('open-note', result.noteId)
  } catch (error) {
    if (isHttpStatus(error, 404)) {
      action.status = 'expired'
      updateActionStep(action, 'expired', '确认操作已过期，请重新发起请求')
      actionErrors.value = { ...actionErrors.value, [action.actionId]: '该操作已过期，请重新让 Agent 准备修改。' }
      return
    }
    actionErrors.value = {
      ...actionErrors.value,
      [action.actionId]: '执行失败，操作仍保留，可以重试或取消。',
    }
  } finally {
    clearActionBusy(action.actionId)
  }
}

async function rejectAction(action: AgentActionRequest) {
  if (actionBusy.value[action.actionId]) return
  clearActionError(action.actionId)
  actionBusy.value = { ...actionBusy.value, [action.actionId]: true }
  try {
    await rejectAgentAction(action.actionId)
    updateActionStep(action, 'cancelled', '操作已取消')
    removeActionFromMessages(action.actionId)
    ElMessage.info('已取消 AI 操作')
  } catch {
    actionErrors.value = { ...actionErrors.value, [action.actionId]: '取消失败，请重试。' }
  } finally {
    clearActionBusy(action.actionId)
  }
}

function updateActionStep(action: AgentActionRequest, status: ToolStep['status'], summary: string) {
  if (!action.toolCallId) return
  for (const message of messages.value) {
    const step = message.tools.find((item) => item.id === action.toolCallId)
    if (step) {
      step.status = status
      step.summary = summary
      return
    }
  }
}

function removeActionFromMessages(actionId: string) {
  for (const message of messages.value) {
    message.actions = message.actions.filter((action) => action.actionId !== actionId)
  }
}

function clearActionBusy(actionId: string) {
  const next = { ...actionBusy.value }
  delete next[actionId]
  actionBusy.value = next
}

function clearActionError(actionId: string) {
  const next = { ...actionErrors.value }
  delete next[actionId]
  actionErrors.value = next
}

function parseAction(raw: string) {
  try {
    const action = JSON.parse(raw) as AgentActionRequest
    return action.actionId && action.type ? action : null
  } catch {
    return null
  }
}

function isActionExpired(action: AgentActionRequest) {
  if (action.status === 'expired') return true
  return typeof action.expiresAt === 'number' && action.expiresAt <= Date.now()
}

function actionsForTool(message: ChatMessage, toolCallId: string) {
  return message.actions.filter((action) => action.toolCallId === toolCallId)
}

function unmatchedActions(message: ChatMessage) {
  const toolIds = new Set(message.tools.map((step) => step.id))
  return message.actions.filter((action) => !action.toolCallId || !toolIds.has(action.toolCallId))
}

function toolStatusLabel(status: ToolStep['status']) {
  const labels: Record<ToolStep['status'], string> = {
    running: '执行中',
    completed: '已完成',
    failed: '失败',
    waiting_confirmation: '等待确认',
    cancelled: '已取消',
    expired: '已过期',
  }
  return labels[status]
}

function toolTraceLabel(message: ChatMessage) {
  if (message.tools.some((step) => step.status === 'running')) return 'Agent 正在执行'
  if (message.tools.some((step) => step.status === 'waiting_confirmation')) return '等待你的确认'
  if (message.tools.some((step) => step.status === 'failed')) return '部分步骤失败'
  return '执行过程'
}

function parseSources(raw: string) {
  try {
    return normalizeSources(JSON.parse(raw) as Array<Partial<AgentSource>>)
  } catch {
    return []
  }
}

function normalizeSources(values?: Array<Partial<AgentSource>>) {
  if (!Array.isArray(values)) return []
  return values
    .filter((item) => Number.isFinite(item.noteId) && typeof item.title === 'string')
    .map((item) => ({
      noteId: Number(item.noteId),
      title: item.title || '未命名笔记',
      excerpt: typeof item.excerpt === 'string' ? item.excerpt : undefined,
    }))
}

function mergeSources(current: AgentSource[], next: AgentSource[]) {
  const result = [...current]
  for (const source of next) {
    const index = result.findIndex((item) => item.noteId === source.noteId)
    if (index >= 0) result[index] = source
    else result.push(source)
  }
  return result
}

function visibleSources(message: ChatMessage) {
  return expandedSources.value.has(message.id) ? message.sources : message.sources.slice(0, 3)
}

function toggleSources(messageId: string) {
  const next = new Set(expandedSources.value)
  if (next.has(messageId)) next.delete(messageId)
  else next.add(messageId)
  expandedSources.value = next
}

function referenceUnavailable(noteId: number) {
  return props.unavailableNoteIds.includes(noteId)
}

function openReference(noteId: number) {
  if (!referenceUnavailable(noteId)) emit('open-note', noteId)
}

let pinBottomUntil = 0
let chatBodyResizeObserver: ResizeObserver | null = null
const pinBottomTimers: number[] = []

function clearPinBottomTimers() {
  while (pinBottomTimers.length) {
    window.clearTimeout(pinBottomTimers.pop())
  }
}

function isPinnedToBottom() {
  return Date.now() < pinBottomUntil
}

function applyScrollBottom(force: boolean) {
  const body = chatBodyRef.value
  if (!body) return
  const nearBottom = body.scrollHeight - body.scrollTop - body.clientHeight < 160
  if (force || nearBottom || isPinnedToBottom()) body.scrollTop = body.scrollHeight
}

function scrollToBottom(force: boolean) {
  const run = () => applyScrollBottom(force)
  void nextTick(() => {
    run()
    // Second frame: message markdown / panel enter transition can expand after first paint.
    window.requestAnimationFrame(() => {
      run()
      window.requestAnimationFrame(run)
    })
  })
}

/** Keep the thread stuck to the latest message while the panel opens / content settles. */
function pinThreadToBottom(durationMs = 480) {
  pinBottomUntil = Math.max(pinBottomUntil, Date.now() + durationMs)
  clearPinBottomTimers()
  scrollToBottom(true)
  for (const delay of [0, 48, 120, 220, 360]) {
    pinBottomTimers.push(window.setTimeout(() => scrollToBottom(true), delay))
  }
}

function ensureChatBodyObserver() {
  const body = chatBodyRef.value
  if (!body || chatBodyResizeObserver) return
  chatBodyResizeObserver = new ResizeObserver(() => {
    if (generating.value || isPinnedToBottom()) applyScrollBottom(true)
  })
  chatBodyResizeObserver.observe(body)
}

function touchCurrentConversation(query: string) {
  const conversation = currentConversation.value
  if (!conversation) return
  const updated = {
    ...conversation,
    title: conversation.title === '新对话' ? query.slice(0, 48) : conversation.title,
    updatedAt: new Date().toISOString(),
  }
  replaceConversation(updated)
  conversations.value = [updated, ...conversations.value.filter((item) => item.id !== updated.id)]
}

function replaceConversation(updated: AgentConversation) {
  conversations.value = conversations.value.map((item) => item.id === updated.id ? updated : item)
}

function readStoredConversationId() {
  const raw = localStorage.getItem(CURRENT_CONVERSATION_KEY)
  const id = Number(raw)
  return Number.isFinite(id) && id > 0 ? id : null
}

function summarize(value: string) {
  const normalized = value.replace(/\s+/g, ' ').trim()
  return normalized.length > 220 ? `${normalized.slice(0, 220)}…` : normalized
}

function summarizeToolResult(name: string | null | undefined, value: string) {
  if (name === 'search_notes') {
    if (value.startsWith('No matching notes found.')) return '没有找到相关笔记'
    const count = value.match(/^\d+\. \[\d+\]/gm)?.length ?? 0
    if (count > 0) return `找到 ${count} 篇相关笔记`
  }
  if (name === 'list_folders') {
    if (value.startsWith('No folders found.')) return '没有找到文件夹'
    const count = value.match(/^- \[\d+\]/gm)?.length ?? 0
    if (count > 0) return `找到 ${count} 个文件夹`
  }
  return summarize(value)
}

function toolLabel(name: string) {
  const labels: Record<string, string> = {
    thinking: '正在理解你的问题',
    search_notes: '搜索知识库',
    get_note_content: '读取笔记内容',
    list_folders: '查询文件夹',
    create_note: '准备创建页面',
    update_note: '准备更新页面',
  }
  return labels[name] || name
}

function actionTitle(action: AgentActionRequest) {
  return action.type === 'create_note' ? '创建页面' : '更新页面'
}

function actionTarget(action: AgentActionRequest) {
  if (action.type === 'create_note') return action.title || '未命名笔记'
  return action.noteId ? `页面 #${action.noteId}` : '当前页面'
}

function onComposerKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey) {
    event.preventDefault()
    void sendMessage()
  }
}

function resizeComposer() {
  void nextTick(() => {
    const textarea = composerRef.value
    if (!textarea) return
    textarea.style.height = 'auto'
    textarea.style.height = `${Math.min(120, Math.max(24, textarea.scrollHeight))}px`
  })
}

async function copyAnswer(content: string) {
  await copyText(content)
  ElMessage.success('回答已复制')
}

function regenerate(messageIndex: number) {
  const previousUser = [...messages.value.slice(0, messageIndex)].reverse()
    .find((message) => message.role === 'user')
  if (previousUser) void sendMessage(previousUser.content)
}
</script>

<template>
  <section v-if="modelValue" class="agent-panel" aria-label="LightBox AI 助手">
    <header class="agent-header lb-side-panel-header">
      <div class="agent-header__identity">
        <el-icon class="agent-mark"><ChatDotRound /></el-icon>
        <div class="agent-title-wrap">
          <input
            v-if="renaming"
            v-model="renameValue"
            class="agent-title-input"
            aria-label="对话标题"
            :disabled="renameSaving"
            @keydown.enter.prevent="saveRename"
            @keydown.esc.stop.prevent="cancelRename"
            @blur="saveRename"
          />
          <strong v-else class="agent-title" :title="currentTitle">{{ currentTitle }}</strong>
          <small v-if="generating">正在处理知识库</small>
        </div>
      </div>
      <div class="agent-header__actions lb-side-panel-actions">
        <button type="button" title="历史记录" aria-label="历史记录" @click="historyOpen = !historyOpen">
          <el-icon><Clock /></el-icon>
        </button>
        <button type="button" title="新对话" aria-label="新对话" @click="createConversation">
          <el-icon><Plus /></el-icon>
        </button>
        <details ref="moreMenuRef" class="agent-more-menu">
          <summary title="更多" aria-label="更多对话操作"><el-icon><MoreFilled /></el-icon></summary>
          <div>
            <button type="button" :disabled="!currentConversation" @click="closeMoreMenu(); startRename()">
              <el-icon><EditPen /></el-icon>重命名
            </button>
            <button type="button" @click="closeMoreMenu(); emit('toggle-fullscreen')">
              <el-icon><FullScreen /></el-icon>切换全屏
            </button>
            <button
              type="button"
              class="danger"
              :disabled="!currentConversation"
              @click="closeMoreMenu(); currentConversation && removeConversation(currentConversation)"
            >
              <el-icon><Delete /></el-icon>删除对话
            </button>
          </div>
        </details>
        <button type="button" title="收起" aria-label="收起 Agent" @click="emit('update:modelValue', false)">
          <el-icon><Close /></el-icon>
        </button>
      </div>
    </header>

    <Transition name="history-drawer">
      <aside v-if="historyOpen" class="history-drawer" aria-label="Agent 对话历史">
        <header>
          <div>
            <strong>对话历史</strong>
            <small>{{ conversationTotal }} 个对话</small>
          </div>
          <button type="button" aria-label="关闭历史记录" @click="historyOpen = false">
            <el-icon><Close /></el-icon>
          </button>
        </header>
        <div class="history-list lb-scroll">
          <div v-if="conversationsError" class="panel-load-error lb-error-state lb-error-state--compact" role="status">
            <strong>加载失败</strong>
            <p>{{ conversationsError }}</p>
            <button type="button" class="lb-error-state__action lb-error-state__action--ghost" @click="retryConversations">重试</button>
          </div>
          <div
            v-for="conversation in conversations"
            :key="conversation.id"
            class="history-item"
            :class="{ active: conversation.id === currentConversationId }"
          >
            <button type="button" class="history-item__select" @click="selectConversation(conversation)">
              <span class="history-item__main">
                <strong>{{ conversation.title }}</strong>
                <small>{{ conversation.updatedAt?.replace('T', ' ').slice(5, 16) }}</small>
              </span>
            </button>
            <button
              type="button"
              class="history-item__delete"
              aria-label="删除对话"
              @click="removeConversation(conversation)"
            >
              <el-icon><Delete /></el-icon>
            </button>
          </div>
          <button
            v-if="hasMoreConversations"
            type="button"
            class="history-more"
            :disabled="conversationsLoading"
            @click="loadMoreConversations"
          >
            {{ conversationsLoading ? '加载中…' : '加载更多' }}
          </button>
          <div v-if="!conversations.length && !conversationsLoading" class="history-empty lb-empty-state lb-empty-state--compact">
            <strong>还没有历史对话</strong>
            <p>新会话会出现在这里。</p>
          </div>
        </div>
      </aside>
    </Transition>

    <div class="agent-live" role="status" aria-live="polite">{{ liveAnnouncement }}</div>
    <div ref="chatBodyRef" class="agent-body lb-scroll">
      <button
        v-if="hasOlderMessages"
        type="button"
        class="older-messages"
        :disabled="loadingOlder"
        @click="loadOlderMessages"
      >
        {{ loadingOlder ? '正在加载…' : '查看更早消息' }}
      </button>

      <div v-if="messagesLoading" class="agent-loading lb-loading-state">
        <span class="lb-loading-dots" aria-hidden="true"><span /><span /><span /></span>
        <p>加载消息中…</p>
      </div>

      <div v-else-if="messagesError" class="panel-load-error panel-load-error--body lb-error-state" role="status">
        <strong>消息加载失败</strong>
        <p>{{ messagesError }}</p>
        <button type="button" class="lb-error-state__action lb-error-state__action--ghost" @click="retryMessages">重新加载</button>
      </div>

      <div v-else-if="!messages.length" class="agent-empty">
        <el-icon class="agent-empty__mark"><ChatDotRound /></el-icon>
        <h2>从你的知识库开始</h2>
        <p>我会先检索和读取笔记，再给出带来源的回答；写入操作始终需要你确认。</p>
        <div class="agent-suggestions">
          <button v-for="suggestion in suggestions" :key="suggestion" type="button" @click="sendMessage(suggestion)">
            <span>{{ suggestion }}</span>
          </button>
        </div>
      </div>

      <div v-else class="message-list">
        <article
          v-for="(message, messageIndex) in messages"
          :key="message.id"
          class="agent-message"
          :class="[`agent-message--${message.role}`, `agent-message--${message.status}`]"
        >
          <div v-if="message.role === 'user'" class="user-message">{{ message.content }}</div>
          <template v-else>
            <div class="assistant-heading">
              <el-icon><ChatDotRound /></el-icon>
              <strong>LightBox AI</strong>
              <small v-if="message.status === 'generating'">正在生成</small>
              <small v-else-if="message.status === 'failed'">生成失败</small>
              <small v-else-if="message.status === 'cancelled'">已停止</small>
            </div>

            <section v-if="message.tools.length" class="tool-trace" aria-label="Agent 执行过程">
              <details class="tool-trace__shell" :open="message.status === 'generating' || message.tools.some((s) => s.status === 'running' || s.status === 'waiting_confirmation')">
                <summary class="tool-trace__header">
                  <span class="tool-trace__title">
                    <span class="tool-trace__pulse" :class="{ 'is-active': message.status === 'generating' }" aria-hidden="true" />
                    <strong>{{ toolTraceLabel(message) }}</strong>
                  </span>
                  <small>{{ message.tools.filter((step) => step.name !== 'thinking').length || message.tools.length }} 步</small>
                </summary>
                <ol class="tool-trace__list">
                  <li v-for="step in message.tools" :key="step.id" class="tool-step" :class="`tool-step--${step.status}`">
                    <span class="tool-step__rail" aria-hidden="true">
                      <span class="tool-step__dot" />
                    </span>
                    <div class="tool-step__body">
                      <div class="tool-step__heading">
                        <strong>{{ toolLabel(step.name) }}</strong>
                        <small>{{ toolStatusLabel(step.status) }}</small>
                      </div>
                      <p v-if="step.summary">{{ step.summary }}</p>
                      <details v-if="step.input || step.output" class="tool-step__details">
                        <summary>详情</summary>
                        <div v-if="step.input">
                          <span>输入</span>
                          <pre>{{ step.input }}</pre>
                        </div>
                        <div v-if="step.output">
                          <span>结果</span>
                          <pre>{{ step.output }}</pre>
                        </div>
                      </details>

                      <article
                        v-for="action in actionsForTool(message, step.id)"
                        :key="action.actionId"
                        class="action-card action-card--embedded"
                        :class="{ 'action-card--expired': isActionExpired(action) }"
                      >
                        <span class="action-card__eyebrow">
                          {{ isActionExpired(action) ? '操作已过期' : '需要确认' }}
                        </span>
                        <h3>{{ actionTitle(action) }}</h3>
                        <p class="action-card__target">{{ actionTarget(action) }}</p>
                        <blockquote v-if="action.contentPreview">{{ action.contentPreview }}</blockquote>
                        <p v-if="actionErrors[action.actionId]" class="action-card__error" role="status">
                          {{ actionErrors[action.actionId] }}
                        </p>
                        <footer v-if="!isActionExpired(action)">
                          <button
                            type="button"
                            class="action-secondary"
                            :disabled="actionBusy[action.actionId]"
                            @click="rejectAction(action)"
                          >取消</button>
                          <button
                            type="button"
                            class="action-primary"
                            :disabled="actionBusy[action.actionId]"
                            @click="approveAction(action)"
                          >{{ actionBusy[action.actionId] ? '处理中…' : actionErrors[action.actionId] ? '重试执行' : '确认执行' }}</button>
                        </footer>
                      </article>
                    </div>
                  </li>
                </ol>
              </details>
            </section>

            <div class="assistant-content">
              <AgentMarkdown
                :content="message.content"
                :sources="message.sources"
                :unavailable-note-ids="unavailableNoteIds"
                @open-note="emit('open-note', $event)"
              />
              <span v-if="message.status === 'generating'" class="stream-caret" />
            </div>

            <div v-if="message.status === 'failed'" class="message-failure" role="status">
              <span>这条回答没有完成。</span>
              <button type="button" :disabled="generating" @click="regenerate(messageIndex)">重试</button>
            </div>

            <section v-if="message.sources.length" class="message-sources" aria-label="引用笔记">
              <header>
                <strong>引用笔记</strong>
                <small>{{ message.sources.length }} 篇</small>
              </header>
              <button
                v-for="source in visibleSources(message)"
                :key="source.noteId"
                type="button"
                :class="{ unavailable: referenceUnavailable(source.noteId) }"
                :aria-disabled="referenceUnavailable(source.noteId)"
                :title="referenceUnavailable(source.noteId) ? '该引用已删除或无权访问' : `打开 ${source.title}`"
                @click="openReference(source.noteId)"
              >
                <span class="source-id">{{ source.noteId }}</span>
                <span class="source-copy">
                  <strong>{{ referenceUnavailable(source.noteId) ? '引用不可用' : source.title }}</strong>
                  <small v-if="source.excerpt">{{ source.excerpt }}</small>
                </span>
              </button>
              <button
                v-if="message.sources.length > 3"
                type="button"
                class="source-toggle"
                @click="toggleSources(message.id)"
              >
                {{ expandedSources.has(message.id) ? '收起引用' : `查看全部 ${message.sources.length} 篇` }}
              </button>
            </section>

            <section v-if="unmatchedActions(message).length" class="message-actions">
              <article v-for="action in unmatchedActions(message)" :key="action.actionId" class="action-card">
                <span class="action-card__eyebrow">需要确认</span>
                <h3>{{ actionTitle(action) }}</h3>
                <p class="action-card__target">{{ actionTarget(action) }}</p>
                <blockquote v-if="action.contentPreview">{{ action.contentPreview }}</blockquote>
                <p v-if="actionErrors[action.actionId]" class="action-card__error" role="status">
                  {{ actionErrors[action.actionId] }}
                </p>
                <footer>
                  <button
                    type="button"
                    class="action-secondary"
                    :disabled="actionBusy[action.actionId]"
                    @click="rejectAction(action)"
                  >取消</button>
                  <button
                    type="button"
                    class="action-primary"
                    :disabled="actionBusy[action.actionId]"
                    @click="approveAction(action)"
                  >{{ actionBusy[action.actionId] ? '处理中…' : actionErrors[action.actionId] ? '重试执行' : '确认执行' }}</button>
                </footer>
              </article>
            </section>

            <div v-if="message.content && message.status !== 'generating'" class="message-utilities">
              <button type="button" @click="copyAnswer(message.content)">
                <el-icon><CopyDocument /></el-icon>复制
              </button>
              <button type="button" :disabled="generating" @click="regenerate(messageIndex)">
                <el-icon><Refresh /></el-icon>重新生成
              </button>
            </div>
          </template>
        </article>
      </div>
    </div>

    <div v-if="errorMessage" class="agent-error" role="status">
      <span>{{ errorMessage }}</span>
      <button type="button" aria-label="关闭错误" @click="errorMessage = ''"><el-icon><Close /></el-icon></button>
    </div>

    <footer class="agent-composer">
      <div class="composer-surface">
        <div v-if="currentNoteId && includeCurrentNote" class="context-chip">
          <span>当前页面</span>
          <strong>{{ currentNoteTitle ? displayNoteTitle(currentNoteTitle) : (currentNoteId != null ? `#${currentNoteId}` : '') }}</strong>
          <button type="button" aria-label="移除当前页面上下文" @click="includeCurrentNote = false">×</button>
        </div>
        <button
          v-else-if="currentNoteId"
          type="button"
          class="context-add"
          @click="includeCurrentNote = true"
        >添加当前页面上下文</button>
        <div class="composer-box">
          <textarea
            ref="composerRef"
            v-model="composer"
            rows="1"
            name="agent-message"
            aria-label="向知识库提问"
            autocomplete="off"
            placeholder="询问知识库，或让 Agent 创建和整理页面…"
            @input="resizeComposer"
            @keydown="onComposerKeydown"
          />
          <button
            v-if="generating"
            type="button"
            class="send-button stop-button"
            aria-label="停止生成"
            @click="stopGenerating"
          >■</button>
          <button
            v-else
            type="button"
            class="send-button"
            aria-label="发送消息"
            :disabled="!composer.trim()"
            @click="sendMessage()"
          >
            <el-icon><Promotion /></el-icon>
          </button>
        </div>
        <small class="composer-hint">Enter 发送 · Shift + Enter 换行</small>
      </div>
    </footer>
  </section>
</template>

<style scoped>
.agent-panel {
  position: relative;
  min-width: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--lb-surface);
  color: var(--lb-text);
}

.agent-header {
  min-height: var(--lb-panel-header-height);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 0 10px 0 12px;
  border-bottom: 1px solid var(--lb-border-light);
}

.agent-header__identity,
.agent-header__actions {
  min-width: 0;
  display: flex;
  align-items: center;
}

.agent-header__identity {
  gap: 7px;
}

.agent-mark {
  width: 18px;
  height: 18px;
  flex-shrink: 0;
  color: var(--lb-accent-strong);
  font-size: 18px;
}

.agent-title-wrap {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.agent-title {
  max-width: 150px;
  overflow: hidden;
  color: var(--lb-text-strong);
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.agent-title-wrap small {
  color: var(--lb-text-muted);
  font-size: 11px;
}

.agent-title-input {
  width: 150px;
  border: 0;
  border-bottom: 1px solid var(--lb-accent);
  outline: 0;
  background: transparent;
  color: var(--lb-text-strong);
  font: inherit;
  font-size: 13px;
  font-weight: 650;
}

.agent-header__actions {
  gap: 2px;
}

.agent-header__actions button,
.agent-more-menu summary,
.history-drawer header button,
.agent-error button {
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
}

.agent-header__actions button:hover,
.agent-more-menu summary:hover,
.history-drawer header button:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.agent-header__actions button:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.agent-more-menu {
  position: relative;
}

.agent-more-menu summary {
  list-style: none;
  cursor: pointer;
}

.agent-more-menu summary::-webkit-details-marker {
  display: none;
}

.agent-more-menu > div {
  position: absolute;
  z-index: 4;
  top: 34px;
  right: 0;
  width: 144px;
  display: grid;
  gap: 2px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  padding: 5px;
  box-shadow: var(--lb-shadow-popover);
  transform-origin: top right;
  animation: lb-menu-in var(--lb-motion-fast);
}

.agent-more-menu > div button {
  width: 100%;
  height: 34px;
  display: flex;
  justify-content: flex-start;
  gap: 8px;
  padding: 0 9px;
  font-size: 11px;
}

.agent-more-menu > div button.danger {
  color: var(--lb-danger);
}

.history-drawer {
  position: absolute;
  inset: var(--lb-panel-header-height) 0 0;
  z-index: 4;
  display: flex;
  flex-direction: column;
  background: var(--lb-surface);
}

.history-drawer > header {
  min-height: var(--lb-panel-header-height);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 12px 0 16px;
  border-bottom: 1px solid var(--lb-border);
}

.history-drawer > header > div {
  display: flex;
  flex-direction: column;
}

.history-drawer header strong {
  color: var(--lb-text-strong);
  font-size: 13px;
}

.history-drawer header small {
  color: var(--lb-text-muted);
  font-size: 12px;
}

.history-list {
  flex: 1;
  overflow: auto;
  padding: 8px;
}

.history-item {
  width: 100%;
  min-height: 48px;
  display: flex;
  align-items: center;
  gap: 8px;
  border-radius: var(--lb-radius-lg);
  background: transparent;
  padding: 0 8px 0 0;
}

.history-item:hover,
.history-item.active {
  background: var(--lb-surface-hover);
}

.history-item.active {
  box-shadow: inset 2px 0 0 var(--lb-accent);
}

.history-item__select {
  min-width: 0;
  min-height: 48px;
  flex: 1;
  display: flex;
  align-items: center;
  border: 0;
  background: transparent;
  padding: 7px 8px 7px 10px;
  text-align: left;
  cursor: pointer;
}

.history-item__main {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.history-item__main strong {
  overflow: hidden;
  color: var(--lb-text-strong);
  font-size: 12px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.history-item__main small {
  color: var(--lb-text-muted);
  font-size: 12px;
}

.history-item__delete {
  width: 30px;
  height: 30px;
  display: grid;
  flex-shrink: 0;
  place-items: center;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: transparent;
  cursor: pointer;
}

.history-item:hover .history-item__delete,
.history-item__delete:focus-visible {
  color: var(--lb-text-muted);
}

.history-item__delete:hover {
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
}

.history-more {
  width: 100%;
  height: 36px;
  border: 0;
  background: transparent;
  color: var(--lb-text-muted);
  font-size: 12px;
  cursor: pointer;
}

.agent-live {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
  clip-path: inset(50%);
  white-space: nowrap;
}

.history-empty {
  min-height: 120px;
  padding: 24px 12px;
}

.panel-load-error {
  min-height: 96px;
}

.panel-load-error--body {
  min-height: 100%;
}

.agent-body {
  min-height: 0;
  flex: 1;
  overflow: auto;
  overscroll-behavior: contain;
  padding: 14px 12px 20px;
}

.older-messages {
  display: block;
  margin: 0 auto 18px;
  border: 0;
  background: transparent;
  color: var(--lb-text-muted);
  font-size: 11px;
  cursor: pointer;
}

.agent-loading {
  height: 100%;
  min-height: 160px;
}

.agent-empty {
  min-height: 100%;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  justify-content: flex-start;
  padding: 48px 2px 24px;
}

.agent-empty__mark {
  width: 22px;
  height: 22px;
  margin-bottom: 14px;
  color: var(--lb-accent-strong);
  font-size: 22px;
}

.agent-empty h2 {
  margin: 0;
  color: var(--lb-text-strong);
  font-size: 18px;
  font-weight: 600;
  letter-spacing: -0.02em;
}

.agent-empty > p {
  max-width: 340px;
  margin: 7px 0 18px;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 1.7;
}

.agent-suggestions {
  width: 100%;
  display: grid;
  gap: 0;
}

.agent-suggestions button {
  min-height: 38px;
  display: flex;
  align-items: center;
  justify-content: flex-start;
  gap: 10px;
  border: 0;
  border-bottom: 1px solid var(--lb-border-light);
  border-radius: 0;
  background: transparent;
  padding: 0 4px;
  color: var(--lb-text);
  font-size: 12px;
  text-align: left;
  cursor: pointer;
}

.agent-suggestions button:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.message-list {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.agent-message {
  min-width: 0;
}

.agent-message--user {
  display: flex;
  justify-content: flex-end;
}

.user-message {
  max-width: min(92%, 34rem);
  border-radius: 14px 14px 4px 14px;
  background: var(--lb-surface-hover);
  border: 1px solid var(--lb-border-soft);
  padding: 10px 13px;
  color: var(--lb-text-strong);
  font-size: 13px;
  line-height: 1.65;
  white-space: pre-wrap;
  word-break: break-word;
}

.assistant-heading {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 8px;
  color: var(--lb-text-muted);
  font-size: 11px;
}

.assistant-heading > .el-icon {
  color: var(--lb-accent-strong);
  font-size: 14px;
}

.assistant-heading strong {
  color: var(--lb-text-strong);
  font-size: 11px;
  font-weight: 650;
  letter-spacing: 0.01em;
}

.assistant-heading small {
  margin-left: auto;
  color: var(--lb-text-faint);
  font-variant-numeric: tabular-nums;
}

.assistant-content {
  color: var(--lb-text-strong);
  font-size: 13px;
  line-height: 1.75;
  word-break: break-word;
}

.assistant-content :deep(p + p) {
  margin-top: 0.55em;
}

.agent-message--failed .assistant-content {
  color: var(--lb-danger);
}

.message-failure {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 8px;
  border: 1px solid color-mix(in srgb, var(--lb-danger) 22%, var(--lb-border));
  border-radius: var(--lb-radius-lg);
  background: var(--lb-danger-soft);
  padding: 8px 10px;
  color: var(--lb-danger);
  font-size: 11px;
}

.message-failure button {
  min-height: 32px;
  border: 0;
  border-radius: 6px;
  background: var(--lb-surface);
  padding: 0 10px;
  color: var(--lb-danger);
  cursor: pointer;
}

.stream-caret {
  width: 2px;
  height: 1.05em;
  display: inline-block;
  margin-left: 2px;
  border-radius: 1px;
  background: var(--lb-accent);
  vertical-align: -0.15em;
  animation: caret-blink 0.9s step-end infinite;
}

.tool-trace {
  margin: 0 0 12px;
}

.tool-trace__shell {
  border: 1px solid var(--lb-border-soft);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface-subtle);
  overflow: hidden;
}

.tool-trace__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  list-style: none;
  padding: 8px 10px;
  cursor: pointer;
  user-select: none;
}

.tool-trace__header::-webkit-details-marker {
  display: none;
}

.tool-trace__header::after {
  content: '';
  width: 6px;
  height: 6px;
  flex: 0 0 auto;
  border-right: 1.5px solid var(--lb-text-faint);
  border-bottom: 1.5px solid var(--lb-text-faint);
  transform: rotate(45deg);
  transition: transform var(--lb-motion-fast);
  opacity: 0.75;
}

.tool-trace__shell[open] > .tool-trace__header::after {
  transform: rotate(225deg);
  margin-top: 3px;
}

.tool-trace__title {
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8px;
}

.tool-trace__pulse {
  width: 7px;
  height: 7px;
  flex: 0 0 auto;
  border-radius: 50%;
  background: var(--lb-text-faint);
}

.tool-trace__pulse.is-active {
  background: var(--lb-accent);
  box-shadow: 0 0 0 3px var(--lb-accent-ring);
  animation: agent-pulse 0.9s ease-in-out infinite alternate;
}

.tool-trace__header strong {
  color: var(--lb-text-strong);
  font-size: 11px;
  font-weight: 600;
}

.tool-trace__header small {
  margin-left: auto;
  color: var(--lb-text-muted);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}

.tool-trace__list {
  margin: 0;
  padding: 0 10px 10px;
  list-style: none;
  border-top: 1px solid var(--lb-border-soft);
}

.tool-step {
  display: grid;
  grid-template-columns: 14px minmax(0, 1fr);
  gap: 8px;
  padding: 9px 0 2px;
}

.tool-step + .tool-step {
  border-top: 1px solid var(--lb-border-soft);
}

.tool-step__rail {
  display: flex;
  justify-content: center;
  padding-top: 5px;
}

.tool-step__dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--lb-green-text);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--lb-green-text) 12%, transparent);
}

.tool-step--running .tool-step__dot {
  background: var(--lb-accent);
  box-shadow: 0 0 0 3px var(--lb-accent-ring);
  animation: agent-pulse 0.8s ease-in-out infinite alternate;
}

.tool-step--failed .tool-step__dot {
  background: var(--lb-danger);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--lb-danger) 14%, transparent);
}

.tool-step--waiting_confirmation .tool-step__dot {
  background: var(--lb-yellow-text);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--lb-yellow-text) 14%, transparent);
}

.tool-step--cancelled .tool-step__dot,
.tool-step--expired .tool-step__dot {
  background: var(--lb-text-muted);
  box-shadow: none;
}

.tool-step__body {
  min-width: 0;
}

.tool-step__heading {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
}

.tool-step__heading strong {
  color: var(--lb-text);
  font-size: 12px;
  font-weight: 600;
}

.tool-step__heading small {
  flex: 0 0 auto;
  color: var(--lb-text-muted);
  font-size: 11px;
}

.tool-step--failed .tool-step__heading small {
  color: var(--lb-danger);
}

.tool-step--waiting_confirmation .tool-step__heading small {
  color: var(--lb-yellow-text);
}

.tool-step__body > p {
  display: -webkit-box;
  margin: 3px 0 0;
  overflow: hidden;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 1.5;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.tool-step__details {
  margin-top: 6px;
}

.tool-step__details > summary {
  width: max-content;
  color: var(--lb-text-muted);
  font-size: 11px;
  cursor: pointer;
}

.tool-step__details > summary:hover {
  color: var(--lb-text-strong);
}

.tool-step__details > div {
  margin-top: 6px;
}

.tool-step__details span {
  display: block;
  margin-bottom: 3px;
  color: var(--lb-text-muted);
  font-size: 11px;
  font-weight: 600;
}

.tool-step__details pre {
  max-height: 140px;
  margin: 0;
  overflow: auto;
  border: 1px solid var(--lb-border-soft);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface);
  padding: 7px 8px;
  color: var(--lb-text);
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 11px;
  line-height: 1.5;
  white-space: pre-wrap;
  word-break: break-word;
}

.message-sources {
  margin-top: 12px;
  border: 1px solid var(--lb-border-soft);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface-subtle);
  padding: 8px;
}

.message-sources > header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 5px;
}

.message-sources header strong,
.message-sources header small {
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 600;
}

.message-sources > button {
  width: 100%;
  display: flex;
  align-items: flex-start;
  gap: 9px;
  border: 0;
  border-radius: var(--lb-radius-lg);
  background: transparent;
  padding: 7px 6px;
  text-align: left;
  cursor: pointer;
}

.message-sources > button:hover {
  background: var(--lb-surface-hover);
}

.message-sources > button.unavailable {
  opacity: 0.58;
  cursor: not-allowed;
}

.message-sources > .source-toggle {
  justify-content: center;
  margin-top: 3px;
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 600;
}

.source-id {
  min-width: 27px;
  height: 22px;
  display: grid;
  place-items: center;
  border: 1px solid var(--lb-border);
  border-radius: 4px;
  color: var(--lb-accent-strong);
  font-size: 11px;
  font-weight: 700;
}

.source-copy {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.source-copy strong {
  color: var(--lb-text-strong);
  font-size: 11px;
  font-weight: 620;
}

.source-copy small {
  display: -webkit-box;
  overflow: hidden;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 1.45;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.message-actions {
  margin-top: 14px;
}

.action-card {
  border: 1px solid color-mix(in srgb, var(--lb-yellow-text) 18%, var(--lb-border));
  border-radius: var(--lb-radius-lg);
  background: linear-gradient(180deg, color-mix(in srgb, var(--lb-yellow-bg) 88%, #fff), var(--lb-yellow-bg));
  padding: 11px 12px;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.45);
}

.action-card--embedded {
  margin-top: 9px;
}

.action-card--expired {
  border-color: var(--lb-border);
  background: var(--lb-surface-subtle);
  box-shadow: none;
  opacity: 0.78;
}

.action-card--expired .action-card__eyebrow {
  color: var(--lb-text-muted);
}

.action-card__eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--lb-yellow-text);
  font-size: 10px;
  font-weight: 650;
  letter-spacing: 0.06em;
  text-transform: uppercase;
}

.action-card h3 {
  margin: 6px 0 2px;
  color: var(--lb-text-strong);
  font-size: 13px;
  font-weight: 650;
  letter-spacing: -0.01em;
}

.action-card__target {
  margin: 0;
  color: var(--lb-text-muted);
  font-size: 11px;
}

.action-card blockquote {
  margin: 9px 0 0;
  border-left: 2px solid color-mix(in srgb, var(--lb-yellow-text) 35%, transparent);
  padding-left: 8px;
  color: var(--lb-text);
  font-size: 12px;
  line-height: 1.55;
}

.action-card__error {
  margin: 8px 0 0;
  color: var(--lb-danger);
  font-size: 12px;
  line-height: 1.5;
}

.action-card footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 12px;
}

.action-card footer button {
  min-height: 32px;
  border: 0;
  border-radius: var(--lb-radius-md);
  padding: 0 12px;
  font-size: 12px;
  font-weight: 550;
  cursor: pointer;
  transition: background var(--lb-motion-fast), opacity var(--lb-motion-fast);
}

.action-secondary {
  background: color-mix(in srgb, var(--lb-surface) 82%, transparent);
  color: var(--lb-text);
  border: 1px solid var(--lb-border-soft) !important;
}

.action-secondary:hover:not(:disabled) {
  background: var(--lb-surface);
}

.action-primary {
  background: var(--lb-text-strong);
  color: #fff;
}

.action-primary:hover:not(:disabled) {
  background: #1f2427;
}

.action-card footer button:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.message-utilities {
  display: flex;
  gap: 2px;
  margin-top: 8px;
  opacity: 0;
  transition: opacity var(--lb-motion-fast);
}

.agent-message:hover .message-utilities,
.message-utilities:focus-within {
  opacity: 1;
}

.message-utilities button {
  min-height: 30px;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  padding: 0 7px;
  color: var(--lb-text-muted);
  font-size: 12px;
  cursor: pointer;
}

.message-utilities button:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

@media (hover: none) {
  .message-utilities {
    opacity: 1;
  }
}

.agent-error {
  min-height: 36px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin: 0 12px 8px;
  border: 1px solid var(--lb-danger-soft);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-danger-soft);
  padding-left: 10px;
  color: var(--lb-danger);
  font-size: 11px;
}

.agent-composer {
  flex-shrink: 0;
  padding: 8px 12px 12px;
  border-top: 0;
  background: var(--lb-surface);
}

.composer-surface {
  border: 1px solid var(--lb-border-medium);
  border-radius: 12px;
  background: var(--lb-surface);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
  transition:
    border-color var(--lb-motion-fast),
    box-shadow var(--lb-motion-fast);
}

.composer-surface:focus-within {
  border-color: color-mix(in srgb, var(--lb-accent) 42%, var(--lb-border));
  box-shadow: 0 0 0 3px var(--lb-accent-ring);
}

.context-chip {
  max-width: 100%;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin: 0 8px;
  border: 0;
  border-bottom: 1px solid var(--lb-border-light);
  border-radius: 0;
  background: transparent;
  padding: 6px 2px 5px;
  color: var(--lb-text-muted);
  font-size: 11px;
}

.context-chip strong {
  max-width: 180px;
  overflow: hidden;
  color: var(--lb-text);
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.context-chip button {
  width: 18px;
  height: 18px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 4px;
  background: transparent;
  padding: 0;
  color: var(--lb-text-muted);
  cursor: pointer;
}

.context-chip button:hover,
.context-chip button:focus-visible {
  outline: 0;
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.context-add {
  width: calc(100% - 20px);
  display: block;
  margin: 0 10px;
  border: 0;
  border-bottom: 1px solid var(--lb-border-light);
  background: transparent;
  padding: 6px 0 5px;
  color: var(--lb-text-muted);
  font-size: 12px;
  cursor: pointer;
}

.context-add:hover,
.context-add:focus-visible {
  outline: 0;
  color: var(--lb-accent-strong);
  text-decoration: underline;
}

.composer-box {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  border: 0;
  border-radius: 0;
  background: var(--lb-surface);
  padding: 9px 8px 7px 10px;
}

.composer-box textarea {
  min-width: 0;
  min-height: 24px;
  max-height: 120px;
  flex: 1;
  resize: none;
  overflow-y: auto;
  border: 0;
  outline: 0;
  background: transparent;
  color: var(--lb-text-strong);
  font: inherit;
  font-size: 13px;
  line-height: 1.55;
}

.send-button {
  width: 32px;
  height: 32px;
  display: grid;
  flex-shrink: 0;
  place-items: center;
  border: 0;
  border-radius: 999px;
  background: var(--lb-text-strong);
  color: #fff;
  cursor: pointer;
  transition: background var(--lb-motion-fast), opacity var(--lb-motion-fast), transform var(--lb-motion-fast);
}

.send-button:hover:not(:disabled) {
  background: #1f2427;
}

.send-button:active:not(:disabled) {
  transform: scale(0.96);
}

.send-button:disabled {
  opacity: 0.28;
  cursor: not-allowed;
}

.stop-button {
  background: var(--lb-danger);
  font-size: 10px;
  letter-spacing: 0;
}

.stop-button:hover:not(:disabled) {
  background: color-mix(in srgb, var(--lb-danger) 88%, #000);
}

.composer-hint {
  display: block;
  min-height: 14px;
  padding: 0 8px 5px;
  color: var(--lb-text-faint, var(--lb-text-muted));
  font-size: 11px;
  text-align: right;
  opacity: 0;
  transition: opacity var(--lb-motion-fast);
}

.composer-surface:focus-within .composer-hint {
  opacity: 1;
}

.history-drawer-enter-active,
.history-drawer-leave-active {
  transition: transform var(--lb-motion-fast), opacity var(--lb-motion-fast);
}

.history-drawer-enter-from,
.history-drawer-leave-to {
  opacity: 0;
  transform: translateX(18px);
}

@keyframes agent-pulse {
  from { opacity: 0.28; transform: translateY(1px); }
  to { opacity: 1; transform: translateY(-1px); }
}

@keyframes caret-blink {
  50% { opacity: 0; }
}

@media (max-width: 768px) {
  .agent-panel {
    position: fixed;
    inset: 0;
    z-index: var(--lb-z-modal);
    border-left: 0;
  }

  .agent-title {
    max-width: 42vw;
  }

  .agent-body {
    padding: 16px 14px 24px;
  }

  .composer-box textarea {
    font-size: 16px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .lb-loading-dots > span,
  .stream-caret,
  .tool-step--running .tool-step__dot {
    animation: none;
  }
}
</style>
