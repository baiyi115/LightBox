<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted } from 'vue'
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
          <component v-if="item.icon" :is="item.icon" :size="15" class="context-icon" />
          <span v-else class="context-icon-placeholder" />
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
  width: 240px;
  max-height: min(520px, calc(100vh - 24px));
  overflow-y: auto;
  padding: 6px 6px 0;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  box-shadow: var(--lb-shadow-popover);
  animation: context-in var(--lb-motion-fast);
  contain: layout;
  will-change: opacity, transform;
}

.context-menu::after {
  content: '';
  position: sticky;
  left: 0;
  right: 0;
  bottom: 0;
  height: 14px;
  display: block;
  margin: 0 -8px;
  pointer-events: none;
  background: linear-gradient(
    to bottom,
    color-mix(in srgb, var(--lb-surface) 0%, transparent),
    color-mix(in srgb, var(--lb-surface) 96%, transparent)
  );
}

.context-item {
  width: 100%;
  min-height: 30px;
  display: grid;
  grid-template-columns: 22px minmax(0, 1fr);
  align-items: center;
  gap: 8px;
  padding: 4px 8px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text);
  text-align: left;
  cursor: pointer;
}

.context-icon {
  justify-self: start;
  color: var(--lb-text-muted);
}

.context-icon-placeholder {
  width: 18px;
  height: 18px;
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
    transform: translateY(3px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}
</style>
