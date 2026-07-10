import { reactive } from 'vue'

interface UndoToastOptions {
  message: string
  undo: () => Promise<void>
  duration?: number
}

export const undoToastState = reactive({
  id: 0,
  open: false,
  message: '',
  busy: false,
  undo: null as (() => Promise<void>) | null,
})

let dismissTimer: ReturnType<typeof setTimeout> | null = null

export function showUndoToast(options: UndoToastOptions) {
  if (dismissTimer) clearTimeout(dismissTimer)
  undoToastState.id += 1
  undoToastState.open = true
  undoToastState.message = options.message
  undoToastState.busy = false
  undoToastState.undo = options.undo
  dismissTimer = setTimeout(closeUndoToast, options.duration ?? 6000)
}

export function closeUndoToast(expectedId?: number) {
  if (expectedId != null && undoToastState.id !== expectedId) return
  if (dismissTimer) clearTimeout(dismissTimer)
  dismissTimer = null
  undoToastState.open = false
  undoToastState.busy = false
  undoToastState.undo = null
}

export async function runUndoToastAction() {
  if (!undoToastState.undo || undoToastState.busy) return
  const actionId = undoToastState.id
  const undo = undoToastState.undo
  if (dismissTimer) clearTimeout(dismissTimer)
  dismissTimer = null
  undoToastState.busy = true
  try {
    await undo()
    closeUndoToast(actionId)
  } catch (error) {
    if (undoToastState.id === actionId) undoToastState.busy = false
    throw error
  }
}
