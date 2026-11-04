import { request } from './http'
import type {
  AdminAiConfig,
  AdminAiConfigTestRequest,
  AdminAiConfigTestResponse,
  AdminAiConfigUpdate,
  DemoConfig,
  DemoConfigUpdate,
  DemoMetrics,
  DemoPreviewCode,
  DemoRelease,
  DemoWorkspaceToken,
  SiteConfig,
  VectorIndexRebuildResult,
  VectorIndexStatus,
} from '@/types/api'

export function getDemoConfig() {
  return request<DemoConfig>({ url: '/admin/demo/config', method: 'get' })
}

export function updateDemoConfig(data: DemoConfigUpdate) {
  return request<DemoConfig>({ url: '/admin/demo/config', method: 'put', data })
}

export function createTemplateSession() {
  return request<DemoWorkspaceToken>({ url: '/admin/demo/template-session', method: 'post' })
}

export function createPreviewCode() {
  return request<DemoPreviewCode>({ url: '/admin/demo/preview-code', method: 'post' })
}

export function publishDemoRelease() {
  return request<DemoRelease>({ url: '/admin/demo/releases', method: 'post' })
}

export function listDemoReleases() {
  return request<DemoRelease[]>({ url: '/admin/demo/releases', method: 'get' })
}

export function rollbackDemoRelease(id: number) {
  return request<DemoRelease>({ url: `/admin/demo/releases/${id}/publish`, method: 'post' })
}

export function revokeAllDemoSessions() {
  return request<{ revoked: number }>({ url: '/admin/demo/sessions/revoke-all', method: 'post' })
}

export function getDemoMetrics() {
  return request<DemoMetrics>({ url: '/admin/demo/metrics', method: 'get' })
}

export function getSiteConfig() {
  return request<SiteConfig>({ url: '/admin/demo/site-config', method: 'get' })
}

export function updateSiteConfig(registrationEnabled: boolean) {
  return request<SiteConfig>({
    url: '/admin/demo/site-config',
    method: 'put',
    data: { registrationEnabled },
  })
}

export function getAiConfig() {
  return request<AdminAiConfig>({ url: '/admin/ai/config', method: 'get' })
}

export function updateAiConfig(data: AdminAiConfigUpdate) {
  return request<AdminAiConfig>({ url: '/admin/ai/config', method: 'put', data })
}

export function testAiConfig(data?: AdminAiConfigTestRequest) {
  return request<AdminAiConfigTestResponse>({ url: '/admin/ai/test', method: 'post', data })
}

export function getVectorIndexStatus() {
  return request<VectorIndexStatus>({ url: '/admin/ai/index', method: 'get' })
}

/** One batch of the cursor-paged rebuild; call again while hasMore is true. */
export function rebuildVectorIndex(afterId: number) {
  return request<VectorIndexRebuildResult>({
    url: '/admin/ai/index/rebuild',
    method: 'post',
    params: { afterId },
  })
}
