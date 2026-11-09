<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Plus } from '@lucide/vue'
import { isComposingKey } from '@/utils/keyboard'

const props = defineProps<{
  icon: string | null
}>()

const emit = defineEmits<{
  select: [value: string | null]
}>()

const EMOJIS = [
  '📄',
  '📝',
  '📚',
  '📖',
  '🗂️',
  '📁',
  '🗒️',
  '📌',
  '📍',
  '🎯',
  '💡',
  '🧠',
  '🔍',
  '🛠️',
  '⚙️',
  '🧪',
  '🧩',
  '🚀',
  '✨',
  '⭐',
  '🌱',
  '🌿',
  '🌸',
  '🍀',
  '☀️',
  '🌙',
  '⛰️',
  '🌊',
  '🔥',
  '❄️',
  '🐱',
  '🦊',
  '🐳',
  '🦉',
  '🍎',
  '🍵',
  '☕',
  '🎵',
  '🎨',
  '🏠',
  '💼',
  '📊',
  '📈',
  '✅',
  '❤️',
  '🧭',
]

const open = ref(false)
const custom = ref('')
const root = ref<HTMLElement>()

function toggle() {
  open.value = !open.value
  if (open.value) custom.value = ''
}

function choose(value: string | null) {
  emit('select', value)
  open.value = false
}

function applyCustom() {
  const value = custom.value.trim().slice(0, 16)
  if (!value) return
  choose(value)
}

// Enter commits an IME candidate; applying an icon from that keydown would
// take the half-typed text instead of the character the user picked.
function onCustomKeydown(event: KeyboardEvent) {
  if (isComposingKey(event)) return
  event.preventDefault()
  applyCustom()
}

function onDocumentPointerDown(event: PointerEvent) {
  if (!open.value || root.value?.contains(event.target as Node)) return
  open.value = false
}

watch(
  () => props.icon,
  () => {
    open.value = false
  },
)

onMounted(() => document.addEventListener('pointerdown', onDocumentPointerDown))
onBeforeUnmount(() => document.removeEventListener('pointerdown', onDocumentPointerDown))
</script>

<template>
  <div ref="root" class="page-icon">
    <button
      type="button"
      class="page-icon__trigger"
      :class="{ 'page-icon__trigger--empty': !icon }"
      :aria-label="icon ? '更换页面图标' : '添加页面图标'"
      :aria-expanded="open"
      @click.stop="toggle"
    >
      <span v-if="icon" class="page-icon__emoji">{{ icon }}</span>
      <span v-else class="page-icon__add">
        <Plus :size="14" />
        图标
      </span>
    </button>

    <div v-if="open" class="page-icon__popover" role="dialog" aria-label="选择页面图标" @click.stop>
      <div class="page-icon__grid">
        <button
          v-for="emoji in EMOJIS"
          :key="emoji"
          type="button"
          class="page-icon__option"
          :class="{ 'page-icon__option--active': icon === emoji }"
          :aria-label="emoji"
          @click="choose(emoji)"
        >
          {{ emoji }}
        </button>
      </div>
      <div class="page-icon__custom">
        <input
          v-model="custom"
          type="text"
          maxlength="16"
          placeholder="自定义 emoji 或短文本"
          @keydown.enter="onCustomKeydown"
        />
        <button type="button" :disabled="!custom.trim()" @click="applyCustom">使用</button>
      </div>
      <button v-if="icon" type="button" class="page-icon__remove" @click="choose(null)">移除图标</button>
    </div>
  </div>
</template>

<style scoped>
.page-icon {
  position: relative;
  flex: 0 0 auto;
}

.page-icon__trigger {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 34px;
  height: 34px;
  border: 0;
  border-radius: var(--lb-radius-md);
  background: transparent;
  padding: 0 6px;
  color: var(--lb-text-faint);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
  transition:
    background-color var(--lb-motion-fast),
    color var(--lb-motion-fast);
}

.page-icon__trigger:hover,
.page-icon__trigger:focus-visible {
  outline: 0;
  background: var(--lb-surface-hover);
  color: var(--lb-text-muted);
}

.page-icon__trigger--empty {
  height: 22px;
  min-width: 0;
  padding: 0 7px;
  opacity: 0.45;
}

.page-icon__trigger--empty:hover,
.page-icon__trigger--empty:focus-visible {
  opacity: 1;
}

@media (hover: none) {
  .page-icon__trigger--empty {
    opacity: 0.8;
  }
}

.page-icon__emoji {
  font-size: 26px;
  line-height: 1;
}

.page-icon__add {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  white-space: nowrap;
}

.page-icon__popover {
  position: absolute;
  top: calc(100% + 6px);
  left: 0;
  z-index: var(--lb-z-popover);
  width: min(320px, calc(100vw - 24px));
  padding: 8px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  box-shadow: var(--lb-shadow-popover);
}

.page-icon__grid {
  display: grid;
  grid-template-columns: repeat(8, minmax(0, 1fr));
  gap: 2px;
}

.page-icon__option {
  height: 32px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  font-size: 18px;
  line-height: 1;
  cursor: pointer;
}

.page-icon__option:hover,
.page-icon__option:focus-visible {
  outline: 0;
  background: var(--lb-surface-hover);
}

.page-icon__option--active {
  background: color-mix(in srgb, var(--lb-accent) 12%, var(--lb-surface-active));
}

.page-icon__custom {
  display: flex;
  gap: 6px;
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--lb-border-soft);
}

.page-icon__custom input {
  min-width: 0;
  flex: 1;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-sm);
  background: var(--lb-app-bg);
  padding: 5px 8px;
  color: var(--lb-text);
  font: inherit;
  font-size: 12px;
}

.page-icon__custom input:focus {
  outline: 0;
  border-color: var(--lb-accent);
}

.page-icon__custom button,
.page-icon__remove {
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-surface-hover);
  padding: 5px 10px;
  color: var(--lb-text-muted);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}

.page-icon__custom button:disabled {
  opacity: 0.5;
  cursor: default;
}

.page-icon__custom button:not(:disabled):hover,
.page-icon__remove:hover {
  background: var(--lb-surface-active);
  color: var(--lb-text-strong);
}

.page-icon__remove {
  width: 100%;
  margin-top: 6px;
  background: transparent;
  color: var(--lb-text-faint);
}
</style>
