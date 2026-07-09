import { getToken } from './http'

const API_BASE = import.meta.env.VITE_API_BASE_URL || ''

function normalizeBaseUrl(raw: string | undefined): string {
  const fallback = '/api'
  if (!raw) return fallback
  const base = raw.trim().replace(/\/+$/, '')
  if (!base) return fallback
  return /\/api$/i.test(base) ? base : `${base}/api`
}

const AGENT_BASE = normalizeBaseUrl(API_BASE)

export interface AgentEvent {
  type: string  // "thinking" | "tool_call" | "tool_result" | "answer" | "session_id" | "error"
  name: string | null
  data: string
}

export interface AgentMessage {
  role: 'user' | 'assistant' | 'step'
  content?: string
  stepType?: string
  stepName?: string
  stepArgs?: string
  stepResult?: string
}

/**
 * Stream agent chat with SSE.
 * @param userId - the current user ID
 * @param query - the user's message
 * @param sessionId - optional session ID for multi-turn
 * @param onEvent - callback for each SSE event
 * @returns the session ID once the stream completes
 */
export async function streamAgentChat(
  userId: number,
  query: string,
  sessionId: string | null,
  onEvent: (event: AgentEvent) => void,
): Promise<string> {
  const token = getToken()
  const res = await fetch(`${AGENT_BASE}/agent/chat`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: token ? `Bearer ${token}` : '',
    },
    body: JSON.stringify({ userId, query, sessionId }),
  })

  if (!res.ok) {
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
        continue // event type line, next line is data
      }
      if (line.startsWith('data:')) {
        try {
          const json = JSON.parse(line.substring(5).trim())
          const event: AgentEvent = json as AgentEvent
          if (event.type === 'session_id') {
            finalSessionId = event.data
          }
          onEvent(event)
        } catch {
          // skip malformed JSON
        }
      }
    }
  }

  return finalSessionId
}

export interface AiOperateResponse {
  text: string
}

/**
 * AI text operation (rewrite, translate, expand, continue).
 */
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
        } catch {
          // skip
        }
      }
    }
  }

  throw new Error('No result from AI operation')
}
