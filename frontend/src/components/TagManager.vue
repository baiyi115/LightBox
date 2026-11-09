<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { storeToRefs } from 'pinia'
import { toast } from '@/utils/toast'
import { Check, Pencil, Sparkles, Tags, Trash2, X } from '@lucide/vue'
import { createTag, deleteTags, deleteUnusedTags, updateTag } from '@/api/tag'
import { confirmAction } from '@/composables/useConfirm'
import { useFocusTrap } from '@/composables/useFocusTrap'
import { useWorkspaceStore } from '@/stores/workspace'
import { reportAsyncActionError } from '@/utils/asyncAction'
import { isComposingKey } from '@/utils/keyboard'
import type { TagResponse } from '@/types/api'

const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()

const workspace = useWorkspaceStore()
const { tags } = storeToRefs(workspace)

const selectedIds = ref<Set<number>>(new Set())
const editingId = ref<number | null>(null)
const draftName = ref('')
const draftColor = ref('#8f959e')
const newTagName = ref('')
const busy = ref(false)
const panelRef = ref<HTMLElement | null>(null)

useFocusTrap(panelRef, () => props.modelValue)

const selectedCount = computed(() => selectedIds.value.size)
const allSelected = computed(() => tags.value.length > 0 && selectedIds.value.size === tags.value.length)

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      selectedIds.value = new Set()
      editingId.value = null
      void workspace.loadTags()
    }
  },
)

function close() {
  emit('update:modelValue', false)
}

// Escape leaves edit mode first, then closes the panel — same order as the
// search dialog, so a half-typed tag rename is never lost to a stray keypress.
function onKeydown(event: KeyboardEvent) {
  // Escape dismisses the IME candidate window first; leave the panel alone
  // until composition ends.
  if (isComposingKey(event)) return
  if (!props.modelValue || event.key !== 'Escape') return
  if (editingId.value !== null) {
    editingId.value = null
    return
  }
  close()
}

onMounted(() => window.addEventListener('keydown', onKeydown))
onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown))

function toggleAll() {
  selectedIds.value = allSelected.value ? new Set() : new Set(tags.value.map((tag) => tag.id))
}

function toggleTag(tagId: number) {
  const next = new Set(selectedIds.value)
  if (next.has(tagId)) {
    next.delete(tagId)
  } else {
    next.add(tagId)
  }
  selectedIds.value = next
}

function startEdit(tag: TagResponse) {
  editingId.value = tag.id
  draftName.value = tag.name
  draftColor.value = tag.color || '#8f959e'
}

async function saveEdit(tag: TagResponse) {
  const name = draftName.value.trim()
  if (!name) {
    toast.warning('标签名称不能为空')
    return
  }
  busy.value = true
  try {
    await updateTag(tag.id, { name, color: draftColor.value || null })
    editingId.value = null
    await workspace.loadTags()
    await workspace.loadNotes(false, { activate: false })
    toast.success('标签已更新')
  } catch (error) {
    reportAsyncActionError(error, '标签更新失败')
  } finally {
    busy.value = false
  }
}

async function createNewTag() {
  const name = newTagName.value.trim()
  if (!name) return
  busy.value = true
  try {
    await createTag({ name, color: null })
    newTagName.value = ''
    await workspace.loadTags()
    toast.success('标签已创建')
  } catch (error) {
    reportAsyncActionError(error, '标签创建失败')
  } finally {
    busy.value = false
  }
}

// Enter commits an IME candidate. Acting on that keydown would create or
// rename the tag with whatever was typed before the candidate was committed.
function onCreateTagKeydown(event: KeyboardEvent) {
  if (isComposingKey(event)) return
  event.preventDefault()
  void createNewTag()
}

function onSaveTagKeydown(tag: TagResponse, event: KeyboardEvent) {
  if (isComposingKey(event)) return
  event.preventDefault()
  void saveEdit(tag)
}

async function removeSelectedTags() {
  const ids = [...selectedIds.value]
  if (!ids.length) return
  const confirmed = await confirmAction({
    title: '删除标签',
    message: `确定删除选中的 ${ids.length} 个标签吗？相关笔记不会被删除，只会解除标签绑定。`,
    confirmText: '删除',
    tone: 'danger',
  })
  if (!confirmed) return
  busy.value = true
  try {
    await deleteTags({ tagIds: ids })
    selectedIds.value = new Set()
    await Promise.all([
      workspace.loadTags(),
      workspace.loadNotes(false, { activate: false }),
      workspace.reloadActiveNote(),
    ])
    toast.success('标签已删除')
  } catch (error) {
    reportAsyncActionError(error, '标签删除失败')
  } finally {
    busy.value = false
  }
}

async function cleanUnusedTags() {
  const confirmed = await confirmAction({
    title: '清理未使用标签',
    message: '将删除没有绑定到任何笔记的标签。此操作不会删除笔记内容。',
    confirmText: '清理',
    tone: 'danger',
  })
  if (!confirmed) return
  busy.value = true
  try {
    const count = await deleteUnusedTags()
    await workspace.loadTags()
    toast.success(count ? `已清理 ${count} 个标签` : '没有需要清理的标签')
  } catch (error) {
    reportAsyncActionError(error, '未使用标签清理失败')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <Teleport to="body">
    <div v-if="modelValue" class="tag-mask" @click.self="close">
      <aside ref="panelRef" class="tag-panel" role="dialog" aria-modal="true" aria-label="标签管理" tabindex="-1">
        <header class="tag-head lb-side-panel-header">
          <div>
            <h2>标签管理</h2>
            <p>{{ tags.length }} 个标签</p>
          </div>
          <button type="button" class="icon-action" aria-label="关闭标签管理" @click="close">
            <X :size="16" />
          </button>
        </header>

        <div class="tag-create">
          <input
            v-model="newTagName"
            name="new-tag-name"
            autocomplete="off"
            aria-label="新标签名称"
            placeholder="新标签名称"
            :disabled="busy"
            @keydown.enter="onCreateTagKeydown"
          />
          <button type="button" :disabled="busy || !newTagName.trim()" @click="createNewTag">新建</button>
        </div>

        <div class="tag-toolbar">
          <button type="button" class="plain" :disabled="tags.length === 0" @click="toggleAll">
            {{ allSelected ? '取消全选' : '全选' }}
          </button>
          <button
            type="button"
            class="plain danger"
            :disabled="selectedCount === 0 || busy"
            @click="removeSelectedTags"
          >
            <Trash2 :size="15" />
            删除 {{ selectedCount || '' }}
          </button>
          <button type="button" class="plain" :disabled="busy" @click="cleanUnusedTags">
            <Sparkles :size="15" />
            清理未使用
          </button>
        </div>

        <div class="tag-list lb-scroll">
          <p v-if="tags.length === 0" class="empty">还没有标签</p>
          <article
            v-for="tag in tags"
            :key="tag.id"
            class="tag-row"
            :class="{ 'tag-row--editing': editingId === tag.id }"
          >
            <label class="check-box">
              <input
                type="checkbox"
                :name="`tag-select-${tag.id}`"
                :aria-label="`选择标签 ${tag.name}`"
                :checked="selectedIds.has(tag.id)"
                @change="toggleTag(tag.id)"
              />
              <span />
            </label>

            <template v-if="editingId === tag.id">
              <input
                v-model="draftName"
                class="tag-name-input"
                name="tag-name"
                autocomplete="off"
                aria-label="标签名称"
                @keydown.enter="onSaveTagKeydown(tag, $event)"
              />
              <input v-model="draftColor" class="tag-color-input" type="color" name="tag-color" aria-label="标签颜色" />
              <button type="button" class="icon-action" :disabled="busy" aria-label="保存标签" @click="saveEdit(tag)">
                <Check :size="15" />
              </button>
            </template>

            <template v-else>
              <span class="tag-dot" :style="{ background: tag.color || '#8f959e' }" />
              <div class="tag-main">
                <strong>{{ tag.name }}</strong>
                <small>#{{ tag.id }}</small>
              </div>
              <button type="button" class="icon-action" aria-label="编辑标签" @click="startEdit(tag)">
                <Pencil :size="15" />
              </button>
            </template>
          </article>
        </div>

        <footer class="tag-foot">
          <Tags :size="15" />
          <span>AI 自动标签已默认关闭，建议标签需要你手动确认后再保留。</span>
        </footer>
      </aside>
    </div>
  </Teleport>
</template>

<style scoped>
.tag-mask {
  position: fixed;
  inset: 0;
  z-index: var(--lb-z-panel);
  background: var(--lb-backdrop);
}

.tag-panel {
  position: fixed;
  top: 12px;
  right: 12px;
  bottom: 12px;
  width: 400px;
  display: flex;
  flex-direction: column;
  border: 1px solid var(--lb-border-strong);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  box-shadow: var(--lb-shadow-popover);
  overflow: hidden;
  animation: tag-panel-in var(--lb-motion-pop);
  contain: layout;
  will-change: opacity, transform;
}

.tag-head {
  padding: 0 12px;
}

.icon-action {
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
}

.icon-action:hover {
  background: var(--lb-surface-hover);
  color: var(--lb-text-strong);
}

.tag-create,
.tag-toolbar {
  display: flex;
  gap: 6px;
  margin: 12px 12px 0;
}

.tag-create input,
.tag-name-input {
  min-width: 0;
  flex: 1;
  height: 32px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-sm);
  background: var(--lb-floating-bg);
  color: var(--lb-text);
  padding: 0 8px;
  font: inherit;
  font-size: 13px;
  outline: none;
}

.tag-create input:focus,
.tag-name-input:focus {
  border-color: var(--lb-border-strong);
}

.tag-create button,
.plain {
  min-height: 32px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-inverse-bg);
  color: var(--lb-inverse-text);
  padding: 0 10px;
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition:
    background-color var(--lb-motion-fast),
    opacity var(--lb-motion-fast);
}

.plain {
  background: var(--lb-surface-hover);
  color: var(--lb-text);
}

.plain.danger {
  color: var(--lb-danger);
}

.plain.danger:not(:disabled):hover {
  background: var(--lb-danger-soft);
}

.tag-create button:disabled,
.plain:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.tag-list {
  flex: 1;
  min-height: 0;
  margin: 12px 8px 0;
  padding-right: 2px;
}

.tag-row {
  min-height: 36px;
  display: grid;
  grid-template-columns: 16px 12px minmax(0, 1fr) 28px;
  align-items: center;
  gap: 8px;
  padding: 4px 6px;
  border-radius: var(--lb-radius-sm);
}

.tag-row--editing {
  grid-template-columns: 16px minmax(0, 1fr) 32px 28px;
}

.tag-row:hover {
  background: var(--lb-surface-hover);
}

.check-box input {
  position: absolute;
  opacity: 0;
}

.check-box span {
  width: 16px;
  height: 16px;
  display: block;
  border: 1px solid var(--lb-border-strong);
  border-radius: var(--lb-radius-sm);
  background: var(--lb-floating-bg);
}

.check-box input:checked + span {
  border-color: var(--lb-text-strong);
  background: var(--lb-text-strong);
  box-shadow: inset 0 0 0 3px var(--lb-floating-bg);
}

.tag-dot {
  width: 12px;
  height: 12px;
  border-radius: 999px;
}

.tag-main {
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.tag-main strong {
  overflow: hidden;
  color: var(--lb-text-strong);
  font-size: 13px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tag-main small,
.tag-foot,
.empty {
  color: var(--lb-text-muted);
  font-size: 12px;
}

.tag-color-input {
  width: 32px;
  height: 32px;
  padding: 0;
  border: 0;
  background: transparent;
}

.tag-foot {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: 8px 12px 12px;
  padding: 8px 10px;
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface-hover);
  line-height: 1.5;
}

.empty {
  margin: 24px 0;
  text-align: center;
}

@keyframes tag-panel-in {
  from {
    transform: translateY(4px);
    opacity: 0;
  }
  to {
    transform: translateY(0);
    opacity: 1;
  }
}

@media (max-width: 768px) {
  .tag-panel {
    left: 12px;
    right: 12px;
    top: 12px;
    bottom: 12px;
    width: auto;
  }
}
</style>
