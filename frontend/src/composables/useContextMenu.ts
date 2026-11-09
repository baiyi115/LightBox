import { reactive, type Component } from 'vue'
import { runAsyncAction } from '@/utils/asyncAction'

export interface ContextMenuItem {
  id: string
  label?: string
  hint?: string
  icon?: Component
  danger?: boolean
  disabled?: boolean
  separator?: boolean
  action?: () => void | Promise<void>
}

export const contextMenuState = reactive({
  open: false,
  x: 0,
  y: 0,
  items: [] as ContextMenuItem[],
  /** Keyboard-activated menus take focus; pointer-opened ones leave it put. */
  focusOnOpen: false,
})

export function showContextMenu(event: MouseEvent, items: ContextMenuItem[]) {
  event.preventDefault()
  event.stopPropagation()
  contextMenuState.x = event.clientX
  contextMenuState.y = event.clientY
  contextMenuState.items = items
  // `detail` is 0 for a right-click and for a keyboard-activated button.
  contextMenuState.focusOnOpen = event.detail === 0
  contextMenuState.open = true
}

export function closeContextMenu() {
  contextMenuState.open = false
}

export function runContextMenuItem(item: ContextMenuItem) {
  if (item.disabled || item.separator) return
  closeContextMenu()
  runAsyncAction(() => item.action?.(), '菜单操作失败')
}
