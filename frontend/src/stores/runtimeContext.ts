import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import type { DemoCapabilities, DemoQuota, DemoSessionCreate, RuntimeMode, TokenScope } from '@/types/api'
import { clearToken, getToken, setToken, setTokenScope } from '@/api/http'
import { closeDemoSession, getDemoQuota, heartbeatDemoSession, resetDemoSession } from '@/api/demo'

const DEMO_META_KEY = 'lightbox_demo_meta'
const TEMPLATE_META_KEY = 'lightbox_template_meta'

interface SessionMeta {
  sessionId?: string
  expiresAt?: string
  defaultNoteId?: number | null
  aiQuota?: number
  capabilities?: DemoCapabilities
  notice?: string
  title?: string
}

function readMeta(key: string): SessionMeta | null {
  try {
    const raw = sessionStorage.getItem(key)
    return raw ? (JSON.parse(raw) as SessionMeta) : null
  } catch {
    return null
  }
}

function writeMeta(key: string, meta: SessionMeta | null) {
  if (!meta) {
    sessionStorage.removeItem(key)
    return
  }
  sessionStorage.setItem(key, JSON.stringify(meta))
}

export const useRuntimeContextStore = defineStore('runtimeContext', () => {
  const mode = ref<RuntimeMode>('NORMAL')
  const capabilities = ref<DemoCapabilities>({})
  const sessionId = ref<string | null>(null)
  const expiresAt = ref<string | null>(null)
  const defaultNoteId = ref<number | null>(null)
  const notice = ref<string | null>(null)
  const title = ref<string | null>(null)
  const quota = ref<DemoQuota | null>(null)
  let heartbeatTimer: ReturnType<typeof setInterval> | null = null

  const isIsolated = computed(() => mode.value === 'DEMO' || mode.value === 'TEMPLATE')
  const bannerText = computed(() => {
    if (mode.value === 'DEMO') {
      return title.value || notice.value || '演示模式：数据为临时沙箱，会话结束后自动清理'
    }
    if (mode.value === 'TEMPLATE') {
      return '模板编辑模式：发布后访客将克隆此工作区'
    }
    return null
  })

  function applyScope(scope: TokenScope) {
    setTokenScope(scope)
  }

  function enterNormal() {
    stopHeartbeat()
    mode.value = 'NORMAL'
    capabilities.value = {}
    sessionId.value = null
    expiresAt.value = null
    defaultNoteId.value = null
    notice.value = null
    title.value = null
    quota.value = null
    applyScope('user')
  }

  function enterAdmin() {
    stopHeartbeat()
    mode.value = 'ADMIN'
    capabilities.value = {}
    sessionId.value = null
    expiresAt.value = null
    defaultNoteId.value = null
    notice.value = null
    title.value = null
    quota.value = null
    applyScope('user')
  }

  function enterDemo(session: DemoSessionCreate, meta?: Partial<SessionMeta>) {
    stopHeartbeat()
    setToken(session.accessToken, 'demo')
    mode.value = 'DEMO'
    capabilities.value = session.capabilities ?? {}
    sessionId.value = session.sessionId
    expiresAt.value = session.expiresAt
    defaultNoteId.value = session.defaultNoteId
    notice.value = meta?.notice ?? null
    title.value = meta?.title ?? null
    writeMeta(DEMO_META_KEY, {
      sessionId: session.sessionId,
      expiresAt: session.expiresAt,
      defaultNoteId: session.defaultNoteId,
      aiQuota: session.aiQuota,
      capabilities: session.capabilities,
      notice: meta?.notice,
      title: meta?.title,
    })
    startHeartbeat()
    void refreshQuota()
  }

  function enterTemplate(accessToken: string, meta?: SessionMeta) {
    stopHeartbeat()
    setToken(accessToken, 'template')
    mode.value = 'TEMPLATE'
    capabilities.value = {}
    sessionId.value = null
    expiresAt.value = meta?.expiresAt ?? null
    defaultNoteId.value = null
    notice.value = null
    title.value = '模板工作区'
    writeMeta(TEMPLATE_META_KEY, meta ?? {})
  }

  function restoreFromStorage() {
    if (getToken('demo')) {
      const meta = readMeta(DEMO_META_KEY)
      applyScope('demo')
      mode.value = 'DEMO'
      sessionId.value = meta?.sessionId ?? null
      expiresAt.value = meta?.expiresAt ?? null
      defaultNoteId.value = meta?.defaultNoteId ?? null
      capabilities.value = meta?.capabilities ?? {}
      notice.value = meta?.notice ?? null
      title.value = meta?.title ?? null
      startHeartbeat()
      void refreshQuota()
      return 'DEMO' as RuntimeMode
    }
    if (getToken('template')) {
      const meta = readMeta(TEMPLATE_META_KEY)
      applyScope('template')
      mode.value = 'TEMPLATE'
      expiresAt.value = meta?.expiresAt ?? null
      title.value = '模板工作区'
      return 'TEMPLATE' as RuntimeMode
    }
    if (getToken('user')) {
      applyScope('user')
      mode.value = 'NORMAL'
      return 'NORMAL' as RuntimeMode
    }
    enterNormal()
    return null
  }

  function can(capability: string) {
    if (!isIsolated.value || mode.value === 'TEMPLATE') return true
    return capabilities.value[capability] === true
  }

  // Restoring a demo session and mounting the workspace both ask for the quota,
  // which used to mean two identical requests racing for the same CPU as the
  // first screen loads. A short window collapses them into one; the AI quota
  // only moves when the user asks the agent something, so a few seconds stale
  // is harmless.
  let quotaRequest: Promise<DemoQuota | null> | null = null
  let quotaSettledAt = 0
  const QUOTA_REUSE_MS = 10000

  async function refreshQuota(force = false) {
    if (mode.value !== 'DEMO') {
      quota.value = null
      return null
    }
    if (quotaRequest) {
      return quotaRequest
    }
    if (!force && quota.value && Date.now() - quotaSettledAt < QUOTA_REUSE_MS) {
      return quota.value
    }
    quotaRequest = getDemoQuota()
      .then((next) => {
        quota.value = next
        return next
      })
      .catch(() => null)
      .finally(() => {
        quotaSettledAt = Date.now()
        quotaRequest = null
      })
    return quotaRequest
  }

  async function resetWorkspace() {
    const result = await resetDemoSession()
    defaultNoteId.value = result.defaultNoteId
    await refreshQuota(true)
    return result
  }

  async function endDemoSession() {
    try {
      if (mode.value === 'DEMO' && getToken('demo')) {
        await closeDemoSession()
      }
    } catch {
      // ignore close errors on teardown
    }
    clearToken('demo')
    writeMeta(DEMO_META_KEY, null)
    stopHeartbeat()
    enterNormal()
  }

  function endTemplateSession() {
    clearToken('template')
    writeMeta(TEMPLATE_META_KEY, null)
    enterNormal()
  }

  function startHeartbeat() {
    stopHeartbeat()
    heartbeatTimer = setInterval(() => {
      void heartbeatDemoSession().catch(() => undefined)
    }, 60_000)
  }

  function stopHeartbeat() {
    if (heartbeatTimer) {
      clearInterval(heartbeatTimer)
      heartbeatTimer = null
    }
  }

  return {
    mode,
    capabilities,
    sessionId,
    expiresAt,
    defaultNoteId,
    notice,
    title,
    quota,
    isIsolated,
    bannerText,
    enterNormal,
    enterAdmin,
    enterDemo,
    enterTemplate,
    restoreFromStorage,
    can,
    refreshQuota,
    resetWorkspace,
    endDemoSession,
    endTemplateSession,
    stopHeartbeat,
  }
})
