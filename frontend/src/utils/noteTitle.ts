/** Display helpers for note titles. */
export function displayNoteTitle(title: string | null | undefined, fallback = '未命名笔记'): string {
  const text = (title ?? '').trim()
  return text || fallback
}
