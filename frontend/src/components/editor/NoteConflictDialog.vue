<script setup lang="ts">
import { computed } from 'vue'

export interface NoteConflictSide {
  title: string
  contentMd: string
  updatedAt?: string | null
  version?: number | null
}

const props = defineProps<{
  open: boolean
  cloud: NoteConflictSide | null
  local: NoteConflictSide | null
  busy?: boolean
}>()

const emit = defineEmits<{
  (e: 'resolve', action: 'overwrite' | 'discard' | 'copy'): void
  (e: 'close'): void
}>()

const sameContent = computed(() => props.cloud?.contentMd === props.local?.contentMd)

function formatTime(value?: string | null) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString()
}
</script>

<template>
  <Teleport to="body">
    <div v-if="open" class="conflict-mask" @click.self="emit('close')">
      <section class="conflict-dialog" role="dialog" aria-modal="true" aria-label="内容冲突">
        <header class="conflict-dialog__header">
          <h3>内容已被更新</h3>
          <p>云端版本已发生变化，请选择如何处理本地未保存的修改。</p>
        </header>

        <div class="conflict-dialog__compare">
          <div class="conflict-pane conflict-pane--cloud">
            <div class="conflict-pane__head">
              <span class="conflict-pane__title">云端最新版本</span>
              <span class="conflict-pane__meta">{{ formatTime(cloud?.updatedAt) }}</span>
            </div>
            <p class="conflict-pane__note-title">{{ cloud?.title || '—' }}</p>
            <pre class="conflict-pane__body">{{ cloud?.contentMd || '' }}</pre>
          </div>
          <div class="conflict-pane conflict-pane--local">
            <div class="conflict-pane__head">
              <span class="conflict-pane__title">本地待保存修改</span>
              <span class="conflict-pane__meta">未提交</span>
            </div>
            <p class="conflict-pane__note-title">{{ local?.title || '—' }}</p>
            <pre class="conflict-pane__body">{{ local?.contentMd || '' }}</pre>
          </div>
        </div>
        <p v-if="sameContent" class="conflict-dialog__hint">两侧内容一致，通常直接加载云端即可。</p>

        <footer class="conflict-dialog__actions">
          <button type="button" class="conflict-btn" :disabled="busy" @click="emit('resolve', 'discard')">
            使用云端版本
          </button>
          <button type="button" class="conflict-btn" :disabled="busy" @click="emit('resolve', 'copy')">
            另存为新笔记
          </button>
          <button
            type="button"
            class="conflict-btn conflict-btn--primary"
            :disabled="busy"
            @click="emit('resolve', 'overwrite')"
          >
            用本地内容覆盖云端
          </button>
        </footer>
      </section>
    </div>
  </Teleport>
</template>

<style scoped>
.conflict-mask {
  position: fixed;
  inset: 0;
  z-index: var(--lb-z-dialog);
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(15, 18, 25, 0.55);
  padding: 24px;
}

.conflict-dialog {
  display: flex;
  flex-direction: column;
  width: min(960px, 100%);
  max-height: min(720px, 90vh);
  background: var(--lb-surface);
  border-radius: var(--lb-radius-lg);
  box-shadow: var(--lb-shadow-lg);
  overflow: hidden;
}

.conflict-dialog__header {
  padding: 18px 22px 10px;
}

.conflict-dialog__header h3 {
  margin: 0 0 4px;
  font-size: 17px;
}

.conflict-dialog__header p {
  margin: 0;
  color: var(--lb-text-muted);
  font-size: 13px;
}

.conflict-dialog__compare {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
  padding: 8px 22px;
  min-height: 0;
  flex: 1;
}

.conflict-pane {
  display: flex;
  flex-direction: column;
  min-height: 0;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  overflow: hidden;
}

.conflict-pane--cloud {
  border-color: color-mix(in srgb, var(--lb-accent) 42%, var(--lb-border));
}

.conflict-pane__head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 8px 12px;
  background: var(--lb-panel-bg);
  font-size: 12px;
}

.conflict-pane__title {
  font-weight: 600;
}

.conflict-pane__meta {
  color: var(--lb-text-muted);
}

.conflict-pane__note-title {
  margin: 8px 12px 0;
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.conflict-pane__body {
  margin: 6px 12px 12px;
  padding: 8px 10px;
  flex: 1;
  min-height: 160px;
  overflow: auto;
  font-family: inherit;
  font-size: 12.5px;
  line-height: 1.55;
  white-space: pre-wrap;
  word-break: break-word;
  background: var(--lb-panel-bg);
  border-radius: var(--lb-radius-md);
}

.conflict-dialog__hint {
  margin: 0 22px 6px;
  font-size: 12px;
  color: var(--lb-text-muted);
}

.conflict-dialog__actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding: 12px 22px 18px;
}

.conflict-btn {
  padding: 8px 14px;
  border-radius: var(--lb-radius-lg);
  border: 1px solid var(--lb-border-strong);
  background: transparent;
  color: var(--lb-text);
  font-size: 13px;
  cursor: pointer;
}

.conflict-btn:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.conflict-btn--primary {
  background: var(--lb-accent);
  border-color: var(--lb-accent);
  color: #fff;
}

@media (max-width: 720px) {
  .conflict-dialog__compare {
    grid-template-columns: 1fr;
  }
}
</style>
