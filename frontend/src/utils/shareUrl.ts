const PUBLIC_SHARE_BASE_URL = window.location.origin

export function buildPublicShareUrl(token?: string | null) {
  return token ? `${PUBLIC_SHARE_BASE_URL}/share/${token}` : ''
}

export function compactShareUrl(url: string, maxLength = 42) {
  if (!url || url.length <= maxLength) return url
  return `${url.slice(0, 28)}...${url.slice(-8)}`
}
