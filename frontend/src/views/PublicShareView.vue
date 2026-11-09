<script setup lang="ts">
import { nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import Vditor from 'vditor/dist/method'
import 'vditor/dist/index.css'
import { getPublicNote } from '@/api/share'
import { formatTime } from '@/utils/formatTime'
import { markImagesLazy } from '@/utils/lazyImages'
import { displayNoteTitle } from '@/utils/noteTitle'
import { coverBackground } from '@/composables/editor/usePageCover'
import type { PublicNoteResponse } from '@/types/api'

const route = useRoute()
const loading = ref(false)
const failed = ref(false)
const note = ref<PublicNoteResponse | null>(null)
const previewEl = ref<HTMLDivElement>()

onMounted(load)

watch(note, (value) => {
  document.title = value ? `${displayNoteTitle(value.title)} · LightBox` : 'LightBox 分享'
})

onUnmounted(() => {
  document.title = 'LightBox 拾光'
})

async function load() {
  const token = String(route.params.token || '')
  if (!token) {
    failed.value = true
    return
  }
  loading.value = true
  failed.value = false
  try {
    note.value = await getPublicNote(token)
    await nextTick()
    if (previewEl.value) {
      await Vditor.preview(previewEl.value, note.value.contentMd || '', {
        cdn: __VDITOR_CDN__,
        mode: 'light',
        hljs: { style: 'github' },
      })
      markImagesLazy(previewEl.value)
    }
  } catch {
    failed.value = true
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <main v-loading="loading" class="min-h-screen bg-app">
    <article v-if="note" class="mx-auto w-[min(var(--lb-content-max-width),calc(100%_-_32px))] pt-14 pb-20">
      <div
        v-if="coverBackground(note.cover)"
        class="mb-6 h-[150px] rounded-lg border border-border-soft"
        :style="{ background: coverBackground(note.cover) ?? undefined }"
        aria-hidden="true"
      />
      <header class="pb-6 border-b border-border">
        <span class="text-[11px] font-medium tracking-[0.08em] text-text-muted uppercase">LightBox 分享</span>
        <h1
          class="mt-3 mb-2.5 flex items-center gap-2.5 text-[clamp(30px,4vw,40px)] leading-[1.15] font-semibold tracking-[-0.02em] text-text-strong text-balance"
        >
          <span v-if="note.icon" class="shrink-0 text-[1em] leading-none" aria-hidden="true">{{ note.icon }}</span>
          <span>{{ displayNoteTitle(note.title, '未命名笔记') }}</span>
        </h1>
        <div class="flex flex-wrap gap-2.5 text-[12px] text-text-muted">
          <span>更新于 {{ formatTime(note.updatedAt) }}</span>
          <span v-if="note.tags.length">{{ note.tags.map((tag) => tag.name).join('、') }}</span>
        </div>
      </header>
      <div ref="previewEl" class="share-preview vditor-reset"></div>
    </article>

    <section v-else-if="failed" class="mx-auto w-[min(520px,calc(100%_-_32px))] pt-[22vh] text-center">
      <h1 class="mb-2.5 text-[24px] font-semibold tracking-[-0.01em] text-text-strong">分享不存在或已失效</h1>
      <p class="m-0 text-[14px] leading-[1.7] text-text-muted">请确认链接是否正确，或让分享者重新开启公开链接。</p>
    </section>
  </main>
</template>

<style scoped>
/* Vditor renders the body, so its typography is tuned here rather than with
   utilities that would have to fight vditor-reset's specificity. */
.share-preview {
  padding-top: 28px;
  color: var(--lb-text-strong);
  font-size: 16px;
  line-height: 1.75;
}
</style>
