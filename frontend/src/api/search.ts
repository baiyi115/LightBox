import { request } from './http'
import type { NoteSearchHit, PageResponse } from '@/types/api'

export interface SearchNotesParams {
  keyword: string
  pageNum?: number
  pageSize?: number
}

export function searchNotes(params: SearchNotesParams, signal?: AbortSignal) {
  return request<PageResponse<NoteSearchHit>>({
    url: '/search/notes',
    method: 'get',
    params: { pageNum: 1, pageSize: 20, ...params },
    signal,
  })
}
