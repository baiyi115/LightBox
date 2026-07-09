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
  contentPlain: string
  folderId: number | null
  parentId: number | null
  sortOrder: number
  pinned: boolean
  tags: TagResponse[]
  createdAt: string
  updatedAt: string
  deletedAt: string | null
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

export type UpdateNotePayload = CreateNotePayload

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
export type CreateFolderRequest = CreateFolderPayload
export type UpdateFolderRequest = UpdateFolderPayload
export type CreateTagRequest = CreateTagPayload
export type UpdateTagRequest = UpdateTagPayload
export type BatchDeleteTagsRequest = BatchDeleteTagsPayload
export type NoteSearchItem = NoteSearchHit
export type NoteShareResponse = NoteShare
export type PublicNoteResponse = PublicNote
export type UpdateNoteShareRequest = UpdateNoteSharePayload
