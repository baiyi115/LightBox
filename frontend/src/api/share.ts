import { request } from './http'
import type { NoteShareResponse, PublicNoteResponse, UpdateNoteShareRequest } from '@/types/api'

export function enableNoteShare(noteId: number, data: UpdateNoteShareRequest = {}) {
  return request<NoteShareResponse>({ url: `/notes/${noteId}/share`, method: 'post', data })
}

export function getNoteShare(noteId: number) {
  return request<NoteShareResponse>({ url: `/notes/${noteId}/share`, method: 'get' })
}

export function disableNoteShare(noteId: number) {
  return request<void>({ url: `/notes/${noteId}/share`, method: 'delete' })
}

export function getPublicNote(token: string) {
  return request<PublicNoteResponse>({ url: `/public/shares/${token}`, method: 'get' })
}
