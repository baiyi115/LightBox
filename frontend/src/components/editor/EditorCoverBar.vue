<script setup lang="ts">
import { coverBackground, type CoverPreset } from '@/composables/editor/usePageCover'

defineProps<{
  pageCover: string | null
  pickerOpen: boolean
  presets: readonly CoverPreset[]
}>()

const emit = defineEmits<{
  'toggle-picker': []
  set: [value: string]
  clear: []
}>()
</script>

<template>
  <div class="page-cover" :class="{ 'page-cover--empty': !pageCover }">
    <div
      v-if="pageCover"
      class="page-cover__banner"
      :style="{ background: coverBackground(pageCover) ?? undefined }"
      aria-hidden="true"
    />
    <div class="page-cover__actions">
      <button
        type="button"
        class="page-cover__btn"
        :aria-expanded="pickerOpen"
        :aria-label="pageCover ? 'change cover' : 'add cover'"
        @click.stop="emit('toggle-picker')"
      >
        {{ pageCover ? '更换封面' : '添加封面' }}
      </button>
      <slot name="actions" />
      <button
        v-if="pageCover"
        type="button"
        class="page-cover__btn"
        aria-label="remove cover"
        @click.stop="emit('clear')"
      >
        移除
      </button>
      <div v-if="pickerOpen" class="cover-picker" role="listbox" aria-label="cover colors">
        <div class="cover-picker__head">
          <span>封面颜色</span>
          <button type="button" class="cover-picker__clear" @click.stop="emit('clear')">清除</button>
        </div>
        <div class="cover-picker__grid">
          <button
            v-for="preset in presets"
            :key="preset.id"
            type="button"
            class="cover-picker__swatch"
            :class="{ 'cover-picker__swatch--active': pageCover === preset.id }"
            :style="{ background: preset.value }"
            role="option"
            :aria-selected="pageCover === preset.id"
            :aria-label="preset.label"
            :title="preset.label"
            @click.stop="emit('set', preset.id)"
          />
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.page-cover {
  position: relative;
  margin: -4px 0 4px;
  min-height: 24px;
}

.page-cover--empty {
  min-height: 0;
  margin-bottom: 0;
}

.page-cover__banner {
  height: 112px;
  margin: 0 0 8px;
  border-radius: var(--lb-radius-lg);
  border: 1px solid var(--lb-border-soft);
}

.page-cover__actions {
  position: relative;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-height: 22px;
  margin-bottom: 2px;
  opacity: 0;
  transition: opacity var(--lb-motion-fast);
}

.page-cover:hover .page-cover__actions,
.page-cover:focus-within .page-cover__actions,
.page-cover--empty .page-cover__actions {
  opacity: 1;
}

@media (hover: none) {
  .page-cover__actions {
    opacity: 1;
  }
}

.page-cover__btn {
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  padding: 3px 7px;
  color: var(--lb-text-faint);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}

.page-cover:hover .page-cover__btn,
.page-cover:focus-within .page-cover__btn,
.page-cover--empty .page-cover__btn {
  background: var(--lb-surface-hover);
  color: var(--lb-text-muted);
}

.page-cover__btn:hover,
.page-cover__btn:focus-visible {
  outline: 0;
  color: var(--lb-text-strong);
  background: var(--lb-surface-active);
}

.cover-picker {
  position: absolute;
  top: calc(100% + 6px);
  left: 0;
  z-index: 50;
  width: min(320px, 100%);
  padding: 8px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  box-shadow: var(--lb-shadow-popover);
}

.cover-picker__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.cover-picker__clear {
  border: 0;
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
}

.cover-picker__clear:hover {
  color: var(--lb-text-strong);
}

.cover-picker__grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}

.cover-picker__swatch {
  height: 40px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  cursor: pointer;
  padding: 0;
}

.cover-picker__swatch--active,
.cover-picker__swatch:hover,
.cover-picker__swatch:focus-visible {
  outline: 0;
  box-shadow: 0 0 0 2px var(--lb-accent-ring);
  border-color: var(--lb-accent);
}
</style>
