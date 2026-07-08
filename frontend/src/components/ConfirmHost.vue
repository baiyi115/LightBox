<script setup lang="ts">
import { Close } from '@element-plus/icons-vue'
import { closeConfirm, confirmState } from '@/composables/useConfirm'
</script>

<template>
  <Teleport to="body">
    <div v-if="confirmState.open" class="confirm-mask" @click.self="closeConfirm(false)">
      <section class="confirm-panel" role="dialog" aria-modal="true" :aria-label="confirmState.title">
        <header class="confirm-head">
          <h3>{{ confirmState.title }}</h3>
          <button type="button" aria-label="关闭" @click="closeConfirm(false)">
            <el-icon><Close /></el-icon>
          </button>
        </header>
        <p>{{ confirmState.message }}</p>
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
  padding: 24px;
  background: rgba(30, 32, 34, 0.24);
  -webkit-backdrop-filter: blur(4px);
  backdrop-filter: blur(4px);
}

.confirm-panel {
  width: min(420px, 100%);
  padding: 14px;
  border: 1px solid var(--lb-glass-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-glass-bg);
  -webkit-backdrop-filter: var(--lb-glass-blur);
  backdrop-filter: var(--lb-glass-blur);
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

.confirm-head h3,
.confirm-panel p {
  margin: 0;
}

.confirm-head h3 {
  color: var(--lb-text-strong);
  font-size: 15px;
  font-weight: 700;
}

.confirm-head button {
  width: 30px;
  height: 30px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
}

.confirm-head button:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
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
  gap: 8px;
  margin-top: 16px;
}

.confirm-actions button {
  min-width: 76px;
  min-height: 34px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  cursor: pointer;
}

.confirm-actions .ghost {
  background: var(--lb-surface-hover);
  color: var(--lb-text);
}

.confirm-actions .primary {
  background: var(--lb-text-strong);
  color: #fff;
}

.confirm-actions .danger {
  background: var(--lb-danger);
}

@keyframes confirm-in {
  from {
    opacity: 0;
    transform: translateY(8px) scale(0.98);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}
</style>
