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
})

export function showContextMenu(event: MouseEvent, items: ContextMenuItem[]) {
  event.preventDefault()
  event.stopPropagation()
  contextMenuState.x = event.clientX
  contextMenuState.y = event.clientY
  contextMenuState.items = items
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
