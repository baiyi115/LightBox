<script setup lang="ts">
import { Close, Delete } from '@element-plus/icons-vue'
import type { AgentConversation } from '@/api/agent'
import { formatShortTime } from '@/utils/formatTime'

defineProps<{
  open: boolean
  conversations: AgentConversation[]
  currentConversationId: number | null
  conversationTotal: number
  loading: boolean
  error: string
  hasMore: boolean
}>()

const emit = defineEmits<{
  close: []
  select: [conversation: AgentConversation]
  remove: [conversation: AgentConversation]
  'load-more': []
  retry: []
}>()
</script>

<template>
  <Transition name="history-drawer">
    <aside v-if="open" class="history-drawer" aria-label="Agent 对话历史">
      <header>
        <div>
          <strong>对话历史</strong>
          <small>{{ conversationTotal }} 个对话</small>
        </div>
        <button type="button" aria-label="关闭历史记录" @click="emit('close')">
          <el-icon><Close /></el-icon>
        </button>
      </header>
      <div class="history-list lb-scroll">
        <div v-if="error" class="panel-load-error lb-error-state lb-error-state--compact" role="status">
          <strong>加载失败</strong>
          <p>{{ error }}</p>
          <button type="button" class="lb-error-state__action lb-error-state__action--ghost" @click="emit('retry')">重试</button>
        </div>
        <div
          v-for="conversation in conversations"
          :key="conversation.id"
          class="history-item"
          :class="{ active: conversation.id === currentConversationId }"
        >
          <button type="button" class="history-item__select" @click="emit('select', conversation)">
            <span class="history-item__main">
              <strong>{{ conversation.title }}</strong>
              <small>{{ formatShortTime(conversation.updatedAt) }}</small>
            </span>
          </button>
          <button
            type="button"
            class="history-item__delete"
            aria-label="删除对话"
            @click="emit('remove', conversation)"
          >
            <el-icon><Delete /></el-icon>
          </button>
        </div>
        <button
          v-if="hasMore"
          type="button"
          class="history-more"
          :disabled="loading"
          @click="emit('load-more')"
        >
          {{ loading ? '加载中…' : '加载更多' }}
        </button>
        <div v-if="!conversations.length && !loading" class="history-empty lb-empty-state lb-empty-state--compact">
          <strong>还没有历史对话</strong>
          <p>新会话会出现在这里。</p>
        </div>
      </div>
    </aside>
  </Transition>
</template>

<style scoped>
.history-drawer {
  position: absolute;
  inset: var(--lb-panel-header-height) 0 0;
  z-index: 4;
  display: flex;
  flex-direction: column;
  background: var(--lb-surface);
}

.history-drawer > header {
  min-height: var(--lb-panel-header-height);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 12px 0 16px;
  border-bottom: 1px solid var(--lb-border);
}

.history-drawer > header > div {
  display: flex;
  flex-direction: column;
}

.history-drawer header strong {
  color: var(--lb-text-strong);
  font-size: 13px;
}

.history-drawer header small {
  color: var(--lb-text-muted);
  font-size: 12px;
}

.history-drawer header button {
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
}

.history-drawer header button:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.history-list {
  flex: 1;
  overflow: auto;
  padding: 8px;
}

.history-item {
  width: 100%;
  min-height: 48px;
  display: flex;
  align-items: center;
  gap: 8px;
  border-radius: var(--lb-radius-lg);
  background: transparent;
  padding: 0 8px 0 0;
}

.history-item:hover,
.history-item.active {
  background: var(--lb-surface-hover);
}

.history-item.active {
  box-shadow: inset 2px 0 0 var(--lb-accent);
}

.history-item__select {
  min-width: 0;
  min-height: 48px;
  flex: 1;
  display: flex;
  align-items: center;
  border: 0;
  background: transparent;
  padding: 7px 8px 7px 10px;
  text-align: left;
  cursor: pointer;
}

.history-item__main {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.history-item__main strong {
  overflow: hidden;
  color: var(--lb-text-strong);
  font-size: 12px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.history-item__main small {
  color: var(--lb-text-muted);
  font-size: 12px;
}

.history-item__delete {
  width: 30px;
  height: 30px;
  display: grid;
  flex-shrink: 0;
  place-items: center;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  color: transparent;
  cursor: pointer;
}

.history-item:hover .history-item__delete,
.history-item__delete:focus-visible {
  color: var(--lb-text-muted);
}

@media (hover: none) {
  .history-item__delete {
    color: var(--lb-text-muted);
  }
}

.history-item__delete:hover {
  background: var(--lb-danger-soft);
  color: var(--lb-danger);
}

.history-more {
  width: 100%;
  height: 36px;
  border: 0;
  background: transparent;
  color: var(--lb-text-muted);
  font-size: 12px;
  cursor: pointer;
}

.history-empty {
  min-height: 120px;
  padding: 24px 12px;
}

.panel-load-error {
  min-height: 96px;
}

.history-drawer-enter-active,
.history-drawer-leave-active {
  transition: transform var(--lb-motion-fast), opacity var(--lb-motion-fast);
}

.history-drawer-enter-from,
.history-drawer-leave-to {
  opacity: 0;
  transform: translateX(18px);
}
</style>
