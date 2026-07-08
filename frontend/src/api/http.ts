import axios, { AxiosError, type AxiosInstance, type AxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus/es/components/message/index'
import type { ApiResponse } from '@/types/api'

const TOKEN_KEY = 'lightbox_token'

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

export function getToken(): string | null {
  return localStorage.getItem(TOKEN_KEY)
}

export function setToken(token: string): void {
  localStorage.setItem(TOKEN_KEY, token)
}

export function clearToken(): void {
  localStorage.removeItem(TOKEN_KEY)
}

const instance: AxiosInstance = axios.create({
  baseURL: normalizeApiBaseUrl(import.meta.env.VITE_API_BASE_URL),
  timeout: 30000,
})

instance.interceptors.request.use((config) => {
  const token = getToken()
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

// 后端统一返回 { code, message, data }，code === 0 为成功。
instance.interceptors.response.use(
  (response) => {
    const body = response.data as ApiResponse<unknown>
    // 二进制或非标准返回直接透传
    if (body == null || typeof body.code !== 'number') {
      return response
    }
    if (body.code === 0) {
      return response
    }
    ElMessage.error(body.message || '请求失败')
    return Promise.reject(new Error(body.message || `业务错误(code=${body.code})`))
  },
  (error: AxiosError<ApiResponse<unknown>>) => {
    const status = error.response?.status
    const message = error.response?.data?.message
    if (status === 401) {
      clearToken()
      if (!location.pathname.startsWith('/login')) {
        ElMessage.error('登录已过期，请重新登录')
        import('@/router').then(m => void m.default.replace({ name: 'login' }))
      }
    } else if (status === 503) {
      ElMessage.error(message || '搜索服务不可用，请确认 Elasticsearch 已启动')
    } else {
      ElMessage.error(message || error.message || '网络错误')
    }
    return Promise.reject(error)
  },
)

// 统一解包 data，调用方直接拿到业务数据。
export async function request<T>(config: AxiosRequestConfig): Promise<T> {
  const response = await instance.request<ApiResponse<T>>(config)
  return (response.data as ApiResponse<T>).data
}

export default instance

