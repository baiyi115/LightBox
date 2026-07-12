import { request } from './http'
import type {
  DemoQuota,
  DemoResetResult,
  DemoSessionCreate,
  DemoSessionStatus,
  PublicDemoStatus,
} from '@/types/api'

export function getPublicDemoStatus() {
  return request<PublicDemoStatus>({ url: '/public/demo/status', method: 'get' })
}

export function createPublicDemoSession() {
  return request<DemoSessionCreate>({ url: '/public/demo/sessions', method: 'post' })
}

export function exchangePreviewCode(code: string) {
  return request<DemoSessionCreate>({
    url: '/public/demo/preview/exchange',
    method: 'post',
    data: { code },
  })
}

export function getDemoSessionStatus() {
  return request<DemoSessionStatus>({ url: '/demo/session', method: 'get' })
}

export function heartbeatDemoSession() {
  return request<DemoSessionStatus>({ url: '/demo/session/heartbeat', method: 'post' })
}

export function resetDemoSession() {
  return request<DemoResetResult>({ url: '/demo/session/reset', method: 'post' })
}

export function closeDemoSession() {
  return request<void>({ url: '/demo/session', method: 'delete' })
}

export function getDemoQuota() {
  return request<DemoQuota>({ url: '/demo/session/quota', method: 'get' })
}

export const demoApi = {
  getPublicDemoStatus,
  createPublicDemoSession,
  exchangePreviewCode,
  getDemoSessionStatus,
  heartbeatDemoSession,
  resetDemoSession,
  closeDemoSession,
  getDemoQuota,
}
