const HANDLED_ERROR_FLAG = '__lightboxHandled'

interface HandledErrorLike {
  [HANDLED_ERROR_FLAG]?: true
}

export function markHandledError<T>(error: T): T {
  if (error && typeof error === 'object') {
    Object.defineProperty(error, HANDLED_ERROR_FLAG, {
      configurable: true,
      enumerable: false,
      value: true,
    })
  }
  return error
}

export function isHandledError(error: unknown): boolean {
  return Boolean(error && typeof error === 'object' && (error as HandledErrorLike)[HANDLED_ERROR_FLAG])
}
