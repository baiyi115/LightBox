import { onBeforeUnmount, watch } from 'vue'
import { isComposingKey } from '@/utils/keyboard'

/**
 * One Escape owner for stacked overlays.
 *
 * Every overlay that can be dismissed with Escape registers here while it is
 * open; a single capture-phase listener hands the key to the top of the stack
 * only. Without this, each component listens on `window` itself: closing the
 * search palette also closed the agent panel behind it, and the confirm dialog
 * had no owner at all.
 *
 * Callers that act on Escape themselves (the workspace's panel shortcuts) must
 * check {@link hasEscapeLayer} first so they stand down while a layer is open.
 */

type EscapeHandler = () => void

const layers: EscapeHandler[] = []
let listening = false

function onKeydown(event: KeyboardEvent) {
  if (event.key !== 'Escape' || isComposingKey(event)) return
  const top = layers[layers.length - 1]
  if (!top) return
  event.preventDefault()
  event.stopPropagation()
  top()
}

function ensureListening() {
  if (listening || typeof window === 'undefined') return
  window.addEventListener('keydown', onKeydown, true)
  listening = true
}

export function useEscapeLayer(active: () => boolean, onEscape: EscapeHandler) {
  ensureListening()
  let registered = false

  function sync(open: boolean) {
    if (open && !registered) {
      layers.push(onEscape)
      registered = true
    } else if (!open && registered) {
      const index = layers.indexOf(onEscape)
      if (index >= 0) layers.splice(index, 1)
      registered = false
    }
  }

  watch(active, sync, { immediate: true })
  onBeforeUnmount(() => sync(false))
}

export function hasEscapeLayer(): boolean {
  return layers.length > 0
}
