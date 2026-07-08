<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted } from 'vue'
import { Close } from '@element-plus/icons-vue'
import {
  closeContextMenu,
  contextMenuState,
  runContextMenuItem,
  type ContextMenuItem,
} from '@/composables/useContextMenu'

const position = computed(() => ({
  left: `${Math.min(Math.max(contextMenuState.x, 12), Math.max(window.innerWidth - 236, 12))}px`,
  top: `${Math.min(Math.max(contextMenuState.y, 12), Math.max(window.innerHeight - 320, 12))}px`,
}))

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') closeContextMenu()
}

function onWindowPointerDown() {
  closeContextMenu()
}

function run(item: ContextMenuItem) {
  void runContextMenuItem(item)
}

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
  window.addEventListener('pointerdown', onWindowPointerDown)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  window.removeEventListener('pointerdown', onWindowPointerDown)
})
</script>

<template>
  <Teleport to="body">
    <nav
      v-if="contextMenuState.open"
      class="context-menu"
      :style="position"
      role="menu"
      aria-label="快捷菜单"
      @pointerdown.stop
    >
      <template v-for="item in contextMenuState.items" :key="item.id">
        <div v-if="item.separator" class="context-separator" />
        <button
          v-else
          type="button"
          class="context-item"
          :class="{ danger: item.danger }"
          :disabled="item.disabled"
          role="menuitem"
          @click="run(item)"
        >
          <el-icon v-if="item.icon"><component :is="item.icon" /></el-icon>
          <el-icon v-else><Close /></el-icon>
          <span>
            <strong>{{ item.label }}</strong>
            <small v-if="item.hint">{{ item.hint }}</small>
          </span>
        </button>
      </template>
    </nav>
  </Teleport>
</template>

<style scoped>
.context-menu {
  position: fixed;
  z-index: var(--lb-z-popover);
  width: 224px;
  padding: 6px;
  border: 1px solid var(--lb-glass-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-glass-bg);
  -webkit-backdrop-filter: var(--lb-glass-blur);
  backdrop-filter: var(--lb-glass-blur);
  box-shadow: var(--lb-shadow-popover);
  animation: context-in var(--lb-motion-fast);
  contain: layout;
  will-change: opacity, transform;
}

.context-item {
  width: 100%;
  min-height: 36px;
  display: grid;
  grid-template-columns: 20px minmax(0, 1fr);
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text);
  text-align: left;
  cursor: pointer;
}

.context-item:hover {
  background: var(--lb-surface-hover);
}

.context-item:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.context-item.danger:hover {
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
}

.context-item span {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.context-item strong {
  overflow: hidden;
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.context-item small {
  color: var(--lb-text-muted);
  font-size: 11px;
}

.context-separator {
  height: 1px;
  margin: 5px 6px;
  background: var(--lb-border);
}

@keyframes context-in {
  from {
    opacity: 0;
    transform: translateY(5px) scale(0.98);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}
</style>
