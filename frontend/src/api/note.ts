import http, { request } from './http'
import type {
  ApiResponse,
  CreateNoteRequest,
  MoveNoteRequest,
  NoteDetail,
  NoteBacklink,
  NoteQuery,
  NoteRevision,
  NoteSaveResult,
  NoteSummary,
  NoteTreeNode,
  PageResponse,
  TagResponse,
  UpdateNoteMetaRequest,
  UpdateNoteRequest,
} from '@/types/api'

export function createNote(data: CreateNoteRequest) {
  return request<number>({ url: '/notes', method: 'post', data })
}

export function updateNote(id: number, data: UpdateNoteRequest) {
  return request<NoteSaveResult>({ url: `/notes/${id}`, method: 'put', data })
}

export function deleteNote(id: number) {
  return request<void>({ url: `/notes/${id}`, method: 'delete' })
}

export function restoreNote(id: number) {
  return request<void>({ url: `/notes/${id}/restore`, method: 'post' })
}

export function purgeNote(id: number) {
  return request<void>({ url: `/notes/${id}/purge`, method: 'delete' })
}

export function getNoteDetail(id: number) {
  return request<NoteDetail>({ url: `/notes/${id}`, method: 'get' })
}

export function listNotes(params: NoteQuery) {
  return request<PageResponse<NoteSummary>>({ url: '/notes', method: 'get', params })
}

export function listTrash(params: NoteQuery) {
  return request<PageResponse<NoteSummary>>({ url: '/notes/trash', method: 'get', params })
}

/** The sidebar payload: page tree and tag list in one answer. */
export interface NoteTreePayload {
  nodes: NoteTreeNode[]
  tags: TagResponse[]
}

export interface NoteTreeResult {
  /** Null on 304: the caller keeps the tree it already holds. */
  tree: NoteTreeNode[] | null
  /** Null on 304, alongside the tree. */
  tags: TagResponse[] | null
  etag: string | null
  notModified: boolean
}

/**
 * The page tree carries a version ETag. Browsers do not revalidate authorized
 * XHR responses on their own, so the caller passes the previous ETag back and
 * gets a 304 (no body) when neither the tree nor the tags have changed: both
 * ride in one body and share the same version stamp.
 */
export async function listNoteTree(etag?: string | null): Promise<NoteTreeResult> {
  const response = await http.get<ApiResponse<NoteTreePayload>>('/notes/tree', {
    headers: etag ? { 'If-None-Match': etag } : undefined,
    validateStatus: (status) => status === 200 || status === 304,
  })
  if (response.status === 304) {
    return { tree: null, tags: null, etag: etag ?? null, notModified: true }
  }
  return {
    tree: response.data.data?.nodes ?? [],
    tags: response.data.data?.tags ?? [],
    etag: response.headers.etag ?? null,
    notModified: false,
  }
}

/** Drag-and-drop path: changes the tree position without bumping the content version. */
export function moveNote(id: number, data: MoveNoteRequest) {
  return request<void>({ url: `/notes/${id}/move`, method: 'post', data })
}

/** Display metadata only: does not bump the version, so an open editor keeps saving. */
export function patchNoteMeta(id: number, data: UpdateNoteMetaRequest) {
  return request<void>({ url: `/notes/${id}`, method: 'patch', data })
}

/** Downloads one page as Markdown, including its metadata frontmatter. */
export async function exportNoteMarkdown(id: number) {
  const response = await http.get<Blob>(`/notes/${id}/export`, { responseType: 'blob' })
  return response.data
}

/** Pages whose body links to this page, derived from content on save. */
export function listNoteBacklinks(id: number) {
  return request<NoteBacklink[]>({ url: `/notes/${id}/backlinks`, method: 'get' })
}

export function listNoteHistories(id: number, pageNum = 1, pageSize = 20) {
  return request<PageResponse<NoteRevision>>({
    url: `/notes/${id}/histories`,
    method: 'get',
    params: { pageNum, pageSize },
  })
}

export function getNoteHistory(id: number, historyId: number) {
  return request<NoteRevision>({ url: `/notes/${id}/histories/${historyId}`, method: 'get' })
}

export function restoreNoteHistory(id: number, historyId: number) {
  return request<void>({ url: `/notes/${id}/histories/${historyId}/restore`, method: 'post' })
}

export interface NoteTask {
  id: number
  taskType: string
  status: string
  attempts: number
  maxAttempts: number
  lastError?: string | null
}

export interface NoteAiStatus {
  summary?: string | null
  summaryStale?: boolean | null
  summaryGeneratedAt?: string | null
  tasks: NoteTask[]
}

export const getNoteTasks = (id: number) => request<NoteTask[]>({ url: `/notes/${id}/tasks`, method: 'get' })
export const getNoteAiStatus = (id: number) => request<NoteAiStatus>({ url: `/notes/${id}/ai-status`, method: 'get' })
export const retryNoteTask = (id: number, taskId: number) =>
  request<void>({ url: `/notes/${id}/tasks/${taskId}/retry`, method: 'post' })
export const regenerateNoteAi = (id: number) => request<void>({ url: `/notes/${id}/ai/regenerate`, method: 'post' })
