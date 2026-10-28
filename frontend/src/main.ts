import { createApp } from 'vue'
import { createPinia } from 'pinia'
import { ElConfigProvider } from 'element-plus/es/components/config-provider/index'
import { ElIcon } from 'element-plus/es/components/icon/index'
import { ElLoading } from 'element-plus/es/components/loading/index'
import 'element-plus/theme-chalk/base.css'
import 'element-plus/theme-chalk/el-config-provider.css'
import 'element-plus/theme-chalk/el-icon.css'
import 'element-plus/theme-chalk/el-loading.css'
import 'element-plus/theme-chalk/el-message.css'
import '@/styles/global.css'
import '@/styles/admin.css'
import { getTokenScope, setAuthExpiredRedirect } from '@/api/http'
import { initTheme } from '@/composables/useTheme'
import App from './App.vue'
import router from './router'

initTheme()

setAuthExpiredRedirect(() => {
  const scope = getTokenScope()
  if (scope === 'demo') return router.replace({ name: 'demo-entry' })
  if (scope === 'template') return router.replace({ name: 'admin-demo-content' })
  return router.replace({ name: 'login' })
})

const app = createApp(App)
const elementComponents = [
  ElConfigProvider,
  ElIcon,
]

app.use(createPinia())
app.use(router)
elementComponents.forEach((component) => app.use(component))
app.use(ElLoading)
app.mount('#app')
