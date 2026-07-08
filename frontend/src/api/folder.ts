import { request } from './http'
import type { CreateFolderRequest, FolderTreeNode, UpdateFolderRequest } from '@/types/api'

export function getFolderTree() {
  return request<FolderTreeNode[]>({ url: '/folders/tree', method: 'get' })
}

export function createFolder(data: CreateFolderRequest) {
  return request<number>({ url: '/folders', method: 'post', data })
}

export function updateFolder(id: number, data: UpdateFolderRequest) {
  return request<void>({ url: `/folders/${id}`, method: 'put', data })
}

export function deleteFolder(id: number) {
  return request<void>({ url: `/folders/${id}`, method: 'delete' })
}
