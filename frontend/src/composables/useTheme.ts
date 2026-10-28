import { computed, ref } from 'vue'

export type Theme = 'light' | 'dark'

const STORAGE_KEY = 'lb-theme'

const prefersDark =
  typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia('(prefers-color-scheme: dark)')
    : null

function readStored(): Theme | null {
  try {
    const value = localStorage.getItem(STORAGE_KEY)
    return value === 'light' || value === 'dark' ? value : null
  } catch {
    return null
  }
}

/**
 * The first visit follows the OS preference; after that the explicit choice
 * wins. index.html applies the same rule before first paint so the app never
 * flashes a light canvas on the way into dark mode.
 */
const theme = ref<Theme>(readStored() ?? (prefersDark?.matches ? 'dark' : 'light'))

function apply(next: Theme) {
  theme.value = next
  document.documentElement.dataset.theme = next
}

export function initTheme() {
  apply(theme.value)
  prefersDark?.addEventListener('change', (event) => {
    // Only a user who never picked a side follows the system.
    if (readStored()) return
    apply(event.matches ? 'dark' : 'light')
  })
}

export function useTheme() {
  const isDark = computed(() => theme.value === 'dark')

  function setTheme(next: Theme) {
    apply(next)
    try {
      localStorage.setItem(STORAGE_KEY, next)
    } catch {
      // Private mode / storage disabled: the choice just does not persist.
    }
  }

  function toggleTheme() {
    setTheme(isDark.value ? 'light' : 'dark')
  }

  return { theme, isDark, setTheme, toggleTheme }
}
