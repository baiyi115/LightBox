import { reactive } from 'vue'

export interface ConfirmOptions {
  title: string
  message: string
  confirmText?: string
  cancelText?: string
  tone?: 'default' | 'danger'
}

export const confirmState = reactive({
  open: false,
  title: '',
  message: '',
  confirmText: '确认',
  cancelText: '取消',
  tone: 'default' as 'default' | 'danger',
  resolve: null as ((value: boolean) => void) | null,
})

export function confirmAction(options: ConfirmOptions): Promise<boolean> {
  confirmState.resolve?.(false)
  confirmState.title = options.title
  confirmState.message = options.message
  confirmState.confirmText = options.confirmText ?? '确认'
  confirmState.cancelText = options.cancelText ?? '取消'
  confirmState.tone = options.tone ?? 'default'
  confirmState.open = true
  return new Promise((resolve) => {
    confirmState.resolve = resolve
  })
}

export function closeConfirm(confirmed: boolean) {
  confirmState.open = false
  confirmState.resolve?.(confirmed)
  confirmState.resolve = null
}
