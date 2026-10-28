function parseDate(value: string | null | undefined): Date | null {
  if (!value) return null
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? null : date
}

function formatDateTime(value: string | null | undefined, empty: string): string {
  const date = parseDate(value)
  if (!date) return empty
  return date.toLocaleString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  })
}

export function formatTime(value?: string | null): string {
  return formatDateTime(value, '-')
}

/** Compact local-time "MM-DD HH:mm" for dense metadata rows and list captions. */
export function formatShortTime(value?: string | null): string {
  const date = parseDate(value)
  if (!date) return ''
  const pad = (part: number) => String(part).padStart(2, '0')
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

export function formatDate(value?: string | null): string {
  return formatDateTime(value, '')
}
