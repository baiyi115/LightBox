import type { FolderTreeNode } from '@/types/api'

export function findFolderName(folders: FolderTreeNode[], folderId: number): string | null {
  const stack = [...folders]
  while (stack.length) {
    const current = stack.shift()
    if (!current) continue
    if (current.id === folderId) return current.name
    stack.push(...(current.children ?? []))
  }
  return null
}
