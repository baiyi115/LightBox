import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const WorkspaceView = () => import('@/views/WorkspaceView.vue')

const router = createRouter({
  history: createWebHistory(),
  routes: [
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

router.beforeEach((to) => {
  const auth = useAuthStore()
  if (!to.meta.public && !auth.isAuthenticated()) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
  if (to.name === 'login' && auth.isAuthenticated()) {
    const redirect = typeof to.query.redirect === 'string' ? to.query.redirect : null
    return redirect || { name: 'workspace' }
  }
  return true
})

export default router
