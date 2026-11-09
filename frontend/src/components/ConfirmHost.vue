<script setup lang="ts">
import { ref } from 'vue'
import { X } from '@lucide/vue'
import { closeConfirm, confirmState } from '@/composables/useConfirm'
import { useEscapeLayer } from '@/composables/useEscapeLayer'
import { useFocusTrap } from '@/composables/useFocusTrap'

const panelRef = ref<HTMLElement | null>(null)
useFocusTrap(panelRef, () => confirmState.open)

// Escape cancels. Without this layer the key fell through to the workspace
// behind the dialog, closing the agent panel while the dialog stayed open.
useEscapeLayer(
  () => confirmState.open,
  () => closeConfirm(false),
)
</script>

<template>
  <Teleport to="body">
    <div v-if="confirmState.open" class="confirm-mask" @click.self="closeConfirm(false)">
      <section
        ref="panelRef"
        class="confirm-panel"
        role="dialog"
        aria-modal="true"
        :aria-label="confirmState.title"
        aria-describedby="confirm-message"
        tabindex="-1"
      >
        <header class="confirm-head">
          <h2>{{ confirmState.title }}</h2>
          <button type="button" aria-label="关闭" @click="closeConfirm(false)">
            <X :size="16" />
          </button>
        </header>
        <p id="confirm-message">{{ confirmState.message }}</p>
        <footer class="confirm-actions">
          <button type="button" class="ghost" @click="closeConfirm(false)">
            {{ confirmState.cancelText }}
          </button>
          <button
            type="button"
            class="primary"
            :class="{ danger: confirmState.tone === 'danger' }"
            @click="closeConfirm(true)"
          >
            {{ confirmState.confirmText }}
          </button>
        </footer>
      </section>
    </div>
  </Teleport>
</template>

<style scoped>
.confirm-mask {
  position: fixed;
  inset: 0;
  z-index: var(--lb-z-modal);
  display: grid;
  place-items: center;
  padding: var(--lb-space-6);
  background: rgba(30, 32, 34, 0.24);
}

.confirm-panel {
  width: min(420px, 100%);
  padding: var(--lb-space-4);
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-xl);
  background: var(--lb-surface);
  box-shadow: var(--lb-shadow-popover);
  animation: confirm-in var(--lb-motion-pop);
  contain: layout;
  will-change: opacity, transform;
}

.confirm-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.confirm-head h2,
.confirm-panel p {
  margin: 0;
}

.confirm-head h2 {
  color: var(--lb-text-strong);
  font-size: 15px;
  font-weight: 700;
}

.confirm-head button {
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 0;
  border-radius: var(--lb-radius-lg);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
  font-size: 15px;
  transition:
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.confirm-head button:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.confirm-head button:active {
  transform: scale(0.94);
}

.confirm-panel p {
  padding: 14px 2px 4px;
  color: var(--lb-text-muted);
  font-size: 13px;
  line-height: 1.65;
}

.confirm-actions {
  display: flex;
  justify-content: flex-end;
  gap: 6px;
  margin-top: 12px;
}

.confirm-actions button {
  min-width: 64px;
  min-height: 32px;
  padding: 0 11px;
  border: 0;
  border-radius: var(--lb-radius-lg);
  cursor: pointer;
  font-size: 13px;
  line-height: 1;
  transition:
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.confirm-actions button:active {
  transform: scale(0.97);
}

.confirm-actions .ghost {
  background: var(--lb-surface-hover);
  color: var(--lb-text);
}

.confirm-actions .primary {
  background: var(--lb-inverse-bg);
  color: var(--lb-inverse-text);
}

.confirm-actions .danger {
  background: var(--lb-danger);
}

.confirm-actions .ghost:hover {
  background: var(--lb-surface-pressed);
}

.confirm-actions .primary:hover {
  filter: brightness(0.94);
}

@keyframes confirm-in {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}
</style>
