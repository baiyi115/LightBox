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
  FOLDER_MANAGE?: boolean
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

export interface FolderTreeNode {
  id: number
  name: string
  parentId: number | null
  sortOrder: number
  children: FolderTreeNode[]
}

export interface NoteSummary {
  id: number
  title: string
  folderId: number | null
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
  contentMd: string
  summary?: string | null
  summaryStale?: boolean
  summaryGeneratedAt?: string | null
  folderId: number | null
  parentId: number | null
  sortOrder: number
  pinned: boolean
  /** Optimistic-lock version returned by the backend; required for conflict detection. */
  version: number
  tags: TagResponse[]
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
  parentId: number | null
  folderId: number | null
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
  folderId?: number | null
  parentId?: number | null
  sortOrder?: number
  pinned?: boolean
  createdAt: string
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
  contentMd: string
  contentPlain: string
  tags: TagResponse[]
  updatedAt: string
}

export interface NoteSearchHit {
  noteId: number
  title: string
  highlight: string
}

export interface AiSearchReference {
  index: number
  noteId: number
  title: string
  excerpt: string
}

export interface AiSearchAnswer {
  question: string
  answer: string
  references: AiSearchReference[]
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
  folderId?: number | null
  parentId?: number | null
  sortOrder?: number | null
  pinned?: boolean
  tagIds?: number[]
}

/** Pin and tags have their own endpoints, so a content save never overwrites them. */
export interface UpdateNotePayload {
  title: string
  contentMd: string
  folderId?: number | null
  parentId?: number | null
  sortOrder?: number | null
  /** Optimistic-lock guard: the version the client last saw. 409 when outdated. */
  expectedVersion: number
}

export interface UpdateNoteMetaPayload {
  pinned?: boolean
}

export interface NoteQuery {
  pageNum?: number
  pageSize?: number
  folderId?: number | null
  tagId?: number | null
  pinned?: boolean | null
}

export interface CreateFolderPayload {
  name: string
  parentId?: number | null
  sortOrder?: number
}

export interface UpdateFolderPayload {
  name: string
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
export type CreateFolderRequest = CreateFolderPayload
export type UpdateFolderRequest = UpdateFolderPayload
export type CreateTagRequest = CreateTagPayload
export type UpdateTagRequest = UpdateTagPayload
export type BatchDeleteTagsRequest = BatchDeleteTagsPayload
export type NoteSearchItem = NoteSearchHit
export type NoteShareResponse = NoteShare
export type PublicNoteResponse = PublicNote
export type UpdateNoteShareRequest = UpdateNoteSharePayload
