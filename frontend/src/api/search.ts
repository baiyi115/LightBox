import { request } from './http'
import type {
  AiSearchAnswer,
  NoteSearchHit,
  PageResponse,
} from '@/types/api'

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

export function askAi(question: string) {
  return request<AiSearchAnswer>({ url: '/search/ask', method: 'post', data: { question } })
}
