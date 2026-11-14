/** Only server-issued, run-scoped descriptors can make a citation interactive. */
export interface AgentSource {
  citationId: string
  runId: number
  noteId: number
  sourceVersion?: number
}

export type LocatorStatus = 'current' | 'stale' | 'unavailable' | 'expired' | 'unlocatable'

export interface AgentCitationEvidence extends AgentSource {
  title?: string
  contentHash?: string
  sourceUpdatedAt?: string
  headingPath?: string | string[]
  excerpt?: string
  excerptHash?: string
  startOffset?: number
  endOffset?: number
  locatorStatus: LocatorStatus
  expiresAt?: string | number
}

const CITATION_ID = /^E([1-9]\d*)_([1-9]\d*)$/
const positiveInteger = (value: unknown): value is number =>
  typeof value === 'number' && Number.isSafeInteger(value) && value > 0

export function isCitationId(value: unknown): value is string {
  if (typeof value !== 'string') return false
  const match = CITATION_ID.exec(value)
  return !!match && positiveInteger(Number(match[1])) && positiveInteger(Number(match[2]))
}

function normalizeSource(value: unknown): AgentSource | null {
  if (!value || typeof value !== 'object') return null
  const item = value as Record<string, unknown>
  if (!isCitationId(item.citationId) || !positiveInteger(item.runId) || !positiveInteger(item.noteId)) return null
  if (Number(CITATION_ID.exec(item.citationId)![1]) !== item.runId) return null
  if (
    item.sourceVersion !== undefined &&
    (typeof item.sourceVersion !== 'number' || !Number.isSafeInteger(item.sourceVersion) || item.sourceVersion < 0)
  )
    return null
  return {
    citationId: item.citationId,
    runId: item.runId,
    noteId: item.noteId,
    ...(item.sourceVersion === undefined ? {} : { sourceVersion: item.sourceVersion as number }),
  }
}

export function normalizeSources(values: unknown): AgentSource[] {
  if (!Array.isArray(values)) return []
  const sources = new Map<string, AgentSource>()
  const conflicts = new Set<string>()
  for (const value of values) {
    const source = normalizeSource(value)
    if (!source || conflicts.has(source.citationId)) continue
    const previous = sources.get(source.citationId)
    if (
      previous &&
      (previous.noteId !== source.noteId ||
        (previous.sourceVersion !== undefined &&
          source.sourceVersion !== undefined &&
          previous.sourceVersion !== source.sourceVersion))
    ) {
      sources.delete(source.citationId)
      conflicts.add(source.citationId)
      continue
    }
    sources.set(source.citationId, { ...previous, ...source })
  }
  return [...sources.values()]
}

export function mergeSources(current: AgentSource[], next: AgentSource[]) {
  return normalizeSources([...current, ...next])
}

export function findCitation(sources: AgentSource[], citationId: string) {
  if (!isCitationId(citationId)) return undefined
  return normalizeSources(sources).find((source) => source.citationId === citationId)
}

/** Reject mismatched responses and discard all content on redacted responses. */
export function normalizeEvidence(value: unknown, source: AgentSource): AgentCitationEvidence | null {
  const descriptor = normalizeSource(value)
  if (
    !descriptor ||
    descriptor.citationId !== source.citationId ||
    descriptor.runId !== source.runId ||
    descriptor.noteId !== source.noteId ||
    (source.sourceVersion !== undefined &&
      descriptor.sourceVersion !== undefined &&
      descriptor.sourceVersion !== source.sourceVersion)
  )
    return null
  const item = value as Record<string, unknown>
  const status = item.locatorStatus
  if (!['current', 'stale', 'unavailable', 'expired', 'unlocatable'].includes(String(status))) return null
  const result: AgentCitationEvidence = { ...descriptor, locatorStatus: status as LocatorStatus }
  if (typeof item.expiresAt === 'string' || typeof item.expiresAt === 'number') result.expiresAt = item.expiresAt
  if (status === 'unavailable' || status === 'expired') return result
  for (const key of ['title', 'contentHash', 'sourceUpdatedAt', 'excerpt', 'excerptHash'] as const) {
    if (typeof item[key] === 'string') result[key] = item[key]
  }
  if (typeof item.headingPath === 'string') result.headingPath = item.headingPath
  else if (Array.isArray(item.headingPath) && item.headingPath.every((part) => typeof part === 'string'))
    result.headingPath = item.headingPath
  for (const key of ['startOffset', 'endOffset'] as const) {
    if (typeof item[key] === 'number') result[key] = item[key]
  }
  return result
}

export function isEvidenceExpired(evidence: AgentCitationEvidence, now = Date.now()) {
  const expiry = typeof evidence.expiresAt === 'number' ? evidence.expiresAt : Date.parse(evidence.expiresAt ?? '')
  return evidence.locatorStatus === 'expired' || (Number.isFinite(expiry) && expiry <= now)
}

export interface CitationNote {
  id: number
  version: number
  contentMd: string
}

export type CitationLocation =
  { exact: true; startOffset: number; endOffset: number } | { exact: false; reason: string }

function splitsSurrogate(text: string, offset: number) {
  const before = text.charCodeAt(offset - 1)
  const after = text.charCodeAt(offset)
  return before >= 0xd800 && before <= 0xdbff && after >= 0xdc00 && after <= 0xdfff
}

async function sha256(content: string) {
  const bytes = new TextEncoder().encode(content)
  const digest = await globalThis.crypto.subtle.digest('SHA-256', bytes)
  return Array.from(new Uint8Array(digest), (value) => value.toString(16).padStart(2, '0')).join('')
}

/** Offsets are UTF-16 code units, matching Java strings and textarea selections. */
export async function verifyCitationLocation(
  evidence: AgentCitationEvidence,
  note: CitationNote,
): Promise<CitationLocation> {
  const fail = (reason: string): CitationLocation => ({ exact: false, reason })
  if (isEvidenceExpired(evidence)) return fail('证据已过期，无法定位。')
  if (evidence.locatorStatus !== 'current') return fail('该证据不对应当前版本，仅显示历史原始片段。')
  if (note.id !== evidence.noteId) return fail('笔记与引用不一致，无法定位。')
  if (evidence.sourceVersion === undefined) return fail('缺少来源版本，无法验证当前原文。')
  if (note.version !== evidence.sourceVersion) return fail('笔记版本已变化，仅显示历史原始片段，不跳转当前近似位置。')
  if (typeof note.contentMd !== 'string') return fail('当前原文不可用。')
  const { startOffset: start, endOffset: end, excerpt } = evidence
  if (
    !Number.isSafeInteger(start) ||
    !Number.isSafeInteger(end) ||
    start === undefined ||
    end === undefined ||
    start < 0 ||
    end <= start ||
    end > note.contentMd.length ||
    typeof excerpt !== 'string' ||
    splitsSurrogate(note.contentMd, start) ||
    splitsSurrogate(note.contentMd, end)
  )
    return fail('缺少有效的 UTF-16 原文范围，无法精确定位。')
  if (note.contentMd.slice(start, end) !== excerpt) return fail('指定原文范围与历史片段不一致，无法精确定位。')
  if (!evidence.contentHash || !/^[a-fA-F0-9]{64}$/.test(evidence.contentHash))
    return fail('缺少完整原文的 SHA-256，无法验证定位。')
  try {
    if ((await sha256(note.contentMd)) !== evidence.contentHash.toLowerCase())
      return fail('完整原文 SHA-256 不一致，仅显示历史片段。')
    if (evidence.excerptHash && (await sha256(excerpt)) !== evidence.excerptHash.toLowerCase())
      return fail('历史片段 SHA-256 不一致，无法验证定位。')
  } catch {
    return fail('浏览器无法计算 SHA-256，不能验证精确定位。')
  }
  if (isEvidenceExpired(evidence)) return fail('证据已过期，无法定位。')
  return { exact: true, startOffset: start, endOffset: end }
}
