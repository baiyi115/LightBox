import axios from 'axios'
import http, { request } from './http'
import type { LoginRequest, LoginResponse, RegisterRequest, UserAiQuota, UserProfile } from '@/types/api'

export function login(data: LoginRequest) {
  return request<LoginResponse>({ url: '/auth/login', method: 'post', data })
}

export function register(data: RegisterRequest) {
  return request<UserProfile>({ url: '/auth/register', method: 'post', data })
}

export function getCurrentUser() {
  return request<UserProfile>({ url: '/users/me', method: 'get' })
}

export function getUserAiQuota() {
  return request<UserAiQuota>({ url: '/users/me/ai-quota', method: 'get' })
}

/**
 * Best-effort server-side token revocation.
 *
 * Takes the token explicitly because the caller clears local storage first (so the
 * request interceptor can no longer supply it), and deliberately bypasses the shared
 * axios instance: this call is fire-and-forget, so a failure must not surface an error
 * toast or trip the 401 session-expiry handler while the user is already logging out.
 */
export function logout(token: string): Promise<void> {
  return axios
    .post(`${http.defaults.baseURL ?? '/api'}/auth/logout`, null, {
      headers: { Authorization: `Bearer ${token}` },
      timeout: 5000,
    })
    .then(() => undefined)
    .catch(() => undefined)
}

export const authApi = {
  login,
  register,
  getCurrentUser,
  getUserAiQuota,
  logout,
}
