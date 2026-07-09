import { ElMessage } from 'element-plus/es/components/message/index'
import { isHandledError } from './handledError'

export function runAsyncAction<T>(action: () => T | Promise<T>, fallbackMessage = '操作失败'): void {
  void Promise.resolve()
    .then(action)
    .catch((error) => reportAsyncActionError(error, fallbackMessage))
}

export async function withAsyncAction<T>(
  action: () => T | Promise<T>,
  fallbackMessage = '操作失败',
): Promise<T | undefined> {
  try {
    return await action()
  } catch (error) {
    reportAsyncActionError(error, fallbackMessage)
    return undefined
  }
}

export function reportAsyncActionError(error: unknown, fallbackMessage = '操作失败'): void {
  if (isHandledError(error)) return
  ElMessage.error(getErrorMessage(error) || fallbackMessage)
}

function getErrorMessage(error: unknown): string {
  if (typeof error === 'string') return error
  if (!error || typeof error !== 'object') return ''
  const message = (error as { message?: unknown }).message
  return typeof message === 'string' ? message : ''
}
