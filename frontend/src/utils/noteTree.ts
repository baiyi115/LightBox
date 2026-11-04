import type { NoteTreeNode } from '@/types/api'

export type PageDropPosition = 'before' | 'inside' | 'after'

export interface NoteTreeOption {
  id: number
  title: string
  depth: number
}

export function flattenNoteTree(nodes: NoteTreeNode[], depth = 0): NoteTreeOption[] {
  return nodes.flatMap((node) => [
    { id: node.id, title: node.title, depth },
    ...flattenNoteTree(node.children ?? [], depth + 1),
  ])
}

export function findNoteNode(nodes: NoteTreeNode[], noteId: number): NoteTreeNode | null {
  for (const node of nodes) {
    if (node.id === noteId) return node
    const found = findNoteNode(node.children ?? [], noteId)
    if (found) return found
  }
  return null
}

/** Ancestor pages from the root down to the note itself. */
export function findNotePath(nodes: NoteTreeNode[], noteId: number, trail: NoteTreeNode[] = []): NoteTreeNode[] {
  for (const node of nodes) {
    const nextTrail = [...trail, node]
    if (node.id === noteId) return nextTrail
    const found = findNotePath(node.children ?? [], noteId, nextTrail)
    if (found.length) return found
  }
  return []
}

export function collectNoteSubtreeIds(node: NoteTreeNode, ids: Set<number> = new Set()): Set<number> {
  ids.add(node.id)
  for (const child of node.children ?? []) {
    collectNoteSubtreeIds(child, ids)
  }
  return ids
}
