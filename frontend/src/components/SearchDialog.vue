<script setup lang="ts">
import { ref, nextTick, watch, computed } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index'
import { ChatDotRound, Close, Search } from '@element-plus/icons-vue'
import {
  approveAgentAction,
  rejectAgentAction,
  streamAgentChat,
  type AgentActionRequest,
  type AgentEvent,
} from '@/api/agent'
import { searchNotes } from '@/api/search'
import type { NoteSearchItem } from '@/types/api'

const props = withDefaults(defineProps<{ modelValue: boolean; initialMode?: 'search' | 'ai'; currentNoteId?: number | null }>(), {
  initialMode: 'search',
  currentNoteId: null,
})
const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'open-note', noteId: number): void
}>()

const visible = computed(() => props.modelValue)

const mode = ref<'search' | 'ai'>('search')
const keyword = ref('')
const loading = ref(false)

const searchResults = ref<NoteSearchItem[]>([])
const searched = ref(false)

interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  content: string
  streaming?: boolean
}

interface StepEntry {
  id: string
  type: string
  name?: string
  data: string
}

interface AgentSource {
  noteId: number
  title: string
}

const chatMessages = ref<ChatMessage[]>([])
const chatSteps = ref<StepEntry[]>([])
const chatStepMap = ref<Record<string, StepEntry>>({})
const agentSources = ref<AgentSource[]>([])
const agentActions = ref<AgentActionRequest[]>([])
const agentActionBusy = ref<Record<string, boolean>>({})
const sessionId = ref<string | null>(null)
const chatError = ref('')
const chatBodyRef = ref<HTMLElement | null>(null)

const inputRef = ref<HTMLInputElement | null>(null)

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      reset()
      mode.value = props.initialMode
      keyword.value = ''
      nextTick(() => inputRef.value?.focus())
    }
  },
)

function close() {
  emit('update:modelValue', false)
}

function onDialogKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    close()
  }
}

function reset() {
  searchResults.value = []
  searched.value = false
  chatMessages.value = []
  chatSteps.value = []
  chatStepMap.value = {}
  agentSources.value = []
  agentActions.value = []
  agentActionBusy.value = {}
  chatError.value = ''
}

async function run() {
  const q = keyword.value.trim()
  if (!q || loading.value) return
  if (mode.value === 'ai') {
    keyword.value = ''
    await runAgentChat(q)
    return
  }
  loading.value = true
  reset()
  try {
    const page = await searchNotes({ keyword: q, pageNum: 1, pageSize: 20 })
    searchResults.value = page.records
    searched.value = true
  } catch {
    searched.value = true
  } finally {
    loading.value = false
  }
}

function switchMode(next: 'search' | 'ai') {
  mode.value = next
  reset()
}

function openNote(noteId: number) {
  emit('open-note', noteId)
  close()
}

function addAgentSources(data: string) {
  const next = [...agentSources.value]
  for (const source of parseAgentSources(data)) {
    if (!next.some((item) => item.noteId === source.noteId)) {
      next.push(source)
    }
  }
  agentSources.value = next
}

function parseAgentSources(data: string): AgentSource[] {
  return data
    .split('\n')
    .map((line) => line.match(/^\s*\d+\.\s*\[(\d+)]\s*(.+?)\s*$/))
    .filter((match): match is RegExpMatchArray => Boolean(match))
    .map((match) => ({ noteId: Number(match[1]), title: match[2] || '未命名笔记' }))
}

function addAgentAction(data: string) {
  try {
    const action = JSON.parse(data) as AgentActionRequest
    if (!action.actionId || !action.type) return
    agentActions.value = [
      ...agentActions.value.filter((item) => item.actionId !== action.actionId),
      action,
    ]
  } catch {
    chatError.value = 'AI 操作请求解析失败'
  }
}

function actionTitle(action: AgentActionRequest) {
  return action.type === 'create_note' ? '创建页面' : '更新页面'
}

function actionTarget(action: AgentActionRequest) {
  if (action.type === 'create_note') {
    return action.title || '未命名笔记'
  }
  return action.noteId ? `页面 #${action.noteId}` : '当前页面'
}

async function approveAction(action: AgentActionRequest) {
  if (agentActionBusy.value[action.actionId]) return
  agentActionBusy.value = { ...agentActionBusy.value, [action.actionId]: true }
  try {
    const result = await approveAgentAction(action.actionId)
    agentActions.value = agentActions.value.filter((item) => item.actionId !== action.actionId)
    ElMessage.success(action.type === 'create_note' ? '页面已创建' : '页面已更新')
    openNote(result.noteId)
  } catch {
    chatError.value = '确认操作失败'
  } finally {
    const next = { ...agentActionBusy.value }
    delete next[action.actionId]
    agentActionBusy.value = next
  }
}

async function rejectAction(action: AgentActionRequest) {
  if (agentActionBusy.value[action.actionId]) return
  agentActionBusy.value = { ...agentActionBusy.value, [action.actionId]: true }
  try {
    await rejectAgentAction(action.actionId)
    agentActions.value = agentActions.value.filter((item) => item.actionId !== action.actionId)
    ElMessage.info('已取消 AI 操作')
  } catch {
    chatError.value = '取消操作失败'
  } finally {
    const next = { ...agentActionBusy.value }
    delete next[action.actionId]
    agentActionBusy.value = next
  }
}

function safeHighlightHtml(value: string) {
  return value
    .split(/(<\/?em>)/gi)
    .map((part) => {
      if (/^<em>$/i.test(part)) return '<em>'
      if (/^<\/em>$/i.test(part)) return '</em>'
      return escapeHtml(part)
    })
    .join('')
}

function escapeHtml(value: string) {
  return value.replace(/[&<>"']/g, (char) => {
    const entities: Record<string, string> = {
      '&': '&amp;',
      '<': '&lt;',
      '>': '&gt;',
      '"': '&quot;',
      "'": '&#39;',
    }
    return entities[char]
  })
}

function scrollChatToBottom() {
  nextTick(() => {
    if (chatBodyRef.value) {
      chatBodyRef.value.scrollTop = chatBodyRef.value.scrollHeight
    }
  })
}

function stepLabel(step: StepEntry): string {
  switch (step.type) {
    case 'thinking': return '正在思考...'
    case 'tool_call': return '调用工具: ' + (step.name || '未知')
    case 'tool_result': return '工具返回: ' + (step.name || '未知')
    default: return step.type
  }
}

function stepIcon(step: StepEntry): string {
  switch (step.type) {
    case 'thinking': return '思'
    case 'tool_call': return '调'
    case 'tool_result': return '返'
    default: return '•'
  }
}

async function runAgentChat(query: string) {
  loading.value = true
  chatError.value = ''
  chatMessages.value.push({
    id: crypto.randomUUID(),
    role: 'user',
    content: query,
  })

  const assistantMsg: ChatMessage = {
    id: crypto.randomUUID(),
    role: 'assistant',
    content: '',
    streaming: true,
  }
  chatMessages.value.push(assistantMsg)

  scrollChatToBottom()

  try {
    const sid = await streamAgentChat(query, sessionId.value, props.currentNoteId ?? null, (event: AgentEvent) => {
      switch (event.type) {
        case 'thinking': {
          const step: StepEntry = {
            id: 'thinking_' + Date.now(),
            type: 'thinking',
            data: event.data,
          }
          chatSteps.value.push(step)
          scrollChatToBottom()
          break
        }
        case 'tool_call': {
          const stepId = 'tc_' + Date.now()
          const step: StepEntry = {
            id: stepId,
            type: 'tool_call',
            name: event.name || '',
            data: event.data,
          }
          chatSteps.value.push(step)
          chatStepMap.value[stepId] = step
          scrollChatToBottom()
          break
        }
        case 'tool_result': {
          if (event.name === 'search_notes') {
            addAgentSources(event.data)
          }
          const tcStep = Object.values(chatStepMap.value).find(
            (s) => s.type === 'tool_call' && s.name === event.name && !s.data.includes('result'),
          )
          if (tcStep) {
            tcStep.data = event.data
            tcStep.type = 'tool_result'
          } else {
            chatSteps.value.push({
              id: 'tr_' + Date.now(),
              type: 'tool_result',
              name: event.name || '',
              data: event.data,
            })
          }
          scrollChatToBottom()
          break
        }
        case 'answer': {
          assistantMsg.content = event.data
          assistantMsg.streaming = false
          scrollChatToBottom()
          break
        }
        case 'action_request': {
          addAgentAction(event.data)
          scrollChatToBottom()
          break
        }
        case 'session_id': {
          sessionId.value = event.data
          break
        }
        case 'error': {
          assistantMsg.streaming = false
          chatError.value = event.data
          break
        }
      }
    })

    if (sessionId.value === null) {
      sessionId.value = sid
    }
  } catch {
    assistantMsg.streaming = false
    chatError.value = 'AI 助手暂时不可用'
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <Teleport to="body">
    <div v-if="visible" class="mask" @click.self="close" @keydown="onDialogKeydown">
      <section class="dialog" :class="{ 'dialog--agent': mode === 'ai' }" role="dialog" aria-modal="true" aria-label="搜索和 AI 问答">
        <div class="tabs">
          <button type="button" :class="{ active: mode === 'search' }" @click="switchMode('search')">
            <el-icon><Search /></el-icon>
            全文搜索
          </button>
          <button type="button" :class="{ active: mode === 'ai' }" @click="switchMode('ai')">
            <el-icon><ChatDotRound /></el-icon>
            AI 问答
          </button>
          <span class="spacer" />
          <button type="button" class="close" aria-label="关闭搜索" @click="close">
            <el-icon><Close /></el-icon>
          </button>
        </div>

        <div v-if="mode === 'search'" class="search-bar">
          <input
            ref="inputRef"
            v-model="keyword"
            :placeholder="mode === 'search' ? '按标题和正文搜索关键词…' : '用一句话向你的笔记提问…'"
            @keyup.enter="run"
          />
          <button type="button" class="run" :disabled="loading" @click="run">
            {{ loading ? '…' : (mode === 'search' ? '搜索' : '提问') }}
          </button>
        </div>

        <div class="body lb-scroll">
          <template v-if="mode === 'search'">
            <ul v-if="searchResults.length" class="results">
              <li v-for="item in searchResults" :key="item.noteId" @click="openNote(item.noteId)">
                <div class="r-title" v-html="safeHighlightHtml(item.title)" />
                <div class="r-highlight" v-html="safeHighlightHtml(item.highlight)" />
              </li>
            </ul>
            <p v-else-if="searched && !loading" class="empty">没有找到相关笔记</p>
            <p v-else class="hint">搜索你的页面、段落和关键字</p>
          </template>

          <template v-else>
            <div class="agent-shell">
              <aside class="agent-rail" aria-label="Agent 执行过程">
                <div class="agent-rail__head">
                  <strong>Agent</strong>
                  <small>{{ chatSteps.length ? '正在处理笔记上下文' : '等待指令' }}</small>
                </div>
                <div v-if="chatSteps.length" class="chat-steps">
                  <div
                    v-for="step in chatSteps"
                    :key="step.id"
                    class="step-item"
                    :class="step.type"
                  >
                    <span class="step-icon">{{ stepIcon(step) }}</span>
                    <span class="step-label">{{ stepLabel(step) }}</span>
                    <span v-if="step.type === 'tool_call' || step.type === 'tool_result'" class="step-detail">
                      {{ step.data.length > 120 ? step.data.substring(0, 120) + '…' : step.data }}
                    </span>
                  </div>
                </div>
                <p v-else class="agent-rail__empty">它会按步骤检索、读取并回答。</p>
                <section v-if="agentSources.length" class="agent-sources" aria-label="引用来源">
                  <div class="agent-sources__head">
                    <strong>引用来源</strong>
                    <small>{{ agentSources.length }} 篇</small>
                  </div>
                  <button
                    v-for="source in agentSources"
                    :key="source.noteId"
                    type="button"
                    class="agent-source"
                    @click="openNote(source.noteId)"
                  >
                    <span class="agent-source__id">#{{ source.noteId }}</span>
                    <span class="agent-source__title">{{ source.title }}</span>
                  </button>
                </section>
              </aside>

              <div class="chat-container">
              <div ref="chatBodyRef" class="chat-body">
                <div
                  v-for="msg in chatMessages"
                  :key="msg.id"
                  class="chat-msg"
                  :class="msg.role"
                >
                  <div class="msg-bubble">
                    <p v-if="msg.role === 'user'">{{ msg.content }}</p>
                    <p v-else-if="msg.streaming">
                      <span class="streaming-text">{{ msg.content || '…' }}</span>
                      <span class="streaming-cursor">|</span>
                    </p>
                    <p v-else>{{ msg.content || '…' }}</p>
                  </div>
                </div>

                <div v-if="agentActions.length" class="agent-actions">
                  <article v-for="action in agentActions" :key="action.actionId" class="agent-action-card">
                    <div class="agent-action-card__main">
                      <span class="agent-action-card__eyebrow">需要确认</span>
                      <h3>{{ actionTitle(action) }}</h3>
                      <p>{{ actionTarget(action) }}</p>
                      <blockquote v-if="action.contentPreview">{{ action.contentPreview }}</blockquote>
                    </div>
                    <div class="agent-action-card__actions">
                      <button
                        type="button"
                        class="ghost-action"
                        :disabled="agentActionBusy[action.actionId]"
                        @click="rejectAction(action)"
                      >
                        取消
                      </button>
                      <button
                        type="button"
                        class="confirm-action"
                        :disabled="agentActionBusy[action.actionId]"
                        @click="approveAction(action)"
                      >
                        {{ agentActionBusy[action.actionId] ? '处理中' : '确认执行' }}
                      </button>
                    </div>
                  </article>
                </div>

                <p v-if="chatError" class="error">{{ chatError }}</p>
                <p v-if="!chatMessages.length && !chatError" class="hint">我是你的笔记助手。可以询问笔记内容，也可以让我帮你整理、创建或改写页面。</p>
              </div>

              <div class="chat-input-bar">
                <input
                  ref="inputRef"
                  v-model="keyword"
                  placeholder=""
                  @keyup.enter="run"
                />
                <button type="button" class="run" :disabled="loading" @click="run">
                  {{ loading ? '…' : '发送' }}
                </button>
              </div>
              </div>
            </div>
          </template>
        </div>
      </section>
    </div>
  </Teleport>
</template>

<style scoped>
.mask {
  position: fixed;
  inset: 0;
  z-index: var(--lb-z-overlay);
  display: flex;
  justify-content: center;
  align-items: flex-start;
  padding-top: 12vh;
  background: rgba(43, 45, 48, 0.22);
  -webkit-backdrop-filter: blur(4px);
  backdrop-filter: blur(4px);
}
.dialog {
  width: 660px;
  max-width: 92vw;
  max-height: 70vh;
  display: flex;
  flex-direction: column;
  border: 1px solid var(--lb-glass-border);
  border-radius: 18px;
  background: var(--lb-glass-bg);
  -webkit-backdrop-filter: var(--lb-glass-blur);
  backdrop-filter: var(--lb-glass-blur);
  box-shadow: var(--lb-shadow-popover);
  overflow: hidden;
  animation: dialog-in var(--lb-motion-pop);
  contain: layout;
  will-change: opacity, transform;
}

.dialog--agent {
  width: min(860px, 94vw);
  max-height: 76vh;
}
.tabs {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 10px 12px;
  border-bottom: 1px solid var(--lb-border);
}
.tabs button {
  min-height: 32px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: none;
  background: transparent;
  padding: 0 11px;
  border-radius: var(--lb-radius-md);
  font-size: 13px;
  color: var(--lb-text-muted);
  cursor: pointer;
  transition:
    background-color 0.15s ease,
    color 0.15s ease;
}
.tabs button.active {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
  font-weight: 600;
}
.tabs .spacer {
  flex: 1;
}
.tabs .close {
  width: 32px;
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: var(--lb-text-muted);
}
.search-bar {
  display: flex;
  gap: 8px;
  padding: 14px;
}
.search-bar input {
  flex: 1;
  border: 1px solid var(--lb-border);
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.72);
  padding: 10px 12px;
  font-size: 15px;
  outline: none;
}
.search-bar input:focus {
  border-color: var(--lb-border-strong);
}
.search-bar .run {
  border: none;
  background: var(--lb-text-strong);
  color: #fff;
  padding: 0 18px;
  border-radius: 14px;
  cursor: pointer;
  font-size: 14px;
  transition: opacity 0.15s ease;
}
.search-bar .run:disabled {
  opacity: 0.5;
  cursor: default;
}
.body {
  overflow-y: auto;
  padding: 0 14px 16px;
}

.dialog--agent .body {
  min-height: 420px;
  display: flex;
  padding: 12px 14px 14px;
}
.results {
  list-style: none;
  margin: 0;
  padding: 0;
}
.results li {
  padding: 10px 12px;
  border-radius: var(--lb-radius-md);
  cursor: pointer;
}
.results li:hover {
  background: var(--lb-surface-hover);
}
.r-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--lb-text-strong);
  margin-bottom: 2px;
}
.r-highlight {
  font-size: 13px;
  color: var(--lb-text-muted);
  line-height: 1.5;
}
.r-title :deep(em),
.r-highlight :deep(em) {
  background: var(--lb-accent-soft);
  color: var(--lb-accent-strong);
  font-style: normal;
  border-radius: 2px;
}
.hint,
.empty,
.error {
  font-size: 13px;
  color: var(--lb-text-muted);
  padding: 20px 12px;
  text-align: center;
}
.error {
  color: var(--lb-danger);
}
@keyframes dialog-in {
  from {
    opacity: 0;
    transform: translateY(10px) scale(0.985);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

.agent-shell {
  width: 100%;
  display: grid;
  grid-template-columns: minmax(180px, 230px) minmax(0, 1fr);
  gap: 12px;
  min-height: 0;
}

.agent-rail {
  min-height: 0;
  overflow: auto;
  padding: 12px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: rgba(255, 255, 255, 0.56);
}

.agent-rail__head strong,
.agent-rail__head small {
  display: block;
}

.agent-rail__head strong {
  color: var(--lb-text-strong);
  font-size: 14px;
}

.agent-rail__head small,
.agent-rail__empty {
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 1.5;
}

.agent-rail__empty {
  margin: 14px 0 0;
}

.agent-sources {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--lb-border);
}

.agent-sources__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
}

.agent-sources__head strong {
  color: var(--lb-text-strong);
  font-size: 13px;
}

.agent-sources__head small {
  color: var(--lb-text-faint);
  font-size: 12px;
}

.agent-source {
  width: 100%;
  min-height: 34px;
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  align-items: center;
  gap: 8px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text);
  padding: 6px 8px;
  text-align: left;
  cursor: pointer;
}

.agent-source:hover {
  background: var(--lb-surface-hover);
}

.agent-source__id {
  color: var(--lb-text-faint);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}

.agent-source__title {
  min-width: 0;
  overflow: hidden;
  color: var(--lb-text-strong);
  font-size: 12px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat-container {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
  overflow: hidden;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: rgba(255, 255, 255, 0.62);
}
.chat-body {
  flex: 1;
  overflow-y: auto;
  padding: 14px;
  min-height: 100px;
}
.chat-steps {
  margin-top: 12px;
  display: grid;
  gap: 6px;
}
.step-item {
  display: grid;
  grid-template-columns: 22px minmax(0, 1fr);
  align-items: center;
  gap: 6px;
  padding: 6px 8px;
  border-radius: var(--lb-radius-sm);
  font-size: 12px;
  background: var(--lb-surface);
  color: var(--lb-text-muted);
  border: 1px solid var(--lb-border);
}
.step-item.thinking {
  background: var(--lb-accent-soft);
  color: var(--lb-accent-strong);
  border-color: transparent;
}
.step-item.tool_call {
  background: #fef3c7;
  color: #92400e;
  border-color: transparent;
}
.step-item.tool_result {
  background: #d1fae5;
  color: #065f46;
  border-color: transparent;
}
.step-icon { font-size: 14px; flex-shrink: 0; }
.step-label { font-weight: 600; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.step-detail {
  grid-column: 2;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  opacity: 0.75;
}
.chat-msg {
  margin-bottom: 12px;
}
.chat-msg.user {
  display: flex;
  justify-content: flex-end;
}
.chat-msg.user .msg-bubble {
  background: var(--lb-accent-soft);
  color: var(--lb-accent-strong);
  border-radius: 16px 16px 4px 16px;
  max-width: 85%;
}
.chat-msg.assistant .msg-bubble {
  background: var(--lb-surface);
  color: var(--lb-text-strong);
  border: 1px solid var(--lb-border);
  border-radius: 16px 16px 16px 4px;
  max-width: 95%;
}
.agent-actions {
  display: grid;
  gap: 10px;
  margin: 8px 0 14px;
}

.agent-action-card {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 12px;
  padding: 12px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: rgba(255, 255, 255, 0.82);
  box-shadow: 0 10px 28px rgba(35, 38, 40, 0.06);
}

.agent-action-card__main {
  min-width: 0;
}

.agent-action-card__eyebrow {
  color: var(--lb-warning);
  font-size: 11px;
  font-weight: 700;
}

.agent-action-card h3,
.agent-action-card p,
.agent-action-card blockquote {
  margin: 0;
}

.agent-action-card h3 {
  margin-top: 4px;
  color: var(--lb-text-strong);
  font-size: 14px;
}

.agent-action-card p {
  margin-top: 3px;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.agent-action-card blockquote {
  margin-top: 8px;
  max-height: 58px;
  overflow: hidden;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 1.5;
}

.agent-action-card__actions {
  display: flex;
  align-items: flex-start;
  gap: 6px;
}

.ghost-action,
.confirm-action {
  min-height: 30px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  padding: 0 10px;
  cursor: pointer;
  font-size: 12px;
  font-weight: 600;
}

.ghost-action {
  background: transparent;
  color: var(--lb-text-muted);
}

.ghost-action:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.confirm-action {
  background: var(--lb-text-strong);
  color: #fff;
}

.ghost-action:disabled,
.confirm-action:disabled {
  opacity: 0.55;
  cursor: wait;
}
.msg-bubble {
  display: inline-block;
  padding: 10px 14px;
  line-height: 1.6;
}
.msg-bubble p {
  margin: 0;
  font-size: 14px;
  white-space: pre-wrap;
  word-break: break-word;
}
.streaming-cursor {
  animation: blink 1s step-end infinite;
  color: var(--lb-accent);
  font-weight: 300;
}
.chat-input-bar {
  display: flex;
  gap: 8px;
  padding: 10px;
  border-top: 1px solid var(--lb-border);
  flex-shrink: 0;
}
.chat-input-bar input {
  flex: 1;
  border: 1px solid var(--lb-border);
  border-radius: 14px;
  background: rgba(255, 255, 255, 0.72);
  padding: 10px 12px;
  font-size: 14px;
  outline: none;
}
.chat-input-bar input:focus {
  border-color: var(--lb-border-strong);
}
.chat-input-bar .run {
  border: none;
  background: var(--lb-text-strong);
  color: #fff;
  padding: 0 18px;
  border-radius: 14px;
  cursor: pointer;
  font-size: 14px;
  transition: opacity 0.15s ease;
}
.chat-input-bar .run:disabled {
  opacity: 0.5;
  cursor: default;
}

@keyframes blink {
  50% { opacity: 0; }
}

@media (max-width: 760px) {
  .agent-shell {
    grid-template-columns: 1fr;
  }

  .agent-rail {
    max-height: 150px;
  }

  .agent-action-card {
    grid-template-columns: 1fr;
  }

  .agent-action-card__actions {
    justify-content: flex-end;
  }
}
</style>
