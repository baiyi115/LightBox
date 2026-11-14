import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import test from 'node:test'
import { findCitation, mergeSources, normalizeEvidence, verifyCitationLocation } from '../src/utils/agentCitation.ts'
import { parseMetadata, parseSources } from '../src/utils/agentMessage.ts'

const source = (ordinal = 1, extra = {}) => ({ citationId: `E7_${ordinal}`, runId: 7, noteId: 42, ...extra })
const hash = (value) => createHash('sha256').update(value, 'utf8').digest('hex')
const contentMd = '# 中文😀\n\n- **历史证据🚀**\n\n相同词语不是相同位置。\n'
const excerpt = '**历史证据🚀**'
const startOffset = contentMd.indexOf(excerpt)
const note = { id: 42, version: 3, contentMd }
const evidence = (extra = {}) => ({
  ...source(),
  sourceVersion: 3,
  contentHash: hash(contentMd),
  excerpt,
  excerptHash: hash(excerpt),
  startOffset,
  endOffset: startOffset + excerpt.length,
  locatorStatus: 'current',
  ...extra,
})

test('history/SSE admit only run-scoped descriptors; unknown/numeric/candidate refs never match', () => {
  const values = [
    source(1, { sourceVersion: 3, title: '缓存标题', excerpt: '缓存正文' }),
    source(2),
    null,
    42,
    { noteId: 42, title: 'legacy', index: 1 },
    { ref: 'E7_3', runId: 7, noteId: 42 },
    source(4, { runId: 8 }),
    source(5, { noteId: '42' }),
    source(6, { sourceVersion: -1 }),
  ]
  const expected = [source(1, { sourceVersion: 3 }), source(2)]
  assert.deepEqual(parseSources(JSON.stringify(values)), expected)
  assert.deepEqual(parseMetadata(JSON.stringify({ references: values })).sources, expected)
  for (const raw of ['null', '{}', 'not json']) assert.deepEqual(parseSources(raw), [])
  for (const id of ['42', '1', 'E07_1', 'E7_01', 'E7_1<script>', 'E8_1', 'E7_999'])
    assert.equal(findCitation(expected, id), undefined, id)
  assert.deepEqual(findCitation(expected, 'E7_1'), expected[0])
})

test('event/history merge keeps distinct citations for one note and rejects conflicting identities', () => {
  const history = [source(1), source(2, { sourceVersion: 3 })]
  const events = [source(1, { sourceVersion: 2 }), source(3, { sourceVersion: 3 }), source(2)]
  const merged = [source(1, { sourceVersion: 2 }), source(2, { sourceVersion: 3 }), source(3, { sourceVersion: 3 })]
  assert.deepEqual(mergeSources(history, events), merged)
  assert.deepEqual(mergeSources(merged, events), merged)
  assert.deepEqual(mergeSources([source()], [source(1, { noteId: 999 })]), [])
  assert.deepEqual(mergeSources([source(1, { sourceVersion: 2 })], [source(1, { sourceVersion: 3 })]), [])
})

test('mismatched evidence is rejected; unavailable/expired evidence never exposes cached content', () => {
  for (const extra of [
    { citationId: 'E7_2' },
    { runId: 8 },
    { noteId: 84 },
    { sourceVersion: 4 },
    { locatorStatus: 'invented' },
  ])
    assert.equal(normalizeEvidence(evidence(extra), source(1, { sourceVersion: 3 })), null)
  for (const locatorStatus of ['expired', 'unavailable']) {
    const result = normalizeEvidence(evidence({ title: 'private', body: 'private', locatorStatus }), source())
    assert.deepEqual(result, { ...source(), sourceVersion: 3, locatorStatus })
  }
})

test('UTF-16 original Markdown locates only with matching version, whole hash and exact slice', async () => {
  assert.deepEqual(await verifyCitationLocation(evidence(), note), {
    exact: true,
    startOffset,
    endOffset: startOffset + excerpt.length,
  })
  const emoji = contentMd.indexOf('😀')
  for (const [extra, current] of [
    [{}, { ...note, version: 4 }],
    [{}, { ...note, contentMd: `${contentMd}其他段落更新` }],
    [{ startOffset: [...contentMd.slice(0, startOffset)].length }, note],
    [{ startOffset: -1 }, note],
    [{ endOffset: startOffset }, note],
    [{ excerpt: '历史证据' }, note],
    [{ startOffset: emoji, endOffset: emoji + 1, excerpt: '\ud83d' }, note],
    [{ contentHash: undefined }, note],
    [{ sourceVersion: undefined }, note],
    [{ locatorStatus: 'stale' }, note],
    [{ locatorStatus: 'unlocatable' }, note],
    [{ locatorStatus: 'unavailable' }, note],
    [{ expiresAt: Date.now() - 1 }, note],
  ])
    assert.equal((await verifyCitationLocation(evidence(extra), current)).exact, false, JSON.stringify(extra))
})
