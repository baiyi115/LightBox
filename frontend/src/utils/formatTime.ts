function formatDateTime(value: string | null | undefined, empty: string): string {
  if (!value) return empty
  const date = new Date(value)
  if (isNaN(date.getTime())) return empty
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

export function formatDate(value?: string | null): string {
  return formatDateTime(value, '')
}
