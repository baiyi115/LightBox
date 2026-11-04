import http, { request } from './http'
import { saveBlob } from '@/utils/download'
export interface ImportResult {
  notes: Record<string, number>
  folders: number
  images: number
  warnings: string[]
}
export const importWorkspaceArchive = (file: File) => {
  const data = new FormData()
  data.append('file', file)
  return request<ImportResult>({ url: '/workspace/archive', method: 'post', data, timeout: 120000 })
}
export async function downloadWorkspaceArchive() {
  const response = await http.get<Blob>('/workspace/archive', { responseType: 'blob', timeout: 120000 })
  saveBlob(response.data, 'lightbox-workspace.zip')
}
