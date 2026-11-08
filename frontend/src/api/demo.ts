import { request } from './http'
import type {
  DemoPreviewSession,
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
  return request<DemoPreviewSession>({
    url: '/public/demo/preview/exchange',
    method: 'post',
    data: { code },
  })
}

export function getPreviewSession(sessionId: string, silent = false) {
  return request<DemoPreviewSession>({
    url: `/public/demo/preview/sessions/${sessionId}`,
    method: 'get',
    silent,
  })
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
