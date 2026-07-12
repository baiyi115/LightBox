import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import type { UserProfile } from '@/types/api'
import { authApi } from '@/api/auth'
import {
  AUTH_EXPIRED_EVENT,
  clearToken,
  getToken as readToken,
  setToken as writeToken,
  setTokenScope,
} from '@/api/http'

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string>(readToken('user') ?? '')
  const user = ref<UserProfile | null>(null)

  const isAdmin = computed(() => user.value?.role === 'ADMIN')

  function setToken(value: string) {
    token.value = value
    writeToken(value, 'user')
    setTokenScope('user')
  }

  function resetState() {
    token.value = ''
    user.value = null
  }

  function clear() {
    resetState()
    clearToken('user')
  }

  window.addEventListener(AUTH_EXPIRED_EVENT, ((event: CustomEvent<{ scope?: string }>) => {
    if (!event.detail?.scope || event.detail.scope === 'user') {
      resetState()
    }
  }) as EventListener)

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
    setTokenScope('user')
    user.value = await authApi.getCurrentUser()
    return user.value
  }

  function isAuthenticated() {
    return Boolean(token.value || readToken('user'))
  }

  function hydrateFromStorage() {
    const stored = readToken('user')
    if (stored) {
      token.value = stored
    }
  }

  const logout = clear

  return {
    token,
    user,
    isAdmin,
    setToken,
    clear,
    logout,
    login,
    register,
    fetchProfile,
    isAuthenticated,
    hydrateFromStorage,
  }
})
