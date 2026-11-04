<script setup lang="ts">
import { computed } from 'vue'
import TextDiff from '@/components/TextDiff.vue'
import type { AgentActionRequest } from '@/api/agent'
import { actionTarget, actionTitle, isActionExpired } from '@/utils/agentMessage'

const props = defineProps<{
  action: AgentActionRequest
  embedded?: boolean
  busy?: boolean
  error?: string
}>()

const emit = defineEmits<{
  approve: []
  reject: []
}>()

const expired = computed(() => isActionExpired(props.action))
</script>

<template>
  <article
    class="action-card"
    :class="{ 'action-card--embedded': embedded, 'action-card--expired': expired }"
  >
    <span class="action-card__eyebrow">
      {{ expired ? '操作已过期' : '需要确认' }}
    </span>
    <h3>{{ actionTitle(action) }}</h3>
    <p class="action-card__target">{{ actionTarget(action) }}</p>
    <blockquote v-if="action.contentPreview">{{ action.contentPreview }}</blockquote>
    <TextDiff
      v-if="action.type === 'update_note' && action.baseContentMd != null && action.contentMd != null"
      :before="action.baseContentMd"
      :after="action.contentMd"
      after-label="Agent 提议"
    />
    <p v-if="error" class="action-card__error" role="status">{{ error }}</p>
    <footer v-if="!expired">
      <button
        type="button"
        class="action-secondary"
        :disabled="busy"
        @click="emit('reject')"
      >取消</button>
      <button
        type="button"
        class="action-primary"
        :disabled="busy"
        @click="emit('approve')"
      >{{ busy ? '处理中…' : error ? '重试执行' : '确认执行' }}</button>
    </footer>
  </article>
</template>

<style scoped>
.action-card {
  border: 1px solid color-mix(in srgb, var(--lb-yellow-text) 18%, var(--lb-border));
  border-radius: var(--lb-radius-lg);
  background: var(--lb-yellow-bg);
  padding: 11px 12px;
}

.action-card--embedded {
  margin-top: 9px;
}

.action-card--expired {
  border-color: var(--lb-border);
  background: var(--lb-surface-subtle);
  box-shadow: none;
  opacity: 0.78;
}

.action-card--expired .action-card__eyebrow {
  color: var(--lb-text-muted);
}

.action-card__eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--lb-yellow-text);
  font-size: 10px;
  font-weight: 650;
  letter-spacing: 0.06em;
  text-transform: uppercase;
}

.action-card h3 {
  margin: 6px 0 2px;
  color: var(--lb-text-strong);
  font-size: 13px;
  font-weight: 650;
  letter-spacing: -0.01em;
}

.action-card__target {
  margin: 0;
  color: var(--lb-text-muted);
  font-size: 11px;
}

.action-card blockquote {
  margin: 9px 0 0;
  border-left: 2px solid color-mix(in srgb, var(--lb-yellow-text) 35%, transparent);
  padding-left: 8px;
  color: var(--lb-text);
  font-size: 12px;
  line-height: 1.55;
}

.action-card__error {
  margin: 8px 0 0;
  color: var(--lb-danger);
  font-size: 12px;
  line-height: 1.5;
}

.action-card footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 12px;
}

.action-card footer button {
  min-height: 32px;
  border: 0;
  border-radius: var(--lb-radius-md);
  padding: 0 12px;
  font-size: 12px;
  font-weight: 550;
  cursor: pointer;
  transition: background var(--lb-motion-fast), opacity var(--lb-motion-fast);
}

.action-secondary {
  background: color-mix(in srgb, var(--lb-surface) 82%, transparent);
  color: var(--lb-text);
  border: 1px solid var(--lb-border-soft) !important;
}

.action-secondary:hover:not(:disabled) {
  background: var(--lb-surface);
}

.action-primary {
  background: var(--lb-inverse-bg);
  color: var(--lb-inverse-text);
}

.action-primary:hover:not(:disabled) {
  background: color-mix(in srgb, var(--lb-inverse-bg) 86%, var(--lb-inverse-text));
}

.action-card footer button:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
</style>
