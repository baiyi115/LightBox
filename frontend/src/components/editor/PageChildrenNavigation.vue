<script setup lang="ts">
import { ArrowRight, Document, FolderOpened } from '@element-plus/icons-vue'
import type { NoteTreeNode } from '@/types/api'
import { displayNoteTitle } from '@/utils/noteTitle'

defineProps<{
  pages: NoteTreeNode[]
  disabled: boolean
}>()

defineEmits<{
  open: [noteId: number]
}>()
</script>

<template>
  <nav v-if="pages.length" class="page-directory" aria-label="子页面目录">
    <div class="page-directory__heading">
      <h2>目录</h2>
      <span>{{ pages.length }} 个子页面</span>
    </div>
    <ul class="page-directory__list">
      <li v-for="page in pages" :key="page.id">
        <button type="button" class="page-directory__link" :disabled="disabled" @click="$emit('open', page.id)">
          <span class="page-directory__icon" aria-hidden="true">
            <span v-if="page.icon">{{ page.icon }}</span>
            <el-icon v-else><FolderOpened v-if="page.children.length" /><Document v-else /></el-icon>
          </span>
          <span class="page-directory__title">{{ displayNoteTitle(page.title) }}</span>
          <span v-if="page.children.length" class="page-directory__count">{{ page.children.length }} 个子页面</span>
          <el-icon class="page-directory__arrow" aria-hidden="true"><ArrowRight /></el-icon>
        </button>
      </li>
    </ul>
  </nav>
</template>

<style scoped>
.page-directory {
  margin: 24px 0;
}

.page-directory__heading {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 8px;
}

.page-directory__heading h2 {
  margin: 0;
  color: var(--lb-text-strong);
  font-size: 15px;
  font-weight: 600;
}

.page-directory__heading > span {
  color: var(--lb-text-muted);
  font-size: 12px;
}

.page-directory__list {
  margin: 0;
  padding: 4px;
  list-style: none;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-sm);
}

.page-directory__link {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-height: 44px;
  padding: 10px 12px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-strong);
  text-align: left;
  font: inherit;
  font-size: 14px;
  cursor: pointer;
}

.page-directory__link:hover {
  background: var(--lb-surface-hover);
}

.page-directory__link:focus-visible {
  outline: 2px solid var(--lb-accent);
  outline-offset: -2px;
}

.page-directory__link:disabled {
  cursor: wait;
  opacity: 0.6;
}

.page-directory__icon {
  display: grid;
  flex: 0 0 20px;
  place-items: center;
  color: var(--lb-text-muted);
  font-size: 18px;
}

.page-directory__title {
  flex: 1;
  min-width: 0;
  overflow-wrap: anywhere;
  line-height: 1.5;
}

.page-directory__count {
  flex-shrink: 0;
  color: var(--lb-text-muted);
  font-size: 12px;
}

.page-directory__arrow {
  flex-shrink: 0;
  color: var(--lb-text-muted);
}

@media (max-width: 480px) {
  .page-directory__count {
    display: none;
  }
}
</style>
