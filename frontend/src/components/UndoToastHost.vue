<script setup lang="ts">
import { ElMessage } from 'element-plus/es/components/message/index'
import { closeUndoToast, runUndoToastAction, undoToastState } from '@/composables/useUndoToast'

async function undo() {
  try {
    await runUndoToastAction()
    ElMessage.success('已撤销删除')
  } catch {
    ElMessage.error('撤销失败，请到回收站恢复')
  }
}

function dismiss() {
  closeUndoToast()
}
</script>

<template>
  <Teleport to="body">
    <Transition name="undo-toast">
      <div v-if="undoToastState.open" class="undo-toast" role="status" aria-live="polite">
        <span>{{ undoToastState.message }}</span>
        <button type="button" :disabled="undoToastState.busy" @click="undo">
          {{ undoToastState.busy ? '正在撤销…' : '撤销' }}
        </button>
        <button type="button" class="dismiss" aria-label="关闭撤销提示" @click="dismiss">×</button>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.undo-toast {
  position: fixed;
  z-index: var(--lb-z-toast);
  left: 50%;
  bottom: 24px;
  min-width: min(360px, calc(100vw - 32px));
  min-height: 44px;
  display: flex;
  align-items: center;
  gap: 12px;
  transform: translateX(-50%);
  border-radius: var(--lb-radius-lg);
  background: rgba(25, 25, 25, 0.96);
  padding: 8px 10px 8px 14px;
  box-shadow: 0 14px 34px rgba(15, 15, 15, 0.24);
  color: #f7f7f2;
  font-size: 13px;
}

.undo-toast span {
  min-width: 0;
  flex: 1;
}

.undo-toast button {
  min-height: 30px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  padding: 0 8px;
  color: #fff;
  font-weight: 650;
  cursor: pointer;
}

.undo-toast button:not(.dismiss) {
  color: #9fc0ff;
}

.undo-toast button:hover,
.undo-toast button:focus-visible {
  outline: 0;
  background: rgba(255, 255, 255, 0.1);
}

.undo-toast button:disabled {
  opacity: 0.6;
  cursor: wait;
}

.undo-toast .dismiss {
  width: 30px;
  padding: 0;
  color: rgba(255, 255, 255, 0.72);
}

.undo-toast-enter-active,
.undo-toast-leave-active {
  transition: opacity var(--lb-motion-fast), transform var(--lb-motion-fast);
}

.undo-toast-enter-from,
.undo-toast-leave-to {
  opacity: 0;
  transform: translate(-50%, 8px);
}
</style>
