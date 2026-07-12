import { request } from './http'
import type { UserProfile } from '@/types/api'

export interface SetupStatus {
  needsSetup: boolean
}

export interface SetupAdminRequest {
  username: string
  email: string
  password: string
}

export function getSetupStatus() {
  return request<SetupStatus>({ url: '/public/setup/status', method: 'get' })
}

export function createInitialAdmin(data: SetupAdminRequest) {
  return request<UserProfile>({ url: '/public/setup/admin', method: 'post', data })
}
