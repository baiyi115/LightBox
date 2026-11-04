import { nextTick, onBeforeUnmount, watch, type Ref } from 'vue'

const FOCUSABLE_SELECTOR = [
  'a[href]',
  'button:not([disabled])',
  'input:not([disabled])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  '[tabindex]:not([tabindex="-1"])',
].join(',')

const activeTraps: symbol[] = []

export function useFocusTrap(root: Ref<HTMLElement | null>, active: () => boolean) {
  const trapId = Symbol('focus-trap')
  let previousFocus: HTMLElement | null = null

  function activateTrap() {
    const existingIndex = activeTraps.indexOf(trapId)
    if (existingIndex >= 0) activeTraps.splice(existingIndex, 1)
    activeTraps.push(trapId)
  }

  function deactivateTrap() {
    const index = activeTraps.indexOf(trapId)
    if (index >= 0) activeTraps.splice(index, 1)
  }

  function focusFirst() {
    const container = root.value
    if (!container) return
    const first = container.querySelector<HTMLElement>(FOCUSABLE_SELECTOR)
    ;(first || container).focus()
  }

  function onKeydown(event: KeyboardEvent) {
    if (event.key !== 'Tab' || !active() || activeTraps.at(-1) !== trapId) return
    const container = root.value
    if (!container) return
    const focusable = [...container.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)].filter(
      (element) => !element.hidden && element.getClientRects().length > 0,
    )
    if (!focusable.length) {
      event.preventDefault()
      container.focus()
      return
    }
    const first = focusable[0]
    const last = focusable[focusable.length - 1]
    if (event.shiftKey && document.activeElement === first) {
      event.preventDefault()
      last.focus()
    } else if (!event.shiftKey && document.activeElement === last) {
      event.preventDefault()
      first.focus()
    }
  }

  watch(
    active,
    (open) => {
      if (open) {
        previousFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null
        activateTrap()
        document.addEventListener('keydown', onKeydown)
        void nextTick(focusFirst)
      } else {
        document.removeEventListener('keydown', onKeydown)
        deactivateTrap()
        previousFocus?.focus()
        previousFocus = null
      }
    },
    { immediate: true },
  )

  onBeforeUnmount(() => {
    document.removeEventListener('keydown', onKeydown)
    deactivateTrap()
    if (active()) previousFocus?.focus()
  })
}
