<script setup lang="ts">
import { nextTick, ref } from 'vue'
import { Promotion } from '@element-plus/icons-vue'
import { displayNoteTitle } from '@/utils/noteTitle'

defineProps<{
  modelValue: string
  generating: boolean
  currentNoteId?: number | null
  currentNoteTitle?: string | null
  includeCurrentNote: boolean
}>()

const emit = defineEmits<{
  'update:modelValue': [value: string]
  'update:includeCurrentNote': [value: boolean]
  send: []
  stop: []
}>()

const composerRef = ref<HTMLTextAreaElement | null>(null)

function resizeComposer() {
  void nextTick(() => {
    const textarea = composerRef.value
    if (!textarea) return
    textarea.style.height = 'auto'
    textarea.style.height = `${Math.min(120, Math.max(24, textarea.scrollHeight))}px`
  })
}

function onComposerKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey) {
    event.preventDefault()
    emit('send')
  }
}

function onInput(event: Event) {
  const value = (event.target as HTMLTextAreaElement).value
  emit('update:modelValue', value)
  resizeComposer()
}

function focus() {
  composerRef.value?.focus()
  resizeComposer()
}

defineExpose({ focus, resizeComposer })
</script>

<template>
  <footer class="agent-composer">
    <div class="composer-surface">
      <div v-if="currentNoteId && includeCurrentNote" class="context-chip">
        <span>当前页面</span>
        <strong>{{
          currentNoteTitle ? displayNoteTitle(currentNoteTitle) : currentNoteId != null ? `#${currentNoteId}` : ''
        }}</strong>
        <button type="button" aria-label="移除当前页面上下文" @click="emit('update:includeCurrentNote', false)">
          ×
        </button>
      </div>
      <button
        v-else-if="currentNoteId"
        type="button"
        class="context-add"
        @click="emit('update:includeCurrentNote', true)"
      >
        添加当前页面上下文
      </button>
      <div class="composer-box">
        <textarea
          ref="composerRef"
          :value="modelValue"
          rows="1"
          name="agent-message"
          aria-label="向知识库提问"
          autocomplete="off"
          placeholder="询问知识库，或让 Agent 创建和整理页面…"
          @input="onInput"
          @keydown="onComposerKeydown"
        />
        <button
          v-if="generating"
          type="button"
          class="send-button stop-button"
          aria-label="停止生成"
          @click="emit('stop')"
        >
          ■
        </button>
        <button
          v-else
          type="button"
          class="send-button"
          aria-label="发送消息"
          :disabled="!modelValue.trim()"
          @click="emit('send')"
        >
          <el-icon><Promotion /></el-icon>
        </button>
      </div>
      <small class="composer-hint">Enter 发送 · Shift + Enter 换行</small>
    </div>
  </footer>
</template>

<style scoped>
.agent-composer {
  flex-shrink: 0;
  padding: 8px 12px 12px;
  border-top: 0;
  background: var(--lb-surface);
}

.composer-surface {
  border: 1px solid var(--lb-border-medium);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  transition: border-color var(--lb-motion-fast);
}

.composer-surface:focus-within {
  border-color: color-mix(in srgb, var(--lb-accent) 42%, var(--lb-border));
}

.context-chip {
  max-width: 100%;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin: 0 8px;
  border: 0;
  border-bottom: 1px solid var(--lb-border-light);
  border-radius: 0;
  background: transparent;
  padding: 6px 2px 5px;
  color: var(--lb-text-muted);
  font-size: 11px;
}

.context-chip strong {
  max-width: 180px;
  overflow: hidden;
  color: var(--lb-text);
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.context-chip button {
  width: 18px;
  height: 18px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  padding: 0;
  color: var(--lb-text-muted);
  cursor: pointer;
}

.context-chip button:hover,
.context-chip button:focus-visible {
  outline: 0;
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.context-add {
  width: calc(100% - 20px);
  display: block;
  margin: 0 10px;
  border: 0;
  border-bottom: 1px solid var(--lb-border-light);
  background: transparent;
  padding: 6px 0 5px;
  color: var(--lb-text-muted);
  font-size: 12px;
  cursor: pointer;
}

.context-add:hover,
.context-add:focus-visible {
  outline: 0;
  color: var(--lb-accent-strong);
  text-decoration: underline;
}

.composer-box {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  border: 0;
  border-radius: 0;
  background: var(--lb-surface);
  padding: 9px 8px 7px 10px;
}

.composer-box textarea {
  min-width: 0;
  min-height: 24px;
  max-height: 120px;
  flex: 1;
  resize: none;
  overflow-y: auto;
  border: 0;
  outline: 0;
  background: transparent;
  color: var(--lb-text-strong);
  font: inherit;
  font-size: 13px;
  line-height: 1.55;
}

.send-button {
  width: 32px;
  height: 32px;
  display: grid;
  flex-shrink: 0;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-md);
  /* The only always-on accent surface: it marks "there is something to send". */
  background: var(--lb-accent);
  color: #fff;
  cursor: pointer;
  transition:
    background var(--lb-motion-fast),
    opacity var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.send-button:hover:not(:disabled) {
  background: var(--lb-accent-strong);
}

.send-button:active:not(:disabled) {
  transform: scale(0.96);
}

.send-button:disabled {
  opacity: 0.28;
  cursor: not-allowed;
}

.stop-button {
  background: var(--lb-danger);
  font-size: 10px;
  letter-spacing: 0;
}

.stop-button:hover:not(:disabled) {
  background: color-mix(in srgb, var(--lb-danger) 88%, #000);
}

.composer-hint {
  display: block;
  min-height: 14px;
  padding: 0 8px 5px;
  color: var(--lb-text-faint, var(--lb-text-muted));
  font-size: 11px;
  text-align: right;
  opacity: 0;
  transition: opacity var(--lb-motion-fast);
}

.composer-surface:focus-within .composer-hint {
  opacity: 1;
}

@media (max-width: 768px) {
  .composer-box textarea {
    font-size: 16px;
  }
}
</style>
