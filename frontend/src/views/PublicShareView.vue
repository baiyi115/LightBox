<script setup lang="ts">
import { nextTick, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import Vditor from 'vditor/dist/method'
import 'vditor/dist/index.css'
import { getPublicNote } from '@/api/share'
import { formatTime } from '@/utils/formatTime'
import { displayNoteTitle } from '@/utils/noteTitle'
import { coverBackground } from '@/composables/editor/usePageCover'
import type { PublicNoteResponse } from '@/types/api'

const route = useRoute()
const loading = ref(false)
const failed = ref(false)
const note = ref<PublicNoteResponse | null>(null)
const previewEl = ref<HTMLDivElement>()

onMounted(load)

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
    }
  } catch {
    failed.value = true
  } finally {
    loading.value = false
  }
}

</script>

<template>
  <main v-loading="loading" class="public-share">
    <article v-if="note" class="share-document">
      <div
        v-if="coverBackground(note.cover)"
        class="share-cover"
        :style="{ background: coverBackground(note.cover) ?? undefined }"
        aria-hidden="true"
      />
      <header class="share-head">
        <span class="share-brand">LightBox 分享</span>
        <h1 class="share-title">
          <span v-if="note.icon" class="share-icon" aria-hidden="true">{{ note.icon }}</span>
          <span>{{ displayNoteTitle(note.title, '未命名笔记') }}</span>
        </h1>
        <div class="share-meta">
          <span>更新于 {{ formatTime(note.updatedAt) }}</span>
          <span v-if="note.tags.length">{{ note.tags.map((tag) => tag.name).join('、') }}</span>
        </div>
      </header>
      <div ref="previewEl" class="share-preview vditor-reset"></div>
    </article>

    <section v-else-if="failed" class="share-state">
      <h1>分享不存在或已失效</h1>
      <p>请确认链接是否正确，或让分享者重新开启公开链接。</p>
    </section>
  </main>
</template>

<style scoped>
.public-share {
  min-height: 100vh;
  background: var(--lb-app-bg);
}

.share-document {
  width: min(var(--lb-content-max-width), calc(100% - 32px));
  margin: 0 auto;
  padding: 48px 0 80px;
}

.share-cover {
  height: 150px;
  margin-bottom: 22px;
  border-radius: var(--lb-radius-lg);
  border: 1px solid var(--lb-border-soft);
}

.share-title {
  display: flex;
  align-items: center;
  gap: 10px;
}

.share-icon {
  flex: 0 0 auto;
  font-size: 1em;
  line-height: 1;
}


.share-head {
  padding-bottom: 24px;
  border-bottom: 1px solid var(--lb-border);
}

.share-brand {
  color: var(--lb-text-muted);
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.02em;
}

.share-head h1 {
  margin: 12px 0 10px;
  color: var(--lb-text-strong);
  font-size: clamp(30px, 4vw, 40px);
  line-height: 1.15;
  font-weight: 700;
}

.share-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  color: var(--lb-text-muted);
  font-size: 13px;
}

.share-preview {
  padding-top: 28px;
  color: var(--lb-text-strong);
  font-size: 16px;
  line-height: 1.75;
}

.share-state {
  width: min(520px, calc(100% - 32px));
  margin: 0 auto;
  padding-top: 22vh;
  text-align: center;
}

.share-state h1 {
  margin: 0 0 10px;
  color: var(--lb-text-strong);
  font-size: 24px;
}

.share-state p {
  margin: 0;
  color: var(--lb-text-muted);
  font-size: 14px;
}
</style>
