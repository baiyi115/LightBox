import { request } from './http'
import type { LoginRequest, LoginResponse, RegisterRequest, UserProfile } from '@/types/api'

export function login(data: LoginRequest) {
  return request<LoginResponse>({ url: '/auth/login', method: 'post', data })
}

export function register(data: RegisterRequest) {
  return request<UserProfile>({ url: '/auth/register', method: 'post', data })
}

export function getCurrentUser() {
  return request<UserProfile>({ url: '/users/me', method: 'get' })
}

// 聚合导出，供 store 以 authApi.xxx 调用
export const authApi = {
  login,
  register,
  getCurrentUser,
}
