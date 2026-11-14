import assert from 'node:assert/strict'
import test from 'node:test'
import { recoverAgentRun } from '../src/utils/agentRecovery.ts'

const stored = (seq, runId = 7) => ({
  runId,
  seq,
  eventType: 'thinking',
  payloadJson: JSON.stringify({ type: 'thinking', data: `step-${seq}` }),
})
const snapshot = (status = 'RUNNING', highWatermark = 3, runId = 7) => ({
  run: { id: runId, conversationId: 1, assistantMessageId: 20, status },
  highWatermark,
  eventsComplete: true,
  pendingActions: [],
})
function setup(extra = {}) {
  const controller = new AbortController()
  const events = []
  const snapshots = []
  const reconciled = []
  return {
    controller,
    events,
    snapshots,
    reconciled,
    options: {
      signal: controller.signal,
      snapshot: async () => snapshot('SUCCEEDED'),
      page: async (runId) => ({
        events: [stored(1, runId), stored(2, runId), stored(3, runId)],
        nextSeq: 3,
        hasMore: false,
      }),
      onSnapshot: (s, changed) => snapshots.push([s, changed]),
      onEvent: (e) => events.push(e),
      reconcile: async (s) => reconciled.push(s),
      wait: async () => {},
      ...extra,
    },
  }
}

test('bounded pages use snapshot horizon and deduplicate repeated boundaries', async () => {
  const calls = []
  const f = setup({
    page: async (runId, after, through) => {
      calls.push([runId, after, through])
      return after === 0
        ? { events: [stored(1), stored(2)], nextSeq: 2, hasMore: true }
        : { events: [stored(2), stored(3)], nextSeq: 3, hasMore: false }
    },
  })
  assert.equal(await recoverAgentRun(f.options), 'settled')
  assert.deepEqual(calls, [
    [7, 0, 3],
    [7, 2, 3],
  ])
  assert.deepEqual(
    f.events.map((e) => [e.runId, e.seq]),
    [
      [7, 1],
      [7, 2],
      [7, 3],
    ],
  )
  assert.equal(f.reconciled.length, 1)
})

test('new committed events after an earlier horizon are caught on next poll', async () => {
  let polls = 0
  const f = setup({
    snapshot: async () => snapshot(++polls === 1 ? 'RUNNING' : 'SUCCEEDED', polls === 1 ? 2 : 3),
    page: async (_runId, after, through) => ({
      events: Array.from({ length: through - after }, (_, i) => stored(after + i + 1)),
      nextSeq: through,
      hasMore: false,
    }),
  })
  await recoverAgentRun(f.options)
  assert.deepEqual(
    f.events.map((e) => e.seq),
    [1, 2, 3],
  )
  assert.equal(polls, 2)
})

test('same seq on a new run has different identity and is replayed', async () => {
  let polls = 0
  const f = setup({
    snapshot: async () => snapshot(++polls === 1 ? 'RUNNING' : 'SUCCEEDED', 1, polls === 1 ? 7 : 8),
    page: async (id) => ({ events: [stored(1, id)], nextSeq: 1, hasMore: false }),
  })
  await recoverAgentRun(f.options)
  assert.deepEqual(
    f.events.map((e) => [e.runId, e.seq]),
    [
      [7, 1],
      [8, 1],
    ],
  )
})

test('waiting approval reconciles without invoking any mutation', async () => {
  const f = setup({
    snapshot: async () => ({ ...snapshot('WAITING_APPROVAL', 0), pendingActions: [{ actionId: 'a' }] }),
  })
  await recoverAgentRun(f.options)
  assert.equal(f.events.length, 0)
  assert.equal(f.reconciled[0].pendingActions[0].actionId, 'a')
})

test('abort between request and response prevents all late callbacks', async () => {
  const f = setup()
  f.options.snapshot = async () => {
    f.controller.abort()
    return snapshot()
  }
  await assert.rejects(recoverAgentRun(f.options), { name: 'AbortError' })
  assert.equal(f.snapshots.length + f.events.length + f.reconciled.length, 0)
})

test('abort during pagination never emits stale events or reconciles messages', async () => {
  const f = setup()
  f.options.page = async () => {
    f.controller.abort()
    return { events: [stored(1)], nextSeq: 1, hasMore: false }
  }
  await assert.rejects(recoverAgentRun(f.options), { name: 'AbortError' })
  assert.equal(f.events.length + f.reconciled.length, 0)
})

test('polling pauses without changing or cancelling run execution', async () => {
  const f = setup({ snapshot: async () => snapshot('RUNNING', 0), maxPolls: 2 })
  assert.equal(await recoverAgentRun(f.options), 'paused')
  assert.equal(f.snapshots.length, 2)
  assert.equal(f.reconciled.length, 0)
})

test('cursor jump, nonadvancing page and wrong ownership are rejected', async () => {
  for (const page of [
    { events: [stored(1)], nextSeq: 3, hasMore: false },
    { events: [], nextSeq: 0, hasMore: true },
    { events: [stored(1, 99)], nextSeq: 1, hasMore: false },
  ]) {
    const f = setup({ page: async () => page })
    await assert.rejects(recoverAgentRun(f.options), /Invalid/)
    assert.equal(f.reconciled.length, 0)
  }
})

test('missing history never silently marks a snapshot as caught up', async () => {
  const f = setup({ page: async () => ({ events: [stored(1)], nextSeq: 1, hasMore: false }) })
  await assert.rejects(recoverAgentRun(f.options), /horizon/)
})

test('unlinked early run waits without losing durable events', async () => {
  let polls = 0
  const f = setup({
    snapshot: async () =>
      ++polls === 1 ? { ...snapshot(), run: { ...snapshot().run, assistantMessageId: null } } : snapshot('SUCCEEDED'),
  })
  await recoverAgentRun(f.options)
  assert.equal(f.events.length, 3)
})

test('terminal run with incomplete history still reconciles authoritative messages', async () => {
  const f = setup({ snapshot: async () => ({ ...snapshot('FAILED'), eventsComplete: false }) })
  await recoverAgentRun(f.options)
  assert.equal(f.reconciled[0].eventsComplete, false)
})

test('complete history rejects a committed gap or out-of-order rows', async () => {
  for (const events of [
    [stored(1), stored(3)],
    [stored(1), stored(2), stored(1)],
  ]) {
    const f = setup({ page: async () => ({ events, nextSeq: 3, hasMore: false, eventsComplete: true }) })
    await assert.rejects(recoverAgentRun(f.options), /Missing|Unordered/)
    assert.equal(f.reconciled.length, 0)
  }
})
