import { ref } from 'vue'

/** Cover presets are stored by id, so the palette can change without rewriting pages. */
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

/** Resolves a stored cover (preset id or image URL) to a CSS background. */
export function coverBackground(cover: string | null | undefined) {
  if (!cover) return null
  const preset = COVER_PRESETS.find((item) => item.id === cover)
  if (preset) return preset.value
  if (/^https?:\/\//.test(cover)) {
    return `url("${cover.replace(/"/g, '%22')}") center / cover no-repeat`
  }
  return null
}

export function usePageCover() {
  const pageCover = ref<string | null>(null)
  const coverPickerOpen = ref(false)
  const coverPresets = COVER_PRESETS

  function loadPageCover(cover: string | null | undefined) {
    pageCover.value = cover || null
  }

  function setPageCover(value: string | null) {
    pageCover.value = value
    coverPickerOpen.value = false
  }

  function toggleCoverPicker() {
    coverPickerOpen.value = !coverPickerOpen.value
  }

  return {
    pageCover,
    coverPickerOpen,
    coverPresets,
    loadPageCover,
    setPageCover,
    toggleCoverPicker,
  }
}
