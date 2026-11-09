<script setup lang="ts">
// Admin-only chrome; keeping it out of the workspace entry chunk.
import '@/styles/admin.css'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, ChartColumn, Cpu, Files, FolderOpen, LogOut, Menu, SlidersHorizontal, UserRound } from '@lucide/vue'
import { useAuthStore } from '@/stores/auth'
import { confirmAction } from '@/composables/useConfirm'
import { useEscapeLayer } from '@/composables/useEscapeLayer'
import { useFocusTrap } from '@/composables/useFocusTrap'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const mobileMenuOpen = ref(false)
const sidebarRef = ref<HTMLElement | null>(null)

// The mobile drawer covers the page; keep focus in it and close on Escape.
useFocusTrap(sidebarRef, () => mobileMenuOpen.value)
useEscapeLayer(
  () => mobileMenuOpen.value,
  () => {
    mobileMenuOpen.value = false
  },
)

interface NavGroup {
  title: string
  items: {
    name: string
    label: string
    icon: any
  }[]
}

const navGroups: NavGroup[] = [
  {
    title: 'AI 引擎与知识库',
    items: [
      {
        name: 'admin-ai-config',
        label: 'AI 模型与检索配置',
        icon: Cpu,
      },
    ],
  },
  {
    title: '演示沙箱环境',
    items: [
      {
        name: 'admin-demo-metrics',
        label: '运行概览与指标',
        icon: ChartColumn,
      },
      {
        name: 'admin-demo',
        label: '基础设置与能力',
        icon: SlidersHorizontal,
      },
      {
        name: 'admin-demo-content',
        label: '内容版本与发布',
        icon: Files,
      },
    ],
  },
]

const activeName = computed(() => String(route.name || ''))

const currentNav = computed(() => {
  for (const group of navGroups) {
    const item = group.items.find((i) => i.name === activeName.value)
    if (item) {
      return { group: group.title, item }
    }
  }
  return { group: '管理后台', item: { label: '控制面板', icon: SlidersHorizontal } }
})

function goWorkspace() {
  void router.push({ name: 'workspace' })
}

async function handleLogout() {
  const confirmed = await confirmAction({
    title: '退出管理后台',
    message: '确认退出当前管理员登录账号？',
    confirmText: '确认退出',
    cancelText: '取消',
  })
  if (!confirmed) return
  auth.logout()
  void router.replace({ name: 'login' })
}
</script>

<template>
  <div class="admin-shell">
    <!-- Sidebar -->
    <aside ref="sidebarRef" class="admin-sidebar" :class="{ 'is-mobile-open': mobileMenuOpen }">
      <div class="admin-brand">
        <div class="brand-badge">
          <FolderOpen :size="18" />
        </div>
        <div class="brand-text">
          <strong>LightBox</strong>
          <span>系统管理控制台</span>
        </div>
      </div>

      <nav class="admin-menu">
        <div v-for="group in navGroups" :key="group.title" class="menu-group">
          <span class="menu-group-title">{{ group.title }}</span>
          <div class="menu-group-items">
            <router-link
              v-for="item in group.items"
              :key="item.name"
              :to="{ name: item.name }"
              class="menu-item"
              :class="{ active: activeName === item.name }"
              @click="mobileMenuOpen = false"
            >
              <component :is="item.icon" class="menu-icon" :size="16" />

              <div class="menu-info">
                <span class="menu-label">{{ item.label }}</span>
              </div>
            </router-link>
          </div>
        </div>
      </nav>

      <div class="admin-user-card">
        <div class="user-avatar">
          <UserRound :size="14" />
        </div>
        <div class="user-meta">
          <strong class="user-name">{{ auth.user?.username || '管理员' }}</strong>
          <span class="user-role">System Admin</span>
        </div>
      </div>
    </aside>

    <!-- Overlay for mobile drawer -->
    <button
      v-if="mobileMenuOpen"
      type="button"
      class="admin-backdrop"
      aria-label="关闭管理后台导航"
      @click="mobileMenuOpen = false"
    />

    <!-- Main Content Area -->
    <div class="admin-container">
      <header class="admin-topbar">
        <div class="topbar-left">
          <button
            type="button"
            class="topbar-toggle"
            aria-label="打开导航菜单"
            :aria-expanded="mobileMenuOpen"
            @click="mobileMenuOpen = !mobileMenuOpen"
          >
            <Menu :size="18" />
          </button>
          <div class="topbar-breadcrumbs">
            <span class="crumb-group">{{ currentNav.group }}</span>
            <span class="crumb-separator">/</span>
            <strong class="crumb-current">{{ currentNav.item.label }}</strong>
          </div>
        </div>

        <div class="topbar-right">
          <button type="button" class="admin-btn admin-btn--sm topbar-btn" @click="goWorkspace">
            <ArrowLeft :size="15" />
            <span>返回工作区</span>
          </button>
          <button type="button" class="admin-btn admin-btn--sm admin-btn--danger topbar-btn" @click="handleLogout">
            <LogOut :size="15" />
            <span>退出</span>
          </button>
        </div>
      </header>

      <main class="admin-main">
        <router-view />
      </main>
    </div>
  </div>
</template>

<style scoped>
.admin-shell {
  display: grid;
  grid-template-columns: 240px minmax(0, 1fr);
  min-height: 100vh;
  min-height: 100dvh;
  background: var(--lb-app-bg);
}

/* Sidebar */
.admin-sidebar {
  display: flex;
  flex-direction: column;
  height: 100vh;
  height: 100dvh;
  position: sticky;
  top: 0;
  border-right: 1px solid var(--lb-border);
  background: var(--lb-sidebar-bg);
  padding: 18px 14px;
  box-sizing: border-box;
  z-index: 100;
}

.admin-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 8px 18px;
  border-bottom: 1px solid var(--lb-border);
  margin-bottom: 16px;
}

.brand-badge {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: var(--lb-radius-md);
  background: var(--lb-accent);
  color: #ffffff;
}

.brand-text {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
}

.brand-text strong {
  font-size: 15px;
  color: var(--lb-text-strong);
}

.brand-text span {
  font-size: 12px;
  color: var(--lb-text-muted);
}

.admin-menu {
  display: flex;
  flex-direction: column;
  gap: 18px;
  flex: 1;
  overflow-y: auto;
}

.menu-group {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.menu-group-title {
  padding: 0 8px;
  font-size: 12px;
  font-weight: 600;
  text-transform: uppercase;
  color: var(--lb-text-muted);
  letter-spacing: 0.04em;
  margin-bottom: 2px;
}

.menu-group-items {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.menu-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border-radius: var(--lb-radius-md);
  color: var(--lb-text);
  text-decoration: none;
  font-size: 13px;
  transition:
    background-color 0.15s,
    color 0.15s;
}

.menu-item:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.menu-item.active {
  background: rgba(16, 185, 129, 0.1);
  color: var(--lb-accent-strong, #059669);
  font-weight: 500;
}

.menu-icon {
  flex-shrink: 0;
}

.menu-info {
  display: flex;
  flex-direction: column;
}

.admin-user-card {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px;
  margin-top: auto;
  border-top: 1px solid var(--lb-border);
  background: var(--lb-surface-subtle);
  border-radius: var(--lb-radius-md);
}

.user-avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--lb-surface-hover);
  color: var(--lb-text-muted);
}

.user-meta {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
  overflow: hidden;
}

.user-name {
  font-size: 13px;
  color: var(--lb-text-strong);
  text-overflow: ellipsis;
  overflow: hidden;
  white-space: nowrap;
}

.user-role {
  font-size: 12px;
  color: var(--lb-text-muted);
}

/* Container & Topbar */
.admin-container {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.admin-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  height: 56px;
  padding: 0 32px;
  border-bottom: 1px solid var(--lb-border);
  background: var(--lb-surface);
  position: sticky;
  top: 0;
  z-index: 50;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 12px;
}

.topbar-toggle {
  display: none;
  background: none;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-sm);
  padding: 4px;
  color: var(--lb-text);
  cursor: pointer;
}

.topbar-breadcrumbs {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
}

.crumb-group {
  color: var(--lb-text-muted);
}

.crumb-separator {
  color: var(--lb-border);
}

.crumb-current {
  color: var(--lb-text-strong);
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.topbar-btn {
  font-size: 12px;
}

.admin-main {
  flex: 1;
  padding: 28px 32px;
}

/* Mobile Responsive */
@media (max-width: 768px) {
  .admin-shell {
    grid-template-columns: 1fr;
  }

  .admin-sidebar {
    position: fixed;
    top: 0;
    left: 0;
    bottom: 0;
    width: 260px;
    transform: translateX(-100%);
    transition: transform 0.25s cubic-bezier(0.4, 0, 0.2, 1);
    box-shadow: 0 4px 16px rgba(0, 0, 0, 0.15);
  }

  .admin-sidebar.is-mobile-open {
    transform: translateX(0);
  }

  .admin-backdrop {
    position: fixed;
    inset: 0;
    border: 0;
    padding: 0;
    background: rgba(0, 0, 0, 0.4);
    cursor: default;
    z-index: 90;
  }

  .topbar-toggle {
    display: flex;
  }

  .admin-topbar {
    padding: 0 16px;
  }

  .admin-main {
    padding: 20px 16px;
  }
}
</style>
