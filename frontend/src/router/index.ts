import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { useRuntimeContextStore } from '@/stores/runtimeContext'
import { getToken, setTokenScope } from '@/api/http'

const WorkspaceView = () => import('@/views/WorkspaceView.vue')

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/setup',
      name: 'setup',
      component: () => import('@/views/SetupView.vue'),
      meta: { public: true, setup: true },
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/LoginView.vue'),
      meta: { public: true },
    },
    {
      path: '/share/:token',
      name: 'public-share',
      component: () => import('@/views/PublicShareView.vue'),
      meta: { public: true },
    },
    {
      path: '/demo',
      name: 'demo-entry',
      component: () => import('@/views/DemoEntryView.vue'),
      meta: { public: true },
    },
    {
      path: '/demo/workspace',
      name: 'demo-workspace',
      component: WorkspaceView,
      meta: { demo: true },
    },
    {
      path: '/demo/notes/:noteId(\\d+)',
      name: 'demo-workspace-note',
      component: WorkspaceView,
      meta: { demo: true },
    },
    {
      path: '/admin',
      name: 'admin',
      component: () => import('@/views/admin/AdminLayout.vue'),
      meta: { admin: true },
      children: [
        {
          path: '',
          name: 'admin-home',
          redirect: { name: 'admin-ai-config' },
        },
        {
          path: 'ai-config',
          name: 'admin-ai-config',
          component: () => import('@/views/admin/AdminAiConfigView.vue'),
        },
        {
          path: 'demo',
          name: 'admin-demo',
          component: () => import('@/views/admin/AdminDemoView.vue'),
        },
        {
          path: 'demo/content',
          name: 'admin-demo-content',
          component: () => import('@/views/admin/AdminDemoContentView.vue'),
        },
        {
          path: 'demo/metrics',
          name: 'admin-demo-metrics',
          component: () => import('@/views/admin/AdminDemoMetricsView.vue'),
        },
      ],
    },
    {
      path: '/admin/template',
      name: 'admin-template',
      component: WorkspaceView,
      meta: { template: true },
    },
    {
      path: '/admin/template/notes/:noteId(\\d+)',
      name: 'admin-template-note',
      component: WorkspaceView,
      meta: { template: true },
    },
    {
      path: '/',
      name: 'workspace',
      component: WorkspaceView,
    },
    {
      path: '/notes/:noteId(\\d+)',
      name: 'workspace-note',
      component: WorkspaceView,
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: '/',
    },
  ],
})

let setupStatusCache: { needsSetup: boolean; at: number } | null = null
const SETUP_TTL_MS = 5000

export function invalidateSetupStatusCache() {
  setupStatusCache = null
}

async function resolveNeedsSetup(): Promise<boolean> {
  const now = Date.now()
  if (setupStatusCache && now - setupStatusCache.at < SETUP_TTL_MS) {
    return setupStatusCache.needsSetup
  }
  const { getSetupStatus } = await import('@/api/setup')
  const status = await getSetupStatus()
  setupStatusCache = { needsSetup: status.needsSetup, at: now }
  return status.needsSetup
}

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  const runtime = useRuntimeContextStore()
  auth.hydrateFromStorage()

  let needsSetup = false
  try {
    needsSetup = await resolveNeedsSetup()
  } catch {
    needsSetup = false
  }

  if (needsSetup && to.name !== 'setup') {
    return { name: 'setup' }
  }
  if (!needsSetup && to.name === 'setup') {
    return { name: 'login' }
  }

  if (to.meta.public) {
    return true
  }

  if (to.meta.demo) {
    if (!getToken('demo')) {
      return { name: 'demo-entry' }
    }
    setTokenScope('demo')
    if (runtime.mode !== 'DEMO') {
      runtime.restoreFromStorage()
    }
    return true
  }

  if (to.meta.template) {
    if (!getToken('template')) {
      return { name: 'admin-demo-content' }
    }
    setTokenScope('template')
    if (runtime.mode !== 'TEMPLATE') {
      runtime.restoreFromStorage()
    }
    return true
  }

  if (to.meta.admin) {
    if (!auth.isAuthenticated()) {
      return { name: 'login', query: { redirect: to.fullPath } }
    }
    setTokenScope('user')
    runtime.enterAdmin()
    if (!auth.user) {
      try {
        await auth.fetchProfile()
      } catch {
        auth.clear()
        return { name: 'login', query: { redirect: to.fullPath } }
      }
    }
    if (!auth.isAdmin) {
      return { name: 'workspace' }
    }
    return true
  }

  if (!auth.isAuthenticated()) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }

  setTokenScope('user')
  if (runtime.mode !== 'NORMAL' && runtime.mode !== 'ADMIN') {
    runtime.enterNormal()
  }

  if (to.name === 'login' && auth.isAuthenticated()) {
    const redirect = typeof to.query.redirect === 'string' ? to.query.redirect : null
    return redirect || { name: 'workspace' }
  }

  return true
})

export default router
