<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const links = [
  { name: 'admin-ai-config', label: 'AI 模型配置' },
  { name: 'admin-demo', label: '概览与配置' },
  { name: 'admin-demo-content', label: '内容与发布' },
  { name: 'admin-demo-metrics', label: '运行指标' },
]

const activeName = computed(() => String(route.name || ''))

function goWorkspace() {
  void router.push({ name: 'workspace' })
}

function logout() {
  auth.logout()
  void router.replace({ name: 'login' })
}
</script>

<template>
  <div class="admin-shell">
    <aside class="admin-nav">
      <div class="brand">
        <strong>LightBox Admin</strong>
        <small>{{ auth.user?.username }}</small>
      </div>
      <nav>
        <router-link
          v-for="link in links"
          :key="link.name"
          :to="{ name: link.name }"
          class="nav-link"
          :class="{ active: activeName === link.name }"
        >
          {{ link.label }}
        </router-link>
      </nav>
      <div class="nav-footer">
        <button type="button" @click="goWorkspace">返回工作区</button>
        <button type="button" class="danger" @click="logout">退出</button>
      </div>
    </aside>
    <main class="admin-main">
      <router-view />
    </main>
  </div>
</template>

<style scoped>
.admin-shell {
  display: grid;
  grid-template-columns: 220px minmax(0, 1fr);
  min-height: 100vh;
  background: var(--lb-app-bg);
}

.admin-nav {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding: 20px 16px;
  border-right: 1px solid var(--lb-border);
  background: var(--lb-sidebar-bg);
}

.brand {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 0 8px 8px;
}

.brand strong {
  color: var(--lb-text-strong);
}

.brand small,
.nav-footer button {
  color: var(--lb-text-muted);
}

nav {
  display: flex;
  flex-direction: column;
  gap: 4px;
  flex: 1;
}

.nav-link {
  padding: 10px 12px;
  border-radius: var(--lb-radius-md);
  color: var(--lb-text);
  text-decoration: none;
}

.nav-link.active,
.nav-link:hover {
  background: var(--lb-surface-hover);
}

.nav-footer {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.nav-footer button {
  height: 36px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface);
  cursor: pointer;
}

.nav-footer .danger {
  color: var(--lb-danger);
}

.admin-main {
  min-width: 0;
  padding: 28px 32px;
}
</style>
