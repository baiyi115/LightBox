import { ref } from 'vue'

const COVER_KEY_PREFIX = 'lightbox_note_cover_'

export const COVER_PRESETS = [
  { id: 'slate', label: 'slate', value: 'linear-gradient(135deg, #d7dbe2 0%, #eef1f5 55%, #f7f7f5 100%)' },
  { id: 'sand', label: 'sand', value: 'linear-gradient(135deg, #e8dfd0 0%, #f4eee4 55%, #faf7f2 100%)' },
  { id: 'mist', label: 'mist', value: 'linear-gradient(135deg, #c9d7ea 0%, #e4edf8 55%, #f5f8fc 100%)' },
  { id: 'sage', label: 'sage', value: 'linear-gradient(135deg, #c9ddd0 0%, #e4f0e8 55%, #f4faf6 100%)' },
  { id: 'blush', label: 'blush', value: 'linear-gradient(135deg, #ebcfcf 0%, #f6e8e8 55%, #fcf6f6 100%)' },
  { id: 'lavender', label: 'lavender', value: 'linear-gradient(135deg, #d8d0ea 0%, #ece7f7 55%, #f8f6fc 100%)' },
  { id: 'amber', label: 'amber', value: 'linear-gradient(135deg, #ecd7ad 0%, #f7ebcf 55%, #fcf7ea 100%)' },
  { id: 'solid-soft', label: 'soft', value: '#f0f0ed' },
] as const

export type CoverPreset = (typeof COVER_PRESETS)[number]

export function usePageCover() {
  const pageCover = ref<string | null>(null)
  const coverPickerOpen = ref(false)
  const coverPickerEl = ref<HTMLElement>()
  const coverPresets = COVER_PRESETS

  function coverKey(noteId: number) {
    return `${COVER_KEY_PREFIX}${noteId}`
  }

  function loadPageCover(noteId: number | null | undefined) {
    if (noteId == null) {
      pageCover.value = null
      return
    }
    try {
      pageCover.value = localStorage.getItem(coverKey(noteId))
    } catch {
      pageCover.value = null
    }
  }

  function setPageCover(value: string | null, noteId?: number | null) {
    pageCover.value = value
    coverPickerOpen.value = false
    if (noteId == null) return
    try {
      if (value) localStorage.setItem(coverKey(noteId), value)
      else localStorage.removeItem(coverKey(noteId))
    } catch {
      /* ignore quota / private mode */
    }
  }

  function toggleCoverPicker() {
    coverPickerOpen.value = !coverPickerOpen.value
  }

  return {
    pageCover,
    coverPickerOpen,
    coverPickerEl,
    coverPresets,
    loadPageCover,
    setPageCover,
    toggleCoverPicker,
  }
}
