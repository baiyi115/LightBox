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

export async function streamAgentChat(
  query: string,
  sessionId: string | null,
  currentNoteId: number | null,
  onEvent: (event: AgentEvent) => void,
): Promise<string> {
  const token = getToken()
  const res = await fetch(`${AGENT_BASE}/agent/chat`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: token ? `Bearer ${token}` : '',
    },
    body: JSON.stringify({ query, sessionId, currentNoteId }),
  })

  if (!res.ok) {
    if (res.status === 401) {
      expireAuthSession()
    }
    const err = await res.text().catch(() => 'Unknown error')
    throw new Error(`Agent chat failed: ${res.status} ${err}`)
  }

  const reader = res.body?.getReader()
  if (!reader) throw new Error('No response stream')

  const decoder = new TextDecoder()
  let buffer = ''
  let finalSessionId = sessionId || ''

  while (true) {
    const { done, value } = await reader.read()
    if (done) break

    buffer += decoder.decode(value, { stream: true })
    const lines = buffer.split('\n')
    buffer = lines.pop() || ''

    for (const line of lines) {
      if (line.startsWith('event:')) {
        continue
      }
      if (line.startsWith('data:')) {
        try {
          const json = JSON.parse(line.substring(5).trim())
          const event: AgentEvent = json as AgentEvent
          if (event.type === 'session_id') {
            finalSessionId = event.data
          }
          onEvent(event)
        } catch {}
      }
    }
  }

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
  const token = getToken()
  const res = await fetch(`${AGENT_BASE}/agent/operate`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: token ? `Bearer ${token}` : '',
    },
    body: JSON.stringify({ operation, text, targetLang }),
  })

  if (!res.ok) {
    if (res.status === 401) {
      expireAuthSession()
    }
    throw new Error(`AI operation failed: ${res.status}`)
  }

  const reader = res.body?.getReader()
  if (!reader) throw new Error('No response stream')

  const decoder = new TextDecoder()
  let buffer = ''

  while (true) {
    const { done, value } = await reader.read()
    if (done) break

    buffer += decoder.decode(value, { stream: true })
    const lines = buffer.split('\n')
    buffer = lines.pop() || ''

    for (const line of lines) {
      if (line.startsWith('event:')) continue
      if (line.startsWith('data:')) {
        try {
          const json = JSON.parse(line.substring(5).trim())
          if (json.text) {
            return { text: json.text }
          }
        } catch {}
      }
    }
  }

  throw new Error('No result from AI operation')
}

export function approveAgentAction(actionId: string) {
  return request<AgentActionApproveResponse>({ url: `/agent/actions/${actionId}/approve`, method: 'post' })
}

export function rejectAgentAction(actionId: string) {
  return request<void>({ url: `/agent/actions/${actionId}`, method: 'delete' })
}
