import { request } from './http'
import type { BatchDeleteTagsRequest, CreateTagRequest, TagResponse, UpdateTagRequest } from '@/types/api'

export function listTags() {
  return request<TagResponse[]>({ url: '/tags', method: 'get' })
}

export function createTag(data: CreateTagRequest) {
  return request<number>({ url: '/tags', method: 'post', data })
}

export function updateTag(id: number, data: UpdateTagRequest) {
  return request<void>({ url: `/tags/${id}`, method: 'put', data })
}

export function deleteTag(id: number) {
  return request<void>({ url: `/tags/${id}`, method: 'delete' })
}

export function deleteTags(data: BatchDeleteTagsRequest) {
  return request<number>({ url: '/tags/batch-delete', method: 'post', data })
}

export function deleteUnusedTags() {
  return request<number>({ url: '/tags/unused/cleanup', method: 'post' })
}

export function bindNoteTags(noteId: number, tagIds: number[]) {
  return request<void>({ url: `/notes/${noteId}/tags`, method: 'post', data: { tagIds } })
}

export function unbindNoteTag(noteId: number, tagId: number) {
  return request<void>({ url: `/notes/${noteId}/tags/${tagId}`, method: 'delete' })
}
