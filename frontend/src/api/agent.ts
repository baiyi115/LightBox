import { expireAuthSession, getToken, request } from './http'
import type { PageResponse } from '@/types/api'
import type { AgentCitationEvidence } from '@/utils/agentCitation'

const API_BASE = import.meta.env.VITE_API_BASE_URL || ''

function normalizeBaseUrl(raw: string | undefined): string {
  const fallback = '/api'
  if (!raw) return fallback
  const base = raw.trim().replace(/\/+$/, '')
  if (!base) return fallback
  return /\/api$/i.test(base) ? base : `${base}/api`
}

const AGENT_BASE = normalizeBaseUrl(API_BASE)

export type AgentEventType =
  | 'thinking'
  | 'tool_call'
  | 'tool_result'
  | 'references'
  | 'action_request'
  | 'answer_delta'
  | 'answer'
  | 'conversation_id'
  | 'session_id'
  | 'error'

export interface AgentEvent {
  type: AgentEventType
  id: string | null
  name: string | null
  data: string
  runId?: number | null
  seq?: number | null
}

export interface AgentActionRequest {
  actionId: string
  toolCallId?: string | null
  type: 'create_note' | 'update_note'
  status?: 'pending' | 'approved' | 'rejected' | 'expired'
  noteId?: number | null
  parentId?: number | null
  title?: string | null
  contentPreview?: string | null
  contentMd?: string | null
  baseContentMd?: string | null
  expectedVersion?: number | null
  expiresAt?: number | null
}

export interface AgentActionApproveResponse {
  actionId: string
  type: string
  noteId: number
}

export interface AgentConversation {
  id: number
  title: string
  status: 'active' | 'archived'
  createdAt: string
  updatedAt: string
  archivedAt?: string | null
}

export interface AgentMessageRecord {
  id: number
  conversationId: number
  role: 'user' | 'assistant' | 'tool'
  content: string
  status: 'completed' | 'generating' | 'failed' | 'cancelled'
  toolName?: string | null
  metadataJson?: string | null
  createdAt: string
  updatedAt: string
}

export function createAgentConversation(title?: string) {
  return request<AgentConversation>({
    url: '/agent/conversations',
    method: 'post',
    data: title ? { title } : {},
  })
}

export function listAgentConversations(pageNum = 1, pageSize = 20) {
  return request<PageResponse<AgentConversation>>({
    url: '/agent/conversations',
    method: 'get',
    params: { pageNum, pageSize },
  })
}

export function listAgentMessages(conversationId: number, pageNum = 1, pageSize = 50, signal?: AbortSignal) {
  return request<PageResponse<AgentMessageRecord>>({
    url: `/agent/conversations/${conversationId}/messages`,
    method: 'get',
    params: { pageNum, pageSize },
    signal,
  })
}

export interface AgentRun {
  id: number
  conversationId: number
  status: 'CREATED' | 'RUNNING' | 'WAITING_APPROVAL' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED'
  assistantMessageId: number | null
}

export interface AgentRecoverySnapshot {
  run: AgentRun | null
  highWatermark: number
  eventsComplete: boolean
  pendingActions: AgentActionRequest[]
}

export interface AgentStoredEvent {
  runId: number
  seq: number
  eventType: string
  payloadJson: string
}

export interface AgentEventPage {
  events: AgentStoredEvent[]
  nextSeq: number
  hasMore: boolean
  highWatermark: number
  eventsComplete: boolean
}

export function getAgentCitation(runId: number, citationId: string, signal?: AbortSignal) {
  return request<AgentCitationEvidence>({
    url: `/agent/runs/${runId}/citations/${encodeURIComponent(citationId)}`,
    method: 'get',
    signal,
    silent: true,
  })
}

export function getAgentRecovery(conversationId: number, signal?: AbortSignal) {
  return request<AgentRecoverySnapshot>({
    url: `/agent/conversations/${conversationId}/recovery`,
    method: 'get',
    signal,
    silent: true,
  })
}

export function getAgentEventPage(runId: number, afterSeq: number, throughSeq: number, signal?: AbortSignal) {
  return request<AgentEventPage>({
    url: `/agent/runs/${runId}/event-page`,
    method: 'get',
    params: { afterSeq, throughSeq, limit: 100 },
    signal,
    silent: true,
  })
}

export function updateAgentConversation(conversationId: number, data: { title?: string; archived?: boolean }) {
  return request<AgentConversation>({
    url: `/agent/conversations/${conversationId}`,
    method: 'patch',
    data,
  })
}

export function deleteAgentConversation(conversationId: number) {
  return request<void>({ url: `/agent/conversations/${conversationId}`, method: 'delete' })
}

async function postSse(path: string, body: unknown, operation: string, signal?: AbortSignal): Promise<Response> {
  const token = getToken()
  if (!token) {
    expireAuthSession()
    throw new Error('Authentication required')
  }

  const response = await fetch(`${AGENT_BASE}${path}`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${token}`,
    },
    body: JSON.stringify(body),
    signal,
  })

  if (!response.ok) {
    if (response.status === 401) expireAuthSession()
    const detail = await response.text().catch(() => '')
    throw new Error(`${operation} failed: ${response.status}${detail ? ` ${detail}` : ''}`)
  }
  return response
}

async function readSse<T>(response: Response, onData: (data: T) => void): Promise<void> {
  const reader = response.body?.getReader()
  if (!reader) throw new Error('No response stream')

  const decoder = new TextDecoder()
  let buffer = ''

  const consumeBlocks = (flush = false) => {
    buffer = buffer.replace(/\r/g, '')
    const blocks = buffer.split('\n\n')
    buffer = flush ? '' : blocks.pop() || ''

    for (const block of blocks) {
      const lines = block.split('\n')
      let id: string | null = null
      const dataLines: string[] = []
      for (const line of lines) {
        if (line.startsWith('id:')) {
          id = line.substring(3).trim()
        } else if (line.startsWith('data:')) {
          dataLines.push(line.substring(5).trimStart())
        }
      }
      const data = dataLines.join('\n')
      if (data) {
        const parsed = JSON.parse(data) as T
        if (id && typeof parsed === 'object' && parsed !== null && !('seq' in parsed)) {
          const seqNum = Number(id)
          if (Number.isFinite(seqNum)) {
            ;(parsed as Record<string, unknown>).seq = seqNum
          }
        }
        onData(parsed)
      }
    }
  }

  while (true) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })
    consumeBlocks()
  }
  buffer += decoder.decode()
  if (buffer.trim()) {
    buffer += '\n\n'
    consumeBlocks(true)
  }
}

export interface AgentChatOptions {
  /**
   * Replace an existing answer instead of appending a new turn. The server drops
   * the stored assistant reply (by id when known, else the trailing one) and
   * reuses the user question that precedes it.
   */
  retry?: boolean
  retryMessageId?: number | null
}

export async function streamAgentChat(
  query: string,
  conversationId: number | null,
  currentNoteId: number | null,
  onEvent: (event: AgentEvent) => void,
  signal?: AbortSignal,
  options: AgentChatOptions = {},
): Promise<number | null> {
  const response = await postSse(
    '/agent/chat',
    {
      query,
      conversationId,
      currentNoteId,
      retry: Boolean(options.retry),
      retryMessageId: options.retryMessageId ?? null,
    },
    'Agent chat',
    signal,
  )
  let finalConversationId = conversationId

  await readSse<AgentEvent>(response, (event) => {
    if (event.type === 'conversation_id' || event.type === 'session_id') {
      const parsed = Number(event.data)
      if (Number.isFinite(parsed)) finalConversationId = parsed
    }
    onEvent(event)
  })

  return finalConversationId
}

export interface AiOperateResponse {
  text: string
}

export async function operateAiText(operation: string, text: string, targetLang?: string): Promise<AiOperateResponse> {
  const response = await postSse('/agent/operate', { operation, text, targetLang }, 'AI operation')
  let result: AiOperateResponse | null = null
  let error = ''

  let streamed = ''
  await readSse<{ text?: string; type?: string; data?: string }>(response, (event) => {
    if (event.type === 'delta' && event.text) {
      streamed += event.text
      return
    }
    if (event.type === 'result') result = { text: event.text || streamed }
    if (event.type === 'error') error = event.data || 'AI operation failed'
  })

  if (result) return result
  if (error) throw new Error(error)
  throw new Error('No result from AI operation')
}

export function approveAgentAction(actionId: string) {
  return request<AgentActionApproveResponse>({ url: `/agent/actions/${actionId}/approve`, method: 'post' })
}

export function rejectAgentAction(actionId: string) {
  return request<void>({ url: `/agent/actions/${actionId}`, method: 'delete' })
}
