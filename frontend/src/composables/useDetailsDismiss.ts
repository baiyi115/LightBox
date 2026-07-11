import { onBeforeUnmount, onMounted, type Ref } from 'vue'

/**
 * Close a native <details> menu when clicking outside it or pressing Escape.
 */
export function useDetailsDismiss(
  detailsRef: Ref<HTMLDetailsElement | null | undefined>,
  options: { onClose?: () => void } = {},
) {
  function close() {
    if (detailsRef.value?.open) {
      detailsRef.value.open = false
      options.onClose?.()
    }
  }

  function onPointerDown(event: PointerEvent) {
    const el = detailsRef.value
    if (!el?.open) return
    const target = event.target as Node | null
    if (target && el.contains(target)) return
    close()
  }

  function onKeydown(event: KeyboardEvent) {
    if (event.key === 'Escape') close()
  }

  onMounted(() => {
    window.addEventListener('pointerdown', onPointerDown, true)
    window.addEventListener('keydown', onKeydown, true)
  })

  onBeforeUnmount(() => {
    window.removeEventListener('pointerdown', onPointerDown, true)
    window.removeEventListener('keydown', onKeydown, true)
  })

  return { close }
}
