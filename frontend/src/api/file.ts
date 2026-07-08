import { request } from './http'
import type { ImageUploadResult } from '@/types/api'

export function uploadImage(file: File) {
  const formData = new FormData()
  formData.append('file', file)
  return request<ImageUploadResult>({
    url: '/files/images',
    method: 'post',
    data: formData,
    headers: { 'Content-Type': 'multipart/form-data' },
  })
}
