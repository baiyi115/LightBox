<script setup lang="ts">
import { nextTick, ref } from 'vue'
import { Send } from '@lucide/vue'
import { isComposingKey } from '@/utils/keyboard'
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
  // While an IME is composing, Enter picks a candidate — sending here would
  // ship half a sentence and close the candidate window.
  if (isComposingKey(event)) return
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
          <Send :size="16" />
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
  /* Clear the home indicator on notched phones (viewport-fit=cover). */
  padding-bottom: calc(12px + env(safe-area-inset-bottom));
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
  max-width: calc(100% - 16px);
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin: 8px 8px 0;
  border: 0;
  border-radius: 999px;
  background: var(--lb-surface-hover);
  padding: 3px 4px 3px 8px;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 1.4;
}

.context-chip strong {
  max-width: 180px;
  overflow: hidden;
  color: var(--lb-text);
  font-weight: 500;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.context-chip button {
  width: 16px;
  height: 16px;
  display: grid;
  flex-shrink: 0;
  place-items: center;
  border: 0;
  border-radius: 999px;
  background: transparent;
  padding: 0;
  color: var(--lb-text-muted);
  font-size: 12px;
  line-height: 1;
  cursor: pointer;
}

.context-chip button:hover,
.context-chip button:focus-visible {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.context-add {
  display: block;
  width: fit-content;
  margin: 8px 10px 0;
  border: 0;
  background: transparent;
  padding: 0;
  color: var(--lb-text-muted);
  font: inherit;
  font-size: 12px;
  line-height: 1.5;
  cursor: pointer;
}

.context-add:hover,
.context-add:focus-visible {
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
  padding: 8px 8px 8px 10px;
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
  width: 30px;
  height: 30px;
  display: grid;
  flex-shrink: 0;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-md);
  /* Same weight as every other primary action in the app: the inverse surface,
     not a saturated accent — the panel stays monochrome like the editor. */
  background: var(--lb-inverse-bg);
  color: var(--lb-inverse-text);
  cursor: pointer;
  transition:
    background var(--lb-motion-fast),
    color var(--lb-motion-fast),
    opacity var(--lb-motion-fast),
    transform var(--lb-motion-fast);
}

.send-button:hover:not(:disabled) {
  background: color-mix(in srgb, var(--lb-inverse-bg) 86%, var(--lb-inverse-text));
}

.send-button:active:not(:disabled) {
  transform: scale(0.96);
}

/* Nothing to send reads as a quiet ghost button; a faded accent square looked
   like a rendering bug rather than a disabled control. */
.send-button:disabled {
  background: var(--lb-surface-hover);
  color: var(--lb-text-faint);
  cursor: not-allowed;
}

.stop-button {
  background: var(--lb-danger);
  font-size: 12px;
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
  font-size: 12px;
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

@media (pointer: coarse) {
  .send-button {
    width: 40px;
    height: 40px;
  }
}
</style>
