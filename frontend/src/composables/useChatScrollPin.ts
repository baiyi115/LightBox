import { nextTick, ref } from 'vue'

export function useChatScrollPin(options?: { isGenerating?: () => boolean }) {
  const chatBodyRef = ref<HTMLElement | null>(null)
  let pinBottomUntil = 0
  let chatBodyResizeObserver: ResizeObserver | null = null
  const pinBottomTimers: number[] = []

  function clearPinBottomTimers() {
    while (pinBottomTimers.length) {
      window.clearTimeout(pinBottomTimers.pop())
    }
  }

  function isPinnedToBottom() {
    return Date.now() < pinBottomUntil
  }

  function applyScrollBottom(force: boolean) {
    const body = chatBodyRef.value
    if (!body) return
    const nearBottom = body.scrollHeight - body.scrollTop - body.clientHeight < 160
    if (force || nearBottom || isPinnedToBottom()) body.scrollTop = body.scrollHeight
  }

  function scrollToBottom(force: boolean) {
    const run = () => applyScrollBottom(force)
    void nextTick(() => {
      run()
      window.requestAnimationFrame(() => {
        run()
        window.requestAnimationFrame(run)
      })
    })
  }

  function pinThreadToBottom(durationMs = 480) {
    pinBottomUntil = Math.max(pinBottomUntil, Date.now() + durationMs)
    clearPinBottomTimers()
    scrollToBottom(true)
    for (const delay of [0, 48, 120, 220, 360]) {
      pinBottomTimers.push(window.setTimeout(() => scrollToBottom(true), delay))
    }
  }

  function ensureChatBodyObserver() {
    const body = chatBodyRef.value
    if (!body || chatBodyResizeObserver) return
    chatBodyResizeObserver = new ResizeObserver(() => {
      if (options?.isGenerating?.() || isPinnedToBottom()) applyScrollBottom(true)
    })
    chatBodyResizeObserver.observe(body)
  }

  function disconnectObserver() {
    chatBodyResizeObserver?.disconnect()
    chatBodyResizeObserver = null
  }

  function cleanup() {
    clearPinBottomTimers()
    disconnectObserver()
  }

  function resetPinState() {
    clearPinBottomTimers()
    pinBottomUntil = 0
  }

  return {
    chatBodyRef,
    pinThreadToBottom,
    ensureChatBodyObserver,
    scrollToBottom,
    clearPinBottomTimers,
    resetPinState,
    disconnectObserver,
    cleanup,
  }
}
