export interface ApiResponse<T> {
  code: number
  message: string
  data: T
}

export interface PageResponse<T> {
  pageNum: number
  pageSize: number
  total: number
  records: T[]
}

export interface UserProfile {
  id: number
  username: string
  email: string
  role?: string
}

export type RuntimeMode = 'NORMAL' | 'ADMIN' | 'DEMO' | 'TEMPLATE'
export type TokenScope = 'user' | 'demo' | 'template'

export interface DemoCapabilities {
  NOTE_EDIT?: boolean
  NOTE_DELETE?: boolean
  TAG_MANAGE?: boolean
  SHARE?: boolean
  IMAGE_UPLOAD?: boolean
  AGENT?: boolean
  AGENT_WRITE?: boolean
  [key: string]: boolean | undefined
}

export interface PublicDemoStatus {
  available: boolean
  title: string
  notice: string
  defaultNoteKey: string | null
  suggestedPrompts: string[]
  capabilities: DemoCapabilities
  sessionTtlMinutes: number
  /** No warm workspace is ready yet; entering now would return 503. */
  warmingUp: boolean
}

export interface DemoSessionCreate {
  sessionId: string
  accessToken: string
  tokenType: string
  expiresAt: string
  defaultNoteId: number | null
  aiQuota: number
  capabilities: DemoCapabilities
}

export interface DemoSessionStatus {
  sessionId: string
  status: string
  lastSeenAt: string
  expiresAt: string
}

/**
 * A preview code exchange answers while the workspace is still cloning:
 * PREPARING carries no token, and polling flips it to ACTIVE.
 */
export interface DemoPreviewSession {
  sessionId: string
  status: 'PREPARING' | 'ACTIVE'
  expiresAt: string
  accessToken: string | null
  tokenType: string | null
  defaultNoteId: number | null
  aiQuota: number | null
  capabilities: DemoCapabilities
}

export interface DemoQuota {
  sessionLimit: number
  sessionUsed: number
  sessionRemaining: number
  dailyLimit: number
  dailyUsed: number
  dailyRemaining: number
}

export interface DemoResetResult {
  defaultNoteId: number | null
}

export interface DemoConfig {
  enabled: boolean
  available: boolean
  templateUserId: number | null
  publishedReleaseId: number | null
  title: string
  notice: string
  defaultNoteKey: string | null
  suggestedPrompts: string[]
  capabilities: DemoCapabilities
  sessionTtlMinutes: number
  maxActiveSessions: number
  sessionAiQuota: number
  dailyAiQuota: number
  updatedAt: string | null
}

export interface DemoConfigUpdate {
  enabled: boolean
  title: string
  notice: string
  defaultNoteKey?: string | null
  suggestedPrompts: string[]
  capabilities: DemoCapabilities
  sessionTtlMinutes: number
  maxActiveSessions: number
  sessionAiQuota: number
  dailyAiQuota: number
}

export interface DemoRelease {
  id: number
  version: number
  snapshotSchemaVersion: number
  checksum: string
  status: string
  createdBy: number | null
  createdAt: string
  publishedAt: string | null
}

export interface DemoMetrics {
  enabled: boolean
  publishedReleaseId: number | null
  activeSessions: number
  publicSessions: number
  previewSessions: number
  maxActiveSessions: number
  dailyAiQuota: number
  dailyAiUsed: number
}

export interface DemoPreviewCode {
  code: string
  expiresAt: string
}

export interface DemoWorkspaceToken {
  accessToken: string
  tokenType: string
  userId: number
  expiresAt: string
}

export interface SiteConfig {
  registrationEnabled: boolean
  updatedBy: number | null
  updatedAt: string | null
}

export interface AdminAiConfig {
  id?: number | null
  baseUrl: string
  apiKey?: string
  apiKeyMasked?: string
  hasApiKey?: boolean
  configured?: boolean
  model: string
  embeddingModel?: string
  embeddingBaseUrl?: string | null
  embeddingApiKey?: string | null
  hasEmbeddingApiKey?: boolean
  vectorSearchEnabled?: boolean
  enabled: boolean
  dailyFreeQuota: number
  updatedBy?: number | null
  updatedAt?: string | null
}

export interface AdminAiConfigUpdate {
  baseUrl: string
  apiKey?: string | null
  model: string
  embeddingModel?: string | null
  embeddingBaseUrl?: string | null
  embeddingApiKey?: string | null
  vectorSearchEnabled?: boolean
  enabled: boolean
  dailyFreeQuota: number
}

export interface AdminAiConfigTestRequest {
  baseUrl?: string | null
  apiKey?: string | null
  model?: string | null
  embeddingModel?: string | null
  embeddingBaseUrl?: string | null
  embeddingApiKey?: string | null
  testType?: 'chat' | 'embedding' | null
}

export interface AdminAiConfigTestResponse {
  success: boolean
  model: string | null
  dimension?: number | null
  message: string
  latencyMs: number
}

export interface UserAiQuota {
  dailyQuota: number
  usedCount: number
  remainingQuota: number | null
  unlimited: boolean
}

export interface LoginResult {
  accessToken: string
  tokenType: string
  user: UserProfile
}

export interface TagResponse {
  id: number
  name: string
  color: string | null
}

export interface NoteSummary {
  id: number
  title: string
  icon?: string | null
  parentId: number | null
  sortOrder: number
  pinned: boolean
  tags: TagResponse[]
  updatedAt: string
  deletedAt: string | null
}

export interface NoteDetail {
  id: number
  title: string
  icon?: string | null
  /** A preset id or an absolute image URL; resolved to CSS by the editor. */
  cover?: string | null
  contentMd: string
  summary?: string | null
  summaryStale?: boolean
  summaryGeneratedAt?: string | null
  parentId: number | null
  sortOrder: number
  pinned: boolean
  /** Optimistic-lock version returned by the backend; required for conflict detection. */
  version: number
  tags: TagResponse[]
  /** Share state embedded in the detail read, so opening a note is one request. */
  share?: NoteShareResponse | null
  createdAt: string
  updatedAt: string
  deletedAt: string | null
}

/** What a save returns: the committed version, not an echo of the content. */
export interface NoteSaveResult {
  id: number
  title: string
  version: number
  updatedAt: string
}

export interface NoteTreeNode {
  id: number
  title: string
  icon?: string | null
  parentId: number | null
  sortOrder: number
  children: NoteTreeNode[]
}

export interface NoteRevision {
  id: number
  versionNo: number
  title: string
  excerpt: string
  contentMd?: string
  contentPlain?: string
  parentId?: number | null
  sortOrder?: number
  pinned?: boolean
  createdAt: string
}

export interface NoteBacklink {
  id: number
  title: string
  updatedAt: string
}

export interface NoteShare {
  noteId: number
  token: string | null
  enabled: boolean
  expiresAt: string | null
  createdAt: string | null
  updatedAt: string | null
}

export interface PublicNote {
  id: number
  title: string
  icon?: string | null
  cover?: string | null
  contentMd: string
  contentPlain: string
  tags: TagResponse[]
  updatedAt: string
}

export interface NoteSearchHit {
  noteId: number
  title: string
  icon?: string | null
  highlight: string
  /** Ancestor titles from the root down, joined with " / ". */
  path?: string
  updatedAt?: string
}

export interface VectorIndexTaskCount {
  status: string
  task_count: number
}

export interface VectorIndexStatus {
  available: boolean
  totalNotes: number
  sampledNotes: number
  sampledIndexed: number
  sampledMissingOrStale: number
  tasks: VectorIndexTaskCount[]
}

export interface VectorIndexRebuildResult {
  queued: number
  nextCursor: number
  hasMore: boolean
}

export interface ImageUploadResult {
  objectKey: string
  fileName: string
  contentType: string
  size: number
  url: string
  markdown: string
}

export interface RegisterPayload {
  username: string
  password: string
  email: string
}

export interface LoginPayload {
  username: string
  password: string
}

export interface CreateNotePayload {
  title: string
  contentMd: string
  parentId?: number | null
  sortOrder?: number | null
  pinned?: boolean
  tagIds?: number[]
  icon?: string | null
  cover?: string | null
}

/** Pin and tags have their own endpoints, so a content save never overwrites them. */
export interface UpdateNotePayload {
  title: string
  contentMd: string
  parentId?: number | null
  sortOrder?: number | null
  /** Optimistic-lock guard: the version the client last saw. 409 when outdated. */
  expectedVersion: number
}

export interface UpdateNoteMetaPayload {
  pinned?: boolean
  /** Omit to leave unchanged; an empty string clears the icon. */
  icon?: string | null
  /** Omit to leave unchanged; an empty string clears the cover. */
  cover?: string | null
}

/** Moving a page is navigation, not a content edit, so it carries no version. */
export interface MoveNotePayload {
  parentId: number | null
  /** Insert before this sibling; null appends to the end of the branch. */
  beforeId?: number | null
}

export interface NoteQuery {
  pageNum?: number
  pageSize?: number
  tagId?: number | null
  pinned?: boolean | null
}

export interface CreateTagPayload {
  name: string
  color?: string | null
}

export type UpdateTagPayload = CreateTagPayload

export interface BatchDeleteTagsPayload {
  tagIds: number[]
}

export interface UpdateNoteSharePayload {
  expiresAt?: string | null
}

export type LoginRequest = LoginPayload
export type RegisterRequest = RegisterPayload
export type LoginResponse = LoginResult
export type CreateNoteRequest = CreateNotePayload
export type UpdateNoteRequest = UpdateNotePayload
export type UpdateNoteMetaRequest = UpdateNoteMetaPayload
export type MoveNoteRequest = MoveNotePayload
export type CreateTagRequest = CreateTagPayload
export type UpdateTagRequest = UpdateTagPayload
export type BatchDeleteTagsRequest = BatchDeleteTagsPayload
export type NoteSearchItem = NoteSearchHit
export type NoteShareResponse = NoteShare
export type PublicNoteResponse = PublicNote
export type UpdateNoteShareRequest = UpdateNoteSharePayload
