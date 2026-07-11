/**
 * Page emoji is stored as an optional Unicode prefix in note.title
 * (no backend schema change). Display paths should split it for UI.
 */
const EMOJI_PREFIX =
  /^(\p{Extended_Pictographic}(?:\uFE0F|\u200D\p{Extended_Pictographic})*)(?:\uFE0F)?\s+(.*)$/u

export function splitNoteTitle(title: string | null | undefined): { emoji: string | null; text: string } {
  const raw = (title ?? '').trim()
  if (!raw) return { emoji: null, text: '' }
  const match = raw.match(EMOJI_PREFIX)
  if (!match) return { emoji: null, text: raw }
  return { emoji: match[1], text: (match[2] ?? '').trim() }
}

export function joinNoteTitle(emoji: string | null | undefined, text: string | null | undefined): string {
  const clean = (text ?? '').trim()
  const icon = (emoji ?? '').trim()
  if (icon && clean) return `${icon} ${clean}`
  if (icon) return icon
  return clean
}

export function displayNoteTitle(title: string | null | undefined, fallback = '未命名笔记'): string {
  const { text } = splitNoteTitle(title)
  return text || fallback
}

/** Curated set for the page icon picker (Notion-like, offline). */
export const PAGE_EMOJI_OPTIONS = [
  '📖', '📝', '📄', '📋', '📊', '💡', '🔥', '🚀',
  '⭐', '🎯', '📌', '🔒', '🔑', '📎', '🎨', '💻',
  '📱', '🌐', '🌍', '🏠', '🌿', '🌸', '🌻', '🌙',
  '☀️', '🌞', '⛅', '🌧️', '🌈', '🌊', '⚡', '💧',
  '❤️', '💚', '💛', '💜', '💝', '💎', '🎁', '🎉'
] as const
