<script setup lang="ts">
import TextDiff from './TextDiff.vue'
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
import {
  actionTarget,
  actionTitle,
  formatAgentError,
  isActionExpired,
  mergeSources,
  parseAction,
  parseMetadata,
  parseSources,
  summarizeToolResult,
  toolLabel,
  toolStatusLabel,
  type AgentSource,
  type ToolStep,
} from '@/utils/agentMessage'
import { useChatScrollPin } from '@/composables/useChatScrollPin'
import AgentHistoryDrawer from '@/components/agent/AgentHistoryDrawer.vue'
import AgentComposer from '@/components/agent/AgentComposer.vue'
import AgentMarkdown from '@/components/AgentMarkdown.vue'
import { createId } from '@/utils/id'

const props = withDefaults(defineProps<{
  modelValue: boolean
  currentNoteId?: number | null
  currentNoteTitle?: string | null
  unavailableNoteIds?: number[]
  /** A question handed over from search; `seq` lets the same text fire twice. */
  promptRequest?: { text: string; seq: number } | null
}>(), {
  currentNoteId: null,
  currentNoteTitle: null,
  unavailableNoteIds: () => [],
  promptRequest: null,
})

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'open-note', noteId: number): void
  (e: 'toggle-fullscreen'): void
}>()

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
/** Local id prefix for messages that came from the server and so have a row. */
const SERVER_MESSAGE_PREFIX = 'server-'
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
const handledPromptSeq = ref(0)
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
const composerComponentRef = ref<{ focus: () => void; resizeComposer: () => void } | null>(null)
let abortController: AbortController | null = null
// Streaming buffers: answer chunks arrive per token, so accumulate them and flush
// once per frame. Re-parsing the whole answer on every token is O(n²) in the
// answer length and each write re-renders the transcript.
let pendingAnswerDelta = ''
let answerDeltaTarget: ChatMessage | null = null
let answerDeltaFrame: number | null = null
let scrollFrame: number | null = null
const {
  chatBodyRef,
  pinThreadToBottom,
  ensureChatBodyObserver,
  scrollToBottom,
  resetPinState,
  cleanup: cleanupChatScrollPin,
} = useChatScrollPin({ isGenerating: () => generating.value })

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
// 生成中/失败时显示为弱化状态行；完成或空闲时仅保留给屏幕阅读器，
// 避免一条永久的"回答已完成"裸文本悬在对话区顶部像页面标题。
const liveAnnouncementVisible = computed(() =>
  generating.value || [...messages.value].reverse().find((message) => message.role === 'assistant')?.status === 'failed')

watch(
  () => props.modelValue,
  (open) => {
    if (!open) {
      // Closing the panel must never leave a stuck generating lock behind.
      resetAgentRuntime()
      resetPinState()
      return
    }
    void (async () => {
      // Re-open should always accept new input even if a previous stream hung.
      resetAgentRuntime()
      await initialize()
      await nextTick()
      ensureChatBodyObserver()
      // Open should land on latest messages/composer without manual scrolling.
      pinThreadToBottom()
      composerComponentRef.value?.focus()
      composerComponentRef.value?.resizeComposer()
      pinThreadToBottom()
      await runPromptRequest()
    })()
  },
)

// A question can arrive while the panel is already open (search is reachable from
// the command palette), so the request needs its own watcher as well.
watch(
  () => props.promptRequest,
  (request) => {
    if (!request || !props.modelValue) return
    void (async () => {
      if (!initialized.value) await initialize()
      await nextTick()
      await runPromptRequest()
    })()
  },
)

async function runPromptRequest() {
  const request = props.promptRequest
  if (!request || request.seq <= handledPromptSeq.value) return
  // Claimed synchronously so the open watcher and this one cannot both send it.
  handledPromptSeq.value = request.seq
  await sendMessage(request.text)
}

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
  resetAgentRuntime()
  if (scrollFrame != null) {
    window.cancelAnimationFrame(scrollFrame)
    scrollFrame = null
  }
  cleanupChatScrollPin()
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
    id: `${SERVER_MESSAGE_PREFIX}${record.id}`,
    role: record.role as 'user' | 'assistant',
    content: interrupted && !record.content ? '上次生成未正常完成。' : record.content,
    status: interrupted ? 'failed' : record.status,
    tools: metadata.tools,
    sources: metadata.sources,
    actions: metadata.actions,
  })
}

async function createConversation() {
  if (generating.value) {
    errorMessage.value = '上一次回答仍在进行中，请先停止或等待完成'
    return
  }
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
    composerComponentRef.value?.focus()
  } catch (error) {
    errorMessage.value = formatAgentError(error, '新建对话失败，请重试')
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

async function sendMessage(
  raw?: string,
  options: { retry?: boolean; retryMessageId?: number | null } = {},
) {
  const query = (raw ?? composer.value).trim()
  const retry = Boolean(options.retry)
  if (!query) return
  if (generating.value) {
    // Never silently ignore input: stuck locks previously looked like "create failed" with no Network traffic.
    errorMessage.value = '上一次回答仍在进行中，请先点停止或等待完成'
    return
  }
  errorMessage.value = ''
  composer.value = ''
  generating.value = true
  composerComponentRef.value?.resizeComposer()
  let assistantMessage: ChatMessage | null = null
  let createdConversation = false

  try {
    if (currentConversationId.value == null) {
      const created = await createAgentConversation(query.slice(0, 48))
      conversations.value = [created, ...conversations.value]
      conversationTotal.value += 1
      currentConversationId.value = created.id
      createdConversation = true
    }

    // A retry replaces the previous answer: the question is already in the thread
    // (and in the conversation history), so only a fresh answer bubble is added.
    if (!retry) {
      const userMessage = reactive<ChatMessage>({
        id: createId(),
        role: 'user',
        content: query,
        status: 'completed',
        tools: [],
        sources: [],
        actions: [],
      })
      messages.value.push(userMessage)
    }
    assistantMessage = reactive<ChatMessage>({
      id: createId(),
      role: 'assistant',
      content: '',
      status: 'generating',
      tools: [],
      sources: [],
      actions: [],
    })
    messages.value.push(assistantMessage)
    messageTotal.value += retry ? 1 : 2
    const controller = new AbortController()
    abortController = controller
    scrollToBottom(true)
    // Hold the reactive proxy so answer_delta / tool updates re-render during SSE.
    const streamMessage = assistantMessage

    const resolvedId = await streamAgentChat(
      query,
      currentConversationId.value,
      includeCurrentNote.value ? props.currentNoteId ?? null : null,
      (event) => {
        // A closed panel or a stop click aborts the transport; late frames must not
        // resurrect the bubble into "generating".
        if (controller.signal.aborted) return
        handleAgentEvent(event, streamMessage)
      },
      controller.signal,
      { retry, retryMessageId: options.retryMessageId ?? null },
    )
    if (resolvedId != null) currentConversationId.value = resolvedId
    flushAnswerDelta()
    if (assistantMessage.status === 'generating') {
      assistantMessage.status = 'completed'
    }
    if (assistantMessage.status === 'failed') {
      if (!composer.value) composer.value = query
      composerComponentRef.value?.resizeComposer()
    } else {
      touchCurrentConversation(query)
    }
  } catch (error) {
    flushAnswerDelta()
    if ((error as Error)?.name === 'AbortError') {
      if (assistantMessage) {
        assistantMessage.status = 'cancelled'
        assistantMessage.content ||= '已停止生成。'
      }
    } else {
      if (assistantMessage) assistantMessage.status = 'failed'
      if (!composer.value) composer.value = query
      errorMessage.value = assistantMessage
        ? formatAgentError(error, 'AI 助手暂时不可用，请重试')
        : formatAgentError(
          error,
          createdConversation ? '对话已创建，但发送失败，请重试' : '新对话创建失败，请重试',
        )
      composerComponentRef.value?.resizeComposer()
    }
  } finally {
    flushAnswerDelta()
    generating.value = false
    abortController = null
    scrollToBottom(false)
  }
}

/** Coalesce scroll writes: streaming used to lay out three times per token. */
function scheduleStreamScroll() {
  if (scrollFrame != null) return
  scrollFrame = window.requestAnimationFrame(() => {
    scrollFrame = null
    scrollToBottom(false)
  })
}

function queueAnswerDelta(message: ChatMessage, chunk: string) {
  if (!chunk) return
  if (answerDeltaTarget && answerDeltaTarget !== message) flushAnswerDelta()
  answerDeltaTarget = message
  pendingAnswerDelta += chunk
  if (answerDeltaFrame != null) return
  answerDeltaFrame = window.requestAnimationFrame(() => {
    answerDeltaFrame = null
    flushAnswerDelta()
  })
}

function flushAnswerDelta() {
  if (answerDeltaFrame != null) {
    window.cancelAnimationFrame(answerDeltaFrame)
    answerDeltaFrame = null
  }
  const message = answerDeltaTarget
  const chunk = pendingAnswerDelta
  pendingAnswerDelta = ''
  answerDeltaTarget = null
  if (!message || !chunk) return
  message.content = `${message.content || ''}${chunk}`
  scheduleStreamScroll()
}

/** Drop un-flushed text when a run is being torn down. */
function discardAnswerDelta() {
  if (answerDeltaFrame != null) {
    window.cancelAnimationFrame(answerDeltaFrame)
    answerDeltaFrame = null
  }
  pendingAnswerDelta = ''
  answerDeltaTarget = null
}

function handleAgentEvent(event: AgentEvent, message: ChatMessage) {
  // Order matters: a tool round clears speculative prose, and `answer` replaces
  // the streamed text, so buffered deltas must land before either happens.
  if (event.type !== 'answer_delta') flushAnswerDelta()
  switch (event.type) {
    case 'conversation_id':
    case 'session_id': {
      const id = Number(event.data)
      if (Number.isFinite(id)) currentConversationId.value = id
      break
    }
    case 'thinking':
      message.tools.push(reactive({
        id: event.id || `thinking-${createId()}`,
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
        id: event.id || createId(),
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
      message.status = 'generating'
      queueAnswerDelta(message, event.data || '')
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
  // Each flushed delta already schedules one scroll; only structural events add
  // their own, and all of them collapse into a single rAF.
  if (event.type !== 'answer_delta') scheduleStreamScroll()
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
  // Ensure UI unlocks even if the aborted fetch never settles promptly.
  generating.value = false
}

function resetAgentRuntime() {
  abortController?.abort()
  abortController = null
  generating.value = false
  discardAnswerDelta()
  // Closing the panel aborts the transport, but the in-memory bubble kept its
  // "generating" status: reopening showed a blinking "正在生成" forever.
  for (const message of messages.value) {
    if (message.status !== 'generating') continue
    message.status = 'cancelled'
    message.content ||= '已停止生成。'
  }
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

function actionsForTool(message: ChatMessage, toolCallId: string) {
  return message.actions.filter((action) => action.toolCallId === toolCallId)
}

function unmatchedActions(message: ChatMessage) {
  const toolIds = new Set(message.tools.map((step) => step.id))
  return message.actions.filter((action) => !action.toolCallId || !toolIds.has(action.toolCallId))
}

function toolTraceLabel(message: ChatMessage) {
  if (message.tools.some((step) => step.status === 'running')) return 'Agent 正在执行'
  if (message.tools.some((step) => step.status === 'waiting_confirmation')) return '等待你的确认'
  if (message.tools.some((step) => step.status === 'failed')) return '部分步骤失败'
  return '执行过程'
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

async function copyAnswer(content: string) {
  await copyText(content)
  ElMessage.success('回答已复制')
}

function regenerate(messageIndex: number) {
  if (generating.value) return
  const target = messages.value[messageIndex]
  if (!target || target.role !== 'assistant') return
  const previousUser = [...messages.value.slice(0, messageIndex)].reverse()
    .find((message) => message.role === 'user')
  if (!previousUser) return

  // Only the trailing answer can be swapped in place. Regenerating an older one
  // is a fresh turn on the same question and keeps its place at the end.
  if (messageIndex !== messages.value.length - 1) {
    void sendMessage(previousUser.content)
    return
  }

  const serverId = target.id.startsWith(SERVER_MESSAGE_PREFIX)
    ? Number(target.id.slice(SERVER_MESSAGE_PREFIX.length))
    : Number.NaN
  // Drop the failed/stale answer locally; the server deletes its row too, so the
  // question is not stored twice and the new answer lands where the old one was.
  messages.value.splice(messageIndex, 1)
  messageTotal.value = Math.max(0, messageTotal.value - 1)
  void sendMessage(previousUser.content, {
    retry: true,
    retryMessageId: Number.isFinite(serverId) ? serverId : null,
  })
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

    <AgentHistoryDrawer
      :open="historyOpen"
      :conversations="conversations"
      :current-conversation-id="currentConversationId"
      :conversation-total="conversationTotal"
      :loading="conversationsLoading"
      :error="conversationsError"
      :has-more="hasMoreConversations"
      @close="historyOpen = false"
      @select="selectConversation"
      @remove="removeConversation"
      @load-more="loadMoreConversations"
      @retry="retryConversations"
    />

    <div
      class="agent-live"
      :class="{ 'agent-live--visible': liveAnnouncementVisible }"
      role="status"
      aria-live="polite"
    >{{ liveAnnouncement }}</div>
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
                        <TextDiff v-if="action.type === 'update_note' && action.baseContentMd != null && action.contentMd != null" :before="action.baseContentMd" :after="action.contentMd" after-label="Agent 提议" />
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
                        <TextDiff v-if="action.type === 'update_note' && action.baseContentMd != null && action.contentMd != null" :before="action.baseContentMd" :after="action.contentMd" after-label="Agent 提议" />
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

    <AgentComposer
      ref="composerComponentRef"
      v-model="composer"
      v-model:include-current-note="includeCurrentNote"
      :generating="generating"
      :current-note-id="props.currentNoteId"
      :current-note-title="props.currentNoteTitle"
      @send="sendMessage()"
      @stop="stopGenerating"
    />
  </section>
</template>

<style scoped>
.agent-live {
  /* Screen-reader-only by default: a permanent "回答已完成" line reads as a page title. */
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}

.agent-live--visible {
  position: static;
  width: auto;
  height: auto;
  clip-path: none;
  white-space: normal;
  padding: 10px 16px 0;
  font-size: 12px;
  color: var(--lb-text-faint, #9ca3af);
}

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
  color: var(--lb-text-muted);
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
.agent-more-menu summary:hover {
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
  color: var(--lb-text-muted);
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
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface-hover);
  border: 1px solid var(--lb-border-soft);
  padding: 10px 13px;
  color: var(--lb-text-strong);
  font-size: 13.5px;
  line-height: 1.75;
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
  color: var(--lb-text-muted);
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
  font-size: 13.5px;
  line-height: 1.8;
  word-break: break-word;
}

.assistant-content :deep(p + p) {
  margin-top: 0.8em;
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
  border-radius: var(--lb-radius-md);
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
  border-radius: var(--lb-radius-sm);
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
  background: var(--lb-yellow-bg);
  padding: 11px 12px;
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
  background: var(--lb-inverse-bg);
  color: var(--lb-inverse-text);
}

.action-primary:hover:not(:disabled) {
  background: color-mix(in srgb, var(--lb-inverse-bg) 86%, var(--lb-inverse-text));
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
  border-radius: var(--lb-radius-md);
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
