import axios, { AxiosError, type AxiosInstance, type AxiosRequestConfig } from 'axios'
import { toast } from '@/utils/toast'
import type { ApiResponse, TokenScope } from '@/types/api'
import { markHandledError } from '@/utils/handledError'

const USER_TOKEN_KEY = 'lightbox_token'
const DEMO_TOKEN_KEY = 'lightbox_demo_token'
const TEMPLATE_TOKEN_KEY = 'lightbox_template_token'
export const AUTH_EXPIRED_EVENT = 'lightbox:auth-expired'
let authExpiredNotified = false
let authExpiredRedirect: (() => unknown) | null = null
let activeScope: TokenScope = 'user'

function normalizeApiBaseUrl(rawBaseUrl: string | undefined): string {
  const fallback = '/api'
  if (!rawBaseUrl) {
    return fallback
  }

  const baseUrl = rawBaseUrl.trim().replace(/\/+$/, '')
  if (!baseUrl) {
    return fallback
  }

  return /\/api$/i.test(baseUrl) ? baseUrl : `${baseUrl}/api`
}

function storageFor(scope: TokenScope): Storage {
  return scope === 'user' ? localStorage : sessionStorage
}

function keyFor(scope: TokenScope): string {
  if (scope === 'demo') return DEMO_TOKEN_KEY
  if (scope === 'template') return TEMPLATE_TOKEN_KEY
  return USER_TOKEN_KEY
}

export function getTokenScope(): TokenScope {
  return activeScope
}

export function setTokenScope(scope: TokenScope): void {
  activeScope = scope
}

export function getToken(scope: TokenScope = activeScope): string | null {
  return storageFor(scope).getItem(keyFor(scope))
}

export function setToken(token: string, scope: TokenScope = activeScope): void {
  authExpiredNotified = false
  storageFor(scope).setItem(keyFor(scope), token)
  activeScope = scope
}

export function clearToken(scope?: TokenScope): void {
  if (scope) {
    storageFor(scope).removeItem(keyFor(scope))
    return
  }
  localStorage.removeItem(USER_TOKEN_KEY)
  sessionStorage.removeItem(DEMO_TOKEN_KEY)
  sessionStorage.removeItem(TEMPLATE_TOKEN_KEY)
}

export function isHttpStatus(error: unknown, status: number): boolean {
  return axios.isAxiosError(error) && error.response?.status === status
}

export function setAuthExpiredRedirect(handler: () => unknown): void {
  authExpiredRedirect = handler
}

export function expireAuthSession(): void {
  const scope = activeScope
  clearToken(scope)
  window.dispatchEvent(new CustomEvent(AUTH_EXPIRED_EVENT, { detail: { scope } }))
  if (authExpiredNotified) return
  authExpiredNotified = true
  if (scope === 'demo') {
    toast.error('演示会话已过期')
  } else if (scope === 'template') {
    toast.error('模板会话已过期')
  } else {
    toast.error('登录已过期，请重新登录')
  }
  void Promise.resolve(authExpiredRedirect?.()).catch(() => undefined)
}

const instance: AxiosInstance = axios.create({
  baseURL: normalizeApiBaseUrl(import.meta.env.VITE_API_BASE_URL),
  timeout: 30000,
})

/**
 * `silent` suppresses the automatic error toast, for requests whose failure the
 * caller handles itself (probing whether a saved id is still valid).
 */
export interface ApiRequestConfig extends AxiosRequestConfig {
  silent?: boolean
}

function isSilent(config: AxiosRequestConfig | undefined): boolean {
  return Boolean((config as ApiRequestConfig | undefined)?.silent)
}

instance.interceptors.request.use((config) => {
  const token = getToken()
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

instance.interceptors.response.use(
  (response) => {
    const body = response.data as ApiResponse<unknown>
    if (body == null || typeof body.code !== 'number') {
      return response
    }
    if (body.code === 0) {
      return response
    }
    if (!isSilent(response.config)) {
      toast.error(body.message || '请求失败')
    }
    return Promise.reject(markHandledError(new Error(body.message || `业务错误(code=${body.code})`)))
  },
  (error: AxiosError<ApiResponse<unknown>>) => {
    const status = error.response?.status
    const message = error.response?.data?.message
    const requestUrl = error.config?.url || ''
    // Login/register return business 401 for bad credentials; do not treat as session expiry.
    const isCredentialAuthRequest = /\/auth\/(login|register)\b/.test(requestUrl)
    if (status === 401 && !isCredentialAuthRequest) {
      expireAuthSession()
    } else if (status === 409 && /^\/notes\/\d+$/.test(requestUrl)) {
      // Note save conflicts are surfaced by the editor's conflict dialog.
    } else if (status === 503) {
      if (!isSilent(error.config)) {
        toast.error(message || '服务暂时不可用，请稍后重试')
      }
    } else if (!isSilent(error.config)) {
      // Axios messages are English ("Network Error", "timeout of 10000ms
      // exceeded"); only a server-authored message is safe to show as-is.
      toast.error(message || fallbackErrorMessage(error))
    }
    return Promise.reject(markHandledError(error))
  },
)

function fallbackErrorMessage(error: AxiosError): string {
  if (error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT') return '请求超时，请稍后重试'
  if (!error.response) return '网络连接失败，请检查网络后重试'
  return '请求失败，请稍后重试'
}

export async function request<T>(config: ApiRequestConfig): Promise<T> {
  const response = await instance.request<ApiResponse<T>>(config)
  return (response.data as ApiResponse<T>).data
}

export default instance
