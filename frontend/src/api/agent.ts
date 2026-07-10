import { expireAuthSession, getToken, request } from './http'

const API_BASE = import.meta.env.VITE_API_BASE_URL || ''

function normalizeBaseUrl(raw: string | undefined): string {
  const fallback = '/api'
  if (!raw) return fallback
  const base = raw.trim().replace(/\/+$/, '')
  if (!base) return fallback
  return /\/api$/i.test(base) ? base : `${base}/api`
}

const AGENT_BASE = normalizeBaseUrl(API_BASE)

export type AgentEventType = 'thinking' | 'tool_call' | 'tool_result' | 'action_request' | 'answer' | 'session_id' | 'error'

export interface AgentEvent {
  type: AgentEventType
  name: string | null
  data: string
}

export interface AgentActionRequest {
  actionId: string
  type: 'create_note' | 'update_note'
  noteId?: number | null
  folderId?: number | null
  title?: string | null
  contentPreview?: string | null
}

export interface AgentActionApproveResponse {
  actionId: string
  type: string
  noteId: number
}

async function postSse(path: string, body: unknown, operation: string): Promise<Response> {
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
      const data = block
        .split('\n')
        .filter((line) => line.startsWith('data:'))
        .map((line) => line.substring(5).trimStart())
        .join('\n')
      if (data) onData(JSON.parse(data) as T)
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

export async function streamAgentChat(
  query: string,
  sessionId: string | null,
  currentNoteId: number | null,
  onEvent: (event: AgentEvent) => void,
): Promise<string> {
  const response = await postSse('/agent/chat', { query, sessionId, currentNoteId }, 'Agent chat')
  let finalSessionId = sessionId || ''

  await readSse<AgentEvent>(response, (event) => {
    if (event.type === 'session_id') {
      finalSessionId = event.data
    }
    onEvent(event)
  })

  return finalSessionId
}

export interface AiOperateResponse {
  text: string
}

export async function operateAiText(
  operation: string,
  text: string,
  targetLang?: string,
): Promise<AiOperateResponse> {
  const response = await postSse('/agent/operate', { operation, text, targetLang }, 'AI operation')
  let result: AiOperateResponse | null = null
  let error = ''

  await readSse<{ text?: string; type?: string; data?: string }>(response, (event) => {
    if (event.text) result = { text: event.text }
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
