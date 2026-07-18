import axios from 'axios'
import type { AgentActionRequest } from '@/api/agent'
import { isHandledError } from '@/utils/handledError'

export interface AgentSource {
  noteId: number
  title: string
  excerpt?: string
}

export interface ToolStep {
  id: string
  name: string
  status: 'running' | 'completed' | 'failed' | 'waiting_confirmation' | 'cancelled' | 'expired'
  summary: string
  input?: string
  output?: string
}

export function isActionExpired(action: AgentActionRequest) {
  if (action.status === 'expired') return true
  return typeof action.expiresAt === 'number' && action.expiresAt <= Date.now()
}

export function parseAction(raw: string) {
  try {
    const action = JSON.parse(raw) as AgentActionRequest
    return action.actionId && action.type ? action : null
  } catch {
    return null
  }
}

export function normalizeSources(values?: Array<Partial<AgentSource>>) {
  if (!Array.isArray(values)) return []
  return values
    .filter((item) => Number.isFinite(item.noteId) && typeof item.title === 'string')
    .map((item) => ({
      noteId: Number(item.noteId),
      title: item.title || '未命名笔记',
      excerpt: typeof item.excerpt === 'string' ? item.excerpt : undefined,
    }))
}

export function parseSources(raw: string) {
  try {
    return normalizeSources(JSON.parse(raw) as Array<Partial<AgentSource>>)
  } catch {
    return []
  }
}

export function mergeSources(current: AgentSource[], next: AgentSource[]) {
  const result = [...current]
  for (const source of next) {
    const index = result.findIndex((item) => item.noteId === source.noteId)
    if (index >= 0) result[index] = source
    else result.push(source)
  }
  return result
}

export function parseMetadata(raw?: string | null) {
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

export function summarize(value: string) {
  const normalized = value.replace(/\s+/g, ' ').trim()
  return normalized.length > 220 ? `${normalized.slice(0, 220)}…` : normalized
}

export function summarizeToolResult(name: string | null | undefined, value: string) {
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

export function toolLabel(name: string) {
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

export function actionTitle(action: AgentActionRequest) {
  return action.type === 'create_note' ? '创建页面' : '更新页面'
}

export function actionTarget(action: AgentActionRequest) {
  if (action.type === 'create_note') return action.title || '未命名笔记'
  return action.noteId ? `页面 #${action.noteId}` : '当前页面'
}

export function toolStatusLabel(status: ToolStep['status']) {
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

export function formatAgentError(error: unknown, fallback: string): string {
  if (axios.isAxiosError(error)) {
    if (!error.response) {
      return '网络异常，请求未发出或已中断，请检查网络后重试'
    }
    const status = error.response.status
    const serverMessage = (error.response.data as { message?: string } | undefined)?.message
    if (status === 401) return serverMessage || '登录已过期，请重新登录'
    if (status === 403) return serverMessage || '当前账号无权使用 Agent'
    if (status === 429) return serverMessage || '请求过于频繁，请稍后再试'
    if (status >= 500) return serverMessage || '服务暂时不可用，请稍后重试'
    return serverMessage || fallback
  }
  if (error instanceof Error) {
    const message = error.message?.trim()
    if (!message) return fallback
    if (/Authentication required/i.test(message)) return '登录已过期，请重新登录'
    if (/failed:\s*401/i.test(message)) return '登录已过期，请重新登录'
    if (/failed:\s*403/i.test(message)) return '当前账号无权使用 Agent'
    if (/failed:\s*429/i.test(message)) return '请求过于频繁，请稍后再试'
    if (/failed:\s*5\d\d/i.test(message)) return '服务暂时不可用，请稍后重试'
    if (/Network Error|Failed to fetch|Load failed/i.test(message)) {
      return '网络异常，请求未发出或已中断，请检查网络后重试'
    }
    if (isHandledError(error) && message.length > 80) return fallback
    if (message.length > 120) return fallback
    return message
  }
  return fallback
}
