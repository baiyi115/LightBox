import type { AgentEvent, AgentEventPage, AgentRecoverySnapshot } from '../api/agent'

export function isRunActive(snapshot: AgentRecoverySnapshot): boolean {
  return snapshot.run?.status === 'CREATED' || snapshot.run?.status === 'RUNNING'
}

interface RecoveryOptions {
  signal: AbortSignal
  snapshot: () => Promise<AgentRecoverySnapshot>
  page: (runId: number, afterSeq: number, throughSeq: number) => Promise<AgentEventPage>
  onSnapshot: (snapshot: AgentRecoverySnapshot, changedRun: boolean) => void
  onEvent: (event: AgentEvent) => void
  reconcile: (snapshot: AgentRecoverySnapshot) => Promise<void>
  wait?: (signal: AbortSignal) => Promise<void>
  maxPolls?: number
}

function checkCancelled(signal: AbortSignal) {
  if (signal.aborted) throw new DOMException('Recovery cancelled', 'AbortError')
}

function waitForPoll(signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    const cancel = () => {
      clearTimeout(timer)
      reject(new DOMException('Recovery cancelled', 'AbortError'))
    }
    const timer = setTimeout(() => {
      signal.removeEventListener('abort', cancel)
      resolve()
    }, 2000)
    signal.addEventListener('abort', cancel, { once: true })
    if (signal.aborted) cancel()
  })
}

/** Read-only recovery. No chat, tool, approval or retry callback is available here. */
export async function recoverAgentRun(options: RecoveryOptions): Promise<'settled' | 'paused'> {
  let runId: number | null = null
  let cursor = 0
  // Bounded automatic polling, not a run execution budget. The UI offers explicit refresh afterwards.
  const maxPolls = options.maxPolls ?? 60
  for (let poll = 0; poll < maxPolls; poll++) {
    checkCancelled(options.signal)
    const snapshot = await options.snapshot()
    checkCancelled(options.signal)
    const changedRun = snapshot.run?.id !== runId
    if (changedRun) {
      runId = snapshot.run?.id ?? null
      cursor = 0
    }
    options.onSnapshot(snapshot, changedRun)
    // A newly-created run may not have its assistant row linked yet. Do not consume its events too early.
    if (snapshot.run?.assistantMessageId != null) {
      const horizon = snapshot.highWatermark
      while (cursor < horizon) {
        const page = await options.page(snapshot.run.id, cursor, horizon)
        checkCancelled(options.signal)
        const before = cursor
        let previous = -1
        for (const stored of page.events) {
          if (stored.runId !== snapshot.run.id || !Number.isSafeInteger(stored.seq) || stored.seq > horizon) {
            throw new Error('Invalid recovery event identity')
          }
          if (stored.seq < previous) throw new Error('Unordered recovery events')
          previous = stored.seq
          // Duplicate rows, including a repeated boundary from a retry, are harmless.
          if (stored.seq <= cursor) continue
          if (snapshot.eventsComplete && page.eventsComplete !== false && stored.seq !== cursor + 1) {
            throw new Error('Missing committed recovery event')
          }
          const event = JSON.parse(stored.payloadJson) as AgentEvent
          if (event.type !== stored.eventType || event.type === 'answer_delta') {
            throw new Error('Invalid durable event payload')
          }
          options.onEvent({ ...event, runId: stored.runId, seq: stored.seq })
          cursor = stored.seq
        }
        // Do not silently accept a cursor that skips events or a page that cannot advance.
        if (page.nextSeq !== cursor || cursor <= before) {
          throw new Error('Invalid recovery page cursor')
        }
        if (cursor < horizon && !page.hasMore) throw new Error('Recovery horizon could not be reached')
      }
    }
    if (!isRunActive(snapshot)) {
      // The terminal snapshot is observed only after the final message transaction committed.
      await options.reconcile(snapshot)
      checkCancelled(options.signal)
      return 'settled'
    }
    if (poll + 1 < maxPolls) await (options.wait ?? waitForPoll)(options.signal)
  }
  return 'paused'
}
