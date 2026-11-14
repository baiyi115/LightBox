<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import {
  ArrowRight,
  Clock,
  Copy,
  Ellipsis,
  Maximize2,
  MessageCircle,
  Pencil,
  Plus,
  RefreshCw,
  Trash2,
  X,
} from '@lucide/vue'
import { toast } from '@/utils/toast'
import { isComposingKey } from '@/utils/keyboard'
import {
  approveAgentAction,
  createAgentConversation,
  deleteAgentConversation,
  listAgentConversations,
  listAgentMessages,
  getAgentRecovery,
  getAgentEventPage,
  rejectAgentAction,
  streamAgentChat,
  updateAgentConversation,
  type AgentActionRequest,
  type AgentConversation,
  type AgentEvent,
  type AgentMessageRecord,
  type AgentRecoverySnapshot,
} from '@/api/agent'
import { confirmAction } from '@/composables/useConfirm'
import { useDetailsDismiss } from '@/composables/useDetailsDismiss'
import { copyText } from '@/utils/clipboard'
import { AUTH_EXPIRED_EVENT, isHttpStatus } from '@/api/http'
import { isRunActive, recoverAgentRun } from '@/utils/agentRecovery'
import {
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
import AgentActionCard from '@/components/agent/AgentActionCard.vue'
import AgentHistoryDrawer from '@/components/agent/AgentHistoryDrawer.vue'
import AgentComposer from '@/components/agent/AgentComposer.vue'
import AgentMarkdown from '@/components/AgentMarkdown.vue'
import AgentCitationDialog from '@/components/agent/AgentCitationDialog.vue'
import { findCitation } from '@/utils/agentCitation'
import { createId } from '@/utils/id'

const props = withDefaults(
  defineProps<{
    modelValue: boolean
    currentNoteId?: number | null
    currentNoteTitle?: string | null
    unavailableNoteIds?: number[]
    /** A question handed over from search; `seq` lets the same text fire twice. */
    promptRequest?: { text: string; seq: number } | null
  }>(),
  {
    currentNoteId: null,
    currentNoteTitle: null,
    unavailableNoteIds: () => [],
    promptRequest: null,
  },
)

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'open-note', noteId: number): void
  /** The agent committed a note create/update: the tree and lists are stale. */
  (e: 'note-changed', noteId: number): void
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
const recovering = ref(false)
const remoteActive = ref(false)
const recoveryNote = ref('')
let recoveryController: AbortController | null = null
let messageLoadController: AbortController | null = null
let viewEpoch = 0
const errorMessage = ref('')
const actionBusy = ref<Record<string, boolean>>({})
const actionErrors = ref<Record<string, string>>({})
const renaming = ref(false)
const renameSaving = ref(false)
const renameCancelled = ref(false)
const moreMenuRef = ref<HTMLDetailsElement | null>(null)
const { close: closeMoreMenu } = useDetailsDismiss(moreMenuRef)

/** Inline handlers with two statements are not valid Vue expressions after formatting. */
function runFromMoreMenu(action: () => void) {
  closeMoreMenu()
  action()
}
const expandedSources = ref<Set<string>>(new Set())
const selectedCitation = ref<AgentSource | null>(null)
/** Tool traces start collapsed: a run can log 150+ steps and a full list buries the answer. */
const expandedTraces = ref<Set<string>>(new Set())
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

const currentConversation = computed(
  () => conversations.value.find((item) => item.id === currentConversationId.value) || null,
)
const currentTitle = computed(() => currentConversation.value?.title || '新对话')
const hasOlderMessages = computed(() => messages.value.length < messageTotal.value)
const hasMoreConversations = computed(() => conversations.value.length < conversationTotal.value)
const suggestions = computed(() =>
  props.currentNoteId
    ? ['总结当前笔记', '查找与当前笔记相关的页面', '改进当前笔记的结构']
    : ['搜索我的 Java 笔记', '总结最近更新的内容', '帮我整理知识库'],
)
const liveAnnouncement = computed(() => {
  if (generating.value) return 'LightBox AI 正在生成回答'
  const latestAssistant = [...messages.value].reverse().find((message) => message.role === 'assistant')
  if (latestAssistant?.status === 'failed') return 'LightBox AI 回答失败，可以重试'
  if (latestAssistant?.status === 'cancelled') return 'LightBox AI 已停止生成'
  return latestAssistant?.status === 'completed' ? 'LightBox AI 回答已完成' : ''
})
// 生成中/失败时显示为弱化状态行；完成或空闲时仅保留给屏幕阅读器，
// 避免一条永久的"回答已完成"裸文本悬在对话区顶部像页面标题。
const liveAnnouncementVisible = computed(
  () =>
    generating.value ||
    [...messages.value].reverse().find((message) => message.role === 'assistant')?.status === 'failed',
)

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

watch(
  () => props.currentNoteId,
  () => {
    includeCurrentNote.value = true
  },
)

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
  window.addEventListener('online', resumeRecovery)
  window.addEventListener(AUTH_EXPIRED_EVENT, resetAgentRuntime)
  if (props.modelValue) {
    void (async () => {
      await initialize()
      ensureChatBodyObserver()
      pinThreadToBottom()
    })()
  }
})

onBeforeUnmount(() => {
  window.removeEventListener('online', resumeRecovery)
  window.removeEventListener(AUTH_EXPIRED_EVENT, resetAgentRuntime)
  resetAgentRuntime()
  if (scrollFrame != null) {
    window.cancelAnimationFrame(scrollFrame)
    scrollFrame = null
  }
  cleanupChatScrollPin()
})

async function initialize() {
  if (initialized.value) {
    if (currentConversationId.value != null) await loadMessages(currentConversationId.value, true)
    ensureChatBodyObserver()
    pinThreadToBottom()
    return
  }
  initialized.value = true
  await loadConversations(true)
  const storedExists =
    currentConversationId.value != null && conversations.value.some((item) => item.id === currentConversationId.value)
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
  if (!reset && (messagesLoading.value || loadingOlder.value)) return
  if (reset) {
    messageLoadController?.abort()
    cancelRecovery()
  }
  const controller = new AbortController()
  messageLoadController = controller
  const epoch = viewEpoch
  const valid = () =>
    !controller.signal.aborted && epoch === viewEpoch && currentConversationId.value === conversationId
  if (reset) {
    messagesLoading.value = true
    messagesError.value = ''
    messagePage.value = 1
    messages.value = []
    expandedTraces.value = new Set()
  } else {
    loadingOlder.value = true
    messagesError.value = ''
  }
  const body = chatBodyRef.value
  const previousHeight = body?.scrollHeight || 0
  try {
    const page = await listAgentMessages(conversationId, messagePage.value, 50, controller.signal)
    if (!valid()) return
    const loaded = page.records.filter((item) => item.role === 'user' || item.role === 'assistant').map(toChatMessage)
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
    if (!valid()) return
    messagesError.value = '消息记录加载失败'
    if (!reset) messagePage.value = Math.max(1, messagePage.value - 1)
  } finally {
    if (valid()) {
      messagesLoading.value = false
      loadingOlder.value = false
      if (reset && !messagesError.value) void startRecovery(conversationId)
    }
  }
}

function cancelRecovery() {
  recoveryController?.abort()
  recoveryController = null
  recovering.value = false
}

function resumeRecovery() {
  if (!props.modelValue || generating.value || currentConversationId.value == null) return
  void startRecovery(currentConversationId.value)
}

async function startRecovery(conversationId: number) {
  cancelRecovery()
  discardAnswerDelta()
  const controller = new AbortController()
  recoveryController = controller
  const epoch = viewEpoch
  const valid = () =>
    !controller.signal.aborted &&
    epoch === viewEpoch &&
    props.modelValue &&
    currentConversationId.value === conversationId
  recovering.value = true
  recoveryNote.value = '正在核对已保存的任务状态，不会重新执行任务。'
  let target: ChatMessage | undefined
  const latest = { snapshot: null as AgentRecoverySnapshot | null }
  const reconcile = async (snapshot: AgentRecoverySnapshot) => {
    const page = await listAgentMessages(conversationId, 1, 50, controller.signal)
    if (!valid()) return
    const loaded = page.records.filter((item) => item.role !== 'tool').map(toChatMessage)
    for (const message of loaded) {
      const previous = messages.value.find((item) => item.id === message.id)
      if (previous) message.sources = mergeSources(previous.sources, message.sources)
    }
    const loadedIds = new Set(loaded.map((message) => message.id))
    // Keep older server-backed pages; discard optimistic local bubbles and speculative deltas.
    const older = messages.value.filter(
      (message) => message.id.startsWith(SERVER_MESSAGE_PREFIX) && !loadedIds.has(message.id),
    )
    messages.value = [...older, ...loaded]
    messageTotal.value = page.total
    const run = snapshot.run
    const authoritative = messages.value.find(
      (message) => message.id === `${SERVER_MESSAGE_PREFIX}${run?.assistantMessageId}`,
    )
    if (authoritative) authoritative.actions = snapshot.pendingActions.map((action) => ({ ...action }))
    remoteActive.value = isRunActive(snapshot)
    errorMessage.value = ''
    recoveryNote.value =
      run?.status === 'WAITING_APPROVAL'
        ? '已恢复待确认操作，只有你点击确认才会执行。'
        : run?.status === 'FAILED'
          ? '上次任务已失败或被服务重启中断，没有自动重试。'
          : run?.status === 'CANCELLED'
            ? '上次任务已停止，没有重新执行。'
            : ''
    if (!snapshot.eventsComplete && run) recoveryNote.value += ' 过程记录可能不完整，当前显示已保存消息。'
  }
  try {
    const outcome = await recoverAgentRun({
      signal: controller.signal,
      snapshot: () => getAgentRecovery(conversationId, controller.signal),
      page: (runId, afterSeq, throughSeq) => getAgentEventPage(runId, afterSeq, throughSeq, controller.signal),
      onSnapshot: (snapshot, changedRun) => {
        if (!valid()) return
        latest.snapshot = snapshot
        remoteActive.value = isRunActive(snapshot)
        const run = snapshot.run
        if (run?.assistantMessageId != null) {
          const id = `${SERVER_MESSAGE_PREFIX}${run.assistantMessageId}`
          if (changedRun || !target) {
            target = messages.value.find((message) => message.id === id)
            if (!target) {
              target = reactive<ChatMessage>({
                id,
                role: 'assistant',
                content: '',
                status: 'generating',
                tools: [],
                sources: [],
                actions: [],
              })
              messages.value.push(target)
            }
            // Reconstruct this run from its durable events, not transient SSE text or old traces.
            if (isRunActive(snapshot)) target.content = ''
            target.tools = []
            // Keep registered history descriptors; replay merges by citationId below.
            target.actions = []
          }
          if (remoteActive.value) target.status = 'generating'
        }
        recoveryNote.value = remoteActive.value
          ? '原任务仍在运行，正在查询已保存进度；临时流式文字无法补回。'
          : run?.status === 'WAITING_APPROVAL'
            ? '已恢复待确认操作，只有你点击确认才会执行。'
            : run
              ? `任务状态：${run.status}，正在核对已保存消息。`
              : ''
        if (!snapshot.eventsComplete && run) recoveryNote.value += ' 过程记录可能不完整，以已保存消息为准。'
      },
      onEvent: (event) => {
        if (!valid() || !target) return
        // Conversation identity comes from the owned snapshot, never replayed session events.
        if (event.type === 'conversation_id' || event.type === 'session_id') return
        handleAgentEvent(event, target)
      },
      reconcile,
    })
    if (valid() && outcome === 'paused')
      recoveryNote.value = '已暂停自动查询，原任务状态尚未收敛；可刷新状态，不会重发任务。'
  } catch {
    if (valid()) {
      // Event retention/storage failure must not hide an available authoritative message.
      if (latest.snapshot) {
        try {
          await reconcile({ ...latest.snapshot, eventsComplete: false })
        } catch {
          // A total network failure leaves the current view intact and requires an explicit refresh.
        }
      }
      if (!valid()) return
      remoteActive.value = latest.snapshot ? isRunActive(latest.snapshot) : true
      recoveryNote.value = '过程补查未完成，已尝试读取保存的消息；可刷新状态，不会自动重发任务。'
    }
  } finally {
    if (valid()) recovering.value = false
  }
}

async function retryConversations() {
  await loadConversations(true)
  if (conversationsError.value) return
  if (
    currentConversationId.value == null ||
    !conversations.value.some((item) => item.id === currentConversationId.value)
  ) {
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
  return reactive({
    id: `${SERVER_MESSAGE_PREFIX}${record.id}`,
    role: record.role as 'user' | 'assistant',
    content: record.content,
    status: record.status,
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
    resetAgentRuntime()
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
  resetAgentRuntime()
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

// Enter and Escape belong to the IME while a candidate window is open; acting
// on them would save or discard the title mid-composition.
function onRenameKeydown(event: KeyboardEvent) {
  if (isComposingKey(event)) return
  if (event.key === 'Enter') {
    event.preventDefault()
    void saveRename()
  } else if (event.key === 'Escape') {
    event.preventDefault()
    event.stopPropagation()
    cancelRename()
  }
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
      resetAgentRuntime()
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

async function sendMessage(raw?: string, options: { retry?: boolean; retryMessageId?: number | null } = {}) {
  const query = (raw ?? composer.value).trim()
  const retry = Boolean(options.retry)
  if (!query) return
  if (generating.value) {
    // Never silently ignore input: stuck locks previously looked like "create failed" with no Network traffic.
    errorMessage.value = '上一次回答仍在进行中，请先点停止或等待完成'
    return
  }
  if (recovering.value || remoteActive.value || messagesLoading.value) {
    errorMessage.value = '正在核对上次任务状态，请等待或刷新状态；不会自动重发问题。'
    return
  }
  cancelRecovery()
  const epoch = viewEpoch
  errorMessage.value = ''
  composer.value = ''
  generating.value = true
  composerComponentRef.value?.resizeComposer()
  let assistantMessage: ChatMessage | null = null
  let createdConversation = false

  try {
    if (currentConversationId.value == null) {
      const created = await createAgentConversation(query.slice(0, 48))
      if (epoch !== viewEpoch) return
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
      includeCurrentNote.value ? (props.currentNoteId ?? null) : null,
      (event) => {
        // A closed panel or a stop click aborts the transport; late frames must not
        // resurrect the bubble into "generating".
        if (controller.signal.aborted || epoch !== viewEpoch) return
        handleAgentEvent(event, streamMessage)
      },
      controller.signal,
      { retry, retryMessageId: options.retryMessageId ?? null },
    )
    if (epoch !== viewEpoch) return
    if (resolvedId != null) currentConversationId.value = resolvedId
    flushAnswerDelta()
    // EOF is only a transport outcome. The recovery GET reconciles the stored message and run.
    if (assistantMessage.status === 'failed') {
      if (!composer.value) composer.value = query
      composerComponentRef.value?.resizeComposer()
    } else {
      touchCurrentConversation(query)
    }
  } catch (error) {
    if (epoch !== viewEpoch) return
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
        : formatAgentError(error, createdConversation ? '对话已创建，但发送失败，请重试' : '新对话创建失败，请重试')
      composerComponentRef.value?.resizeComposer()
    }
  } finally {
    if (epoch === viewEpoch) {
      flushAnswerDelta()
      generating.value = false
      abortController = null
      scrollToBottom(false)
      if (props.modelValue && currentConversationId.value != null) {
        void startRecovery(currentConversationId.value)
      }
    }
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
      message.tools.push(
        reactive({
          id: event.id || `thinking-${createId()}`,
          name: 'thinking',
          status: 'running' as const,
          summary: event.data,
        }),
      )
      break
    case 'tool_call':
      completeThinkingSteps(message)
      // A tool round supersedes any speculative prose streamed before tool_calls arrived.
      if (message.status === 'generating' && message.content) {
        message.content = ''
      }
      message.tools.push(
        reactive({
          id: event.id || createId(),
          name: event.name || 'unknown',
          status: 'running' as const,
          summary: toolLabel(event.name || 'unknown'),
          input: event.data,
        }),
      )
      break
    case 'tool_result': {
      const running = [...message.tools]
        .reverse()
        .find((step) => (event.id && step.id === event.id) || (step.name === event.name && step.status === 'running'))
      if (running) {
        const pendingAction = message.actions.find(
          (action) => action.toolCallId === running.id && !isActionExpired(action),
        )
        running.status = event.data.startsWith('Tool execution error')
          ? 'failed'
          : pendingAction
            ? 'waiting_confirmation'
            : 'completed'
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
      message.tools
        .filter((step) => step.status === 'running')
        .forEach((step) => {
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
  selectedCitation.value = null
  viewEpoch += 1
  cancelRecovery()
  messageLoadController?.abort()
  messageLoadController = null
  messagesLoading.value = false
  loadingOlder.value = false
  remoteActive.value = false
  recoveryNote.value = ''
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
    toast.success(action.type === 'create_note' ? '页面已创建' : '页面已更新')
    // The mutation happened server-side; let the workspace reload its tree and
    // list, otherwise a newly created page stays invisible until a refresh.
    emit('note-changed', result.noteId)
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
    toast.info('已取消 AI 操作')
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

function toolTraceLabel(message: ChatMessage) {
  if (message.tools.some((step) => step.status === 'waiting_confirmation')) return '等待你的确认'
  if (message.tools.some((step) => step.status === 'running')) return 'Agent 正在执行'
  // Between tool rounds the run is still alive even though no step is running.
  if (message.status === 'generating') return 'Agent 正在执行'
  if (message.tools.some((step) => step.status === 'failed')) return '部分步骤失败'
  return '执行过程'
}

function stepCount(message: ChatMessage) {
  return message.tools.filter((step) => step.name !== 'thinking').length || message.tools.length
}

/**
 * The one step worth showing collapsed. Prefers what the agent is doing right
 * now; a finished run shows nothing until the user expands the trace.
 */
function currentStep(message: ChatMessage): ToolStep | null {
  const running = [...message.tools].reverse().find((step) => step.status === 'running')
  if (running) return running
  const waiting = [...message.tools].reverse().find((step) => step.status === 'waiting_confirmation')
  if (waiting) return waiting
  if (message.status === 'failed') {
    const failed = [...message.tools].reverse().find((step) => step.status === 'failed')
    return failed ?? message.tools[message.tools.length - 1] ?? null
  }
  if (message.status === 'generating') return message.tools[message.tools.length - 1] ?? null
  return null
}

/**
 * Collapsed renders the step in flight, never the whole log. Confirmation steps
 * stay visible too: a multi-action run can be waiting on more than one, and the
 * trace should say so even though the approval cards sit at the end of the message.
 */
function visibleSteps(message: ChatMessage) {
  if (expandedTraces.value.has(message.id)) return message.tools
  const current = currentStep(message)
  return message.tools.filter((step) => step.status === 'waiting_confirmation' || step === current)
}

function toggleTrace(messageId: string) {
  const next = new Set(expandedTraces.value)
  if (next.has(messageId)) next.delete(messageId)
  else next.add(messageId)
  expandedTraces.value = next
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

function openReference(message: ChatMessage, citationId: string) {
  const source = findCitation(message.sources, citationId)
  if (source) selectedCitation.value = { ...source }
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
  conversations.value = conversations.value.map((item) => (item.id === updated.id ? updated : item))
}

function readStoredConversationId() {
  const raw = localStorage.getItem(CURRENT_CONVERSATION_KEY)
  const id = Number(raw)
  return Number.isFinite(id) && id > 0 ? id : null
}

async function copyAnswer(content: string) {
  await copyText(content)
  toast.success('回答已复制')
}

function regenerate(messageIndex: number) {
  if (generating.value || recovering.value || remoteActive.value) return
  const target = messages.value[messageIndex]
  if (!target || target.role !== 'assistant') return
  const previousUser = [...messages.value.slice(0, messageIndex)].reverse().find((message) => message.role === 'user')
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
        <MessageCircle class="agent-mark" :size="18" />
        <div class="agent-title-wrap">
          <input
            v-if="renaming"
            v-model="renameValue"
            class="agent-title-input"
            aria-label="对话标题"
            :disabled="renameSaving"
            @keydown="onRenameKeydown"
            @blur="saveRename"
          />
          <strong v-else class="agent-title" :title="currentTitle">{{ currentTitle }}</strong>
          <small v-if="generating">正在处理知识库</small>
        </div>
      </div>
      <div class="agent-header__actions lb-side-panel-actions">
        <button type="button" title="历史记录" aria-label="历史记录" @click="historyOpen = !historyOpen">
          <Clock :size="16" />
        </button>
        <button type="button" title="新对话" aria-label="新对话" @click="createConversation">
          <Plus :size="16" />
        </button>
        <details ref="moreMenuRef" class="agent-more-menu">
          <summary title="更多" aria-label="更多对话操作">
            <Ellipsis :size="16" />
          </summary>
          <div>
            <button type="button" :disabled="!currentConversation" @click="runFromMoreMenu(startRename)">
              <Pencil :size="15" />重命名
            </button>
            <button type="button" @click="runFromMoreMenu(() => emit('toggle-fullscreen'))">
              <Maximize2 :size="15" />切换全屏
            </button>
            <button
              type="button"
              class="danger"
              :disabled="!currentConversation"
              @click="runFromMoreMenu(() => currentConversation && removeConversation(currentConversation))"
            >
              <Trash2 :size="15" />删除对话
            </button>
          </div>
        </details>
        <button type="button" title="收起" aria-label="收起 Agent" @click="emit('update:modelValue', false)">
          <X :size="16" />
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
    >
      {{ liveAnnouncement }}
    </div>
    <div v-if="recoveryNote" class="agent-recovery" role="status">
      <span>{{ recoveryNote }}</span>
      <button type="button" :disabled="recovering || generating" @click="resumeRecovery">刷新状态</button>
    </div>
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
        <button type="button" class="lb-error-state__action lb-error-state__action--ghost" @click="retryMessages">
          重新加载
        </button>
      </div>

      <div v-else-if="!messages.length" class="agent-empty">
        <div class="agent-empty__intro">
          <MessageCircle class="agent-empty__mark" :size="20" />
          <h2>从你的知识库开始</h2>
          <p>我会先检索和读取笔记，再给出带来源的回答；写入操作始终需要你确认。</p>
        </div>
        <div class="agent-suggestions">
          <button v-for="suggestion in suggestions" :key="suggestion" type="button" @click="sendMessage(suggestion)">
            <span>{{ suggestion }}</span>
            <ArrowRight class="agent-suggestions__go" :size="13" />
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
              <MessageCircle :size="14" />
              <strong>LightBox AI</strong>
              <small v-if="message.status === 'generating'">正在生成</small>
              <small v-else-if="message.status === 'failed'">生成失败</small>
              <small v-else-if="message.status === 'cancelled'">已停止</small>
            </div>

            <section v-if="message.tools.length" class="tool-trace" aria-label="Agent 执行过程">
              <div class="tool-trace__shell" :class="{ 'is-expanded': expandedTraces.has(message.id) }">
                <button
                  type="button"
                  class="tool-trace__header"
                  :aria-expanded="expandedTraces.has(message.id)"
                  :title="expandedTraces.has(message.id) ? '收起执行步骤' : '查看全部执行步骤'"
                  @click="toggleTrace(message.id)"
                >
                  <span class="tool-trace__title">
                    <span
                      class="tool-trace__pulse"
                      :class="{ 'is-active': message.status === 'generating' }"
                      aria-hidden="true"
                    />
                    <strong>{{ toolTraceLabel(message) }}</strong>
                  </span>
                  <small>{{ stepCount(message) }} 步</small>
                </button>
                <ol
                  v-if="visibleSteps(message).length"
                  class="tool-trace__list"
                  :class="{ 'tool-trace__list--scroll': expandedTraces.has(message.id) }"
                >
                  <li
                    v-for="step in visibleSteps(message)"
                    :key="step.id"
                    class="tool-step"
                    :class="`tool-step--${step.status}`"
                  >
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
                    </div>
                  </li>
                </ol>
              </div>
            </section>

            <div class="assistant-content">
              <AgentMarkdown
                :content="message.content"
                :sources="message.sources"
                @open-citation="openReference(message, $event)"
              />
              <span v-if="message.status === 'generating'" class="stream-caret" />
            </div>

            <div v-if="message.status === 'failed'" class="message-failure" role="status">
              <span>这条回答没有完成。</span>
              <button type="button" :disabled="generating" @click="regenerate(messageIndex)">重试</button>
            </div>

            <section v-if="message.sources.length" class="message-sources" aria-label="引用证据">
              <header>
                <strong>引用证据</strong>
                <small>{{ message.sources.length }} 条</small>
              </header>
              <button
                v-for="source in visibleSources(message)"
                :key="source.citationId"
                type="button"
                title="从服务器核验引用证据"
                @click="openReference(message, source.citationId)"
              >
                <span class="source-id">{{ source.citationId }}</span>
                <span class="source-copy">
                  <strong>笔记 #{{ source.noteId }}</strong>
                  <small
                    >来源版本：{{ source.sourceVersion === undefined ? '未记录' : `v${source.sourceVersion}` }} ·
                    点击核验</small
                  >
                </span>
              </button>
              <button
                v-if="message.sources.length > 3"
                type="button"
                class="source-toggle"
                @click="toggleSources(message.id)"
              >
                {{ expandedSources.has(message.id) ? '收起引用' : `查看全部 ${message.sources.length} 条` }}
              </button>
            </section>

            <div v-if="message.content && message.status !== 'generating'" class="message-utilities">
              <button type="button" @click="copyAnswer(message.content)"><Copy :size="14" />复制</button>
              <button type="button" :disabled="generating" @click="regenerate(messageIndex)">
                <RefreshCw :size="14" />重新生成
              </button>
            </div>

            <!-- Everything the model asks the user to approve comes after the answer:
                 a confirmation card buried inside the execution trace reads as part
                 of the log and gets scrolled past. -->
            <section v-if="message.actions.length" class="message-actions">
              <AgentActionCard
                v-for="action in message.actions"
                :key="action.actionId"
                :action="action"
                :busy="actionBusy[action.actionId]"
                :error="actionErrors[action.actionId]"
                @approve="approveAction(action)"
                @reject="rejectAction(action)"
              />
            </section>
          </template>
        </article>
      </div>
    </div>

    <div v-if="errorMessage" class="agent-error" role="status">
      <span>{{ errorMessage }}</span>
      <button type="button" aria-label="关闭错误" @click="errorMessage = ''">
        <X :size="16" />
      </button>
    </div>

    <AgentCitationDialog
      v-if="selectedCitation"
      :key="selectedCitation.citationId"
      :source="selectedCitation"
      @close="selectedCitation = null"
      @open-note="emit('open-note', $event)"
    />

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
.agent-recovery {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 12px;
  margin: 4px 12px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  color: var(--lb-text-muted);
  font-size: 12px;
}
.agent-recovery span {
  flex: 1;
}
.agent-recovery button {
  flex-shrink: 0;
  white-space: nowrap;
  padding: 4px 8px;
}
.agent-recovery button:disabled {
  opacity: 0.5;
}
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
  font-size: 12px;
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
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-sm);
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
  top: 30px;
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
  font-size: 12px;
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
  font-size: 12px;
  cursor: pointer;
}

.agent-loading {
  height: 100%;
  min-height: 160px;
}

/* The empty state sits in the middle of the reading column instead of hugging
   the header: a top-anchored block leaves a long dead gap above the composer. */
.agent-empty {
  min-height: 100%;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 26px;
  padding: 24px 4px 72px;
}

.agent-empty__intro {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
}

.agent-empty__mark {
  width: 20px;
  height: 20px;
  margin-bottom: 12px;
  color: var(--lb-text-faint);
}

.agent-empty h2 {
  margin: 0;
  color: var(--lb-text-strong);
  font-size: 16px;
  font-weight: 600;
  letter-spacing: -0.01em;
}

.agent-empty__intro p {
  max-width: 320px;
  margin: 6px 0 0;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 1.65;
}

/* Suggestions read as a short menu of things you can ask, not as a stack of
   form fields: no borders, hover fill and a trailing arrow carry the affordance. */
.agent-suggestions {
  display: grid;
  gap: 2px;
  margin: 0 -6px;
}

.agent-suggestions button {
  min-height: 38px;
  display: grid;
  grid-template-columns: minmax(0, 1fr) 16px;
  align-items: center;
  gap: 9px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  padding: 0 6px;
  color: var(--lb-text);
  font: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;
  transition:
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast);
}

.agent-suggestions button:hover,
.agent-suggestions button:focus-visible {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

/* A resting arrow keeps the rows readable as actions; the sparkle icon repeated
   on every line read as decoration. It strengthens on hover. */
.agent-suggestions__go {
  color: var(--lb-text-faint);
  opacity: 0.5;
  transform: translateX(-2px);
  transition:
    opacity var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.agent-suggestions button:hover .agent-suggestions__go,
.agent-suggestions button:focus-visible .agent-suggestions__go {
  opacity: 1;
  transform: translateX(0);
}

/* A short panel clips the top of a centered block inside a scroll container. */
@media (max-height: 560px) {
  .agent-empty {
    justify-content: flex-start;
    padding-top: 32px;
    padding-bottom: 24px;
  }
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
  font-size: 13px;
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
  font-size: 12px;
}

.assistant-heading > svg {
  color: var(--lb-text-muted);
  font-size: 14px;
}

.assistant-heading strong {
  color: var(--lb-text-strong);
  font-size: 12px;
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
  font-size: 12px;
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
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  border: 0;
  background: transparent;
  padding: 8px 10px;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;
  user-select: none;
}

.tool-trace__header:hover {
  background: var(--lb-surface-hover);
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

.tool-trace__shell.is-expanded > .tool-trace__header::after {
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
  font-size: 12px;
  font-weight: 600;
}

.tool-trace__header small {
  margin-left: auto;
  color: var(--lb-text-muted);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.tool-trace__list {
  margin: 0;
  padding: 0 10px 10px;
  list-style: none;
  border-top: 1px solid var(--lb-border-soft);
}

/* Even opted-in, a 150-step run gets its own scroll area instead of pushing the answer away. */
.tool-trace__list--scroll {
  max-height: min(360px, 46vh);
  overflow: auto;
  overscroll-behavior: contain;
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
  font-size: 12px;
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
  font-size: 12px;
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
  font-size: 12px;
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
  font-size: 12px;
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
  font-size: 12px;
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
  font-size: 12px;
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
  display: grid;
  gap: 10px;
  margin-top: 14px;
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
  font-size: 12px;
}

@keyframes caret-blink {
  50% {
    opacity: 0;
  }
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
