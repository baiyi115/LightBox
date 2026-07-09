import { defineStore } from 'pinia'
import { ref } from 'vue'
import type { UserProfile } from '@/types/api'
import { authApi } from '@/api/auth'
import { AUTH_EXPIRED_EVENT, getToken as readToken, setToken as writeToken, clearToken } from '@/api/http'

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string>(readToken() ?? '')
  const user = ref<UserProfile | null>(null)

  function setToken(value: string) {
    token.value = value
    writeToken(value)
  }

  function resetState() {
    token.value = ''
    user.value = null
  }

  function clear() {
    resetState()
    clearToken()
  }

  window.addEventListener(AUTH_EXPIRED_EVENT, resetState)

  async function login(username: string, password: string) {
    const data = await authApi.login({ username, password })
    setToken(data.accessToken)
    user.value = data.user
    return data
  }

  async function register(username: string, password: string, email: string) {
    return authApi.register({ username, password, email })
  }

  async function fetchProfile() {
    user.value = await authApi.getCurrentUser()
    return user.value
  }

  function isAuthenticated() {
    return Boolean(token.value)
  }

  const logout = clear

  return { token, user, setToken, clear, logout, login, register, fetchProfile, isAuthenticated }
})
