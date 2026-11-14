<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { X } from '@lucide/vue'
import { getAgentCitation } from '@/api/agent'
import { request, isHttpStatus } from '@/api/http'
import type { NoteDetail } from '@/types/api'
import {
  isEvidenceExpired,
  normalizeEvidence,
  verifyCitationLocation,
  type AgentCitationEvidence,
  type AgentSource,
  type CitationLocation,
} from '@/utils/agentCitation'

const props = defineProps<{ source: AgentSource }>()
const emit = defineEmits<{ close: []; openNote: [noteId: number] }>()
const dialog = ref<HTMLDialogElement | null>(null)
const mark = ref<HTMLElement | null>(null)
const loading = ref(true)
const error = ref('')
const evidence = ref<AgentCitationEvidence | null>(null)
const location = ref<CitationLocation | null>(null)
const rawContent = ref<string | null>(null)
const showRaw = ref(false)
const controller = new AbortController()
let expiryTimer: ReturnType<typeof setTimeout> | undefined

const redacted = computed(
  () => evidence.value?.locatorStatus === 'unavailable' || evidence.value?.locatorStatus === 'expired',
)
const statusMessage = computed(() => {
  switch (evidence.value?.locatorStatus) {
    case 'current':
      return '来源状态：当前版本。精确定位还需核对版本、完整原文哈希与片段范围。'
    case 'stale':
      return '笔记版本已变化。下面是引用时的历史原始片段，不跳转当前近似位置。'
    case 'unavailable':
      return '引用已删除或无权访问，无法显示标题、历史片段或原文。'
    case 'expired':
      return '引用证据已过期，无法显示标题、历史片段或原文。'
    case 'unlocatable':
      return '引用没有可验证的原文范围，仅显示历史原始片段。'
    default:
      return ''
  }
})
const heading = computed(() =>
  Array.isArray(evidence.value?.headingPath) ? evidence.value.headingPath.join(' / ') : evidence.value?.headingPath,
)

function expiryText(value?: string | number) {
  if (value === undefined) return ''
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? String(value) : date.toLocaleString()
}

function expire() {
  const value = evidence.value
  if (!value) return
  // Drop all content as soon as retention expires, including the verified raw snapshot.
  evidence.value = {
    citationId: value.citationId,
    runId: value.runId,
    noteId: value.noteId,
    sourceVersion: value.sourceVersion,
    locatorStatus: 'expired',
    expiresAt: value.expiresAt,
  }
  location.value = null
  rawContent.value = null
  showRaw.value = false
}

function armExpiry() {
  const value = evidence.value
  if (!value) return
  if (isEvidenceExpired(value)) return expire()
  const until = typeof value.expiresAt === 'number' ? value.expiresAt : Date.parse(value.expiresAt ?? '')
  if (Number.isFinite(until)) expiryTimer = setTimeout(armExpiry, Math.min(until - Date.now(), 2_147_483_647))
}

async function loadEvidence() {
  try {
    const result = await getAgentCitation(props.source.runId, props.source.citationId, controller.signal)
    if (controller.signal.aborted) return
    const verified = normalizeEvidence(result, props.source)
    if (!verified) {
      error.value = '服务器返回的证据与引用不一致，无法展示或定位。'
      return
    }
    evidence.value = verified
    armExpiry()
    if (redacted.value || verified.locatorStatus !== 'current') return
    // Fetch a fresh cloud snapshot. Never use a stale editor store or historical tooltip.
    try {
      const note = await request<NoteDetail>({
        url: `/notes/${verified.noteId}`,
        method: 'get',
        signal: controller.signal,
        silent: true,
      })
      const checked = await verifyCitationLocation(verified, note)
      if (controller.signal.aborted || redacted.value) return
      location.value = checked
      if (checked.exact) rawContent.value = note.contentMd
    } catch (failure) {
      if (controller.signal.aborted) return
      if (isHttpStatus(failure, 403) || isHttpStatus(failure, 404) || isHttpStatus(failure, 410)) {
        // Access may change between the evidence and note GETs. Hide previously returned content too.
        evidence.value = { ...props.source, locatorStatus: isHttpStatus(failure, 410) ? 'expired' : 'unavailable' }
        rawContent.value = null
        location.value = null
      } else location.value = { exact: false, reason: '当前原文读取失败，仅显示服务器返回的历史片段。' }
    }
  } catch (failure) {
    if (controller.signal.aborted) return
    if (isHttpStatus(failure, 403) || isHttpStatus(failure, 404) || isHttpStatus(failure, 410))
      evidence.value = { ...props.source, locatorStatus: isHttpStatus(failure, 410) ? 'expired' : 'unavailable' }
    else error.value = '引用核验失败。请关闭后重试，未使用历史消息中的正文。'
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}

async function locateRaw() {
  if (!evidence.value || isEvidenceExpired(evidence.value)) return expire()
  if (!location.value?.exact || rawContent.value === null) return
  showRaw.value = true
  await nextTick()
  mark.value?.scrollIntoView({ block: 'center', behavior: 'instant' })
  mark.value?.focus({ preventScroll: true })
}

function openNote() {
  if (!evidence.value || isEvidenceExpired(evidence.value)) return expire()
  if (redacted.value || loading.value) return
  emit('openNote', evidence.value.noteId)
  emit('close')
}

onMounted(() => {
  dialog.value?.showModal()
  void loadEvidence()
})
onBeforeUnmount(() => {
  controller.abort()
  clearTimeout(expiryTimer)
  dialog.value?.close()
})
</script>

<template>
  <dialog ref="dialog" class="citation-dialog" aria-label="版本化引用证据" @cancel.prevent="emit('close')">
    <header>
      <h2>引用证据</h2>
      <button type="button" aria-label="关闭引用证据" autofocus @click="emit('close')"><X :size="18" /></button>
    </header>
    <div class="citation-dialog__body lb-scroll" :aria-busy="loading">
      <p class="citation-identity">[{{ source.citationId }}] · 运行 #{{ source.runId }} · 笔记 #{{ source.noteId }}</p>
      <p v-if="loading" role="status">正在向服务器核验引用与原文…</p>
      <p v-if="error" role="alert">{{ error }}</p>
      <template v-if="evidence">
        <p role="status" class="citation-status">{{ statusMessage }}</p>
        <p class="citation-version">
          来源版本：{{ evidence.sourceVersion === undefined ? '未记录，无法验证定位' : `v${evidence.sourceVersion}` }}
        </p>
        <p v-if="evidence.expiresAt !== undefined" class="citation-meta">
          证据到期：{{ expiryText(evidence.expiresAt) }}
        </p>
        <template v-if="!redacted">
          <h3 v-if="evidence.title">{{ evidence.title }}</h3>
          <p v-if="evidence.sourceUpdatedAt" class="citation-meta">来源更新时间：{{ evidence.sourceUpdatedAt }}</p>
          <p v-if="heading" class="citation-meta">章节：{{ heading }}</p>
          <h3>引用时的历史原始片段</h3>
          <pre v-if="evidence.excerpt !== undefined" class="citation-excerpt">{{ evidence.excerpt }}</pre>
          <p v-else>服务器未提供可展示的历史片段。</p>
          <p v-if="location && !location.exact" role="status">{{ location.reason }}</p>
          <p class="citation-hint">
            当前编辑器无法精确定位版本化引用。可查看原始证据；打开笔记只导航，不执行近似高亮。
          </p>
          <template v-if="location?.exact && rawContent !== null">
            <p class="citation-verified">已核对版本、完整原文 SHA-256 与 UTF-16 片段范围。</p>
            <button type="button" class="citation-action" @click="locateRaw">在已核验原始 Markdown 中定位</button>
            <section v-if="showRaw" class="citation-raw" aria-label="已核验原始 Markdown">
              <h3>只读原始 Markdown · v{{ evidence.sourceVersion }}</h3>
              <p class="citation-meta">
                UTF-16 范围 [{{ location.startOffset }}, {{ location.endOffset }})，标记对应历史片段。
              </p>
              <pre><span>{{ rawContent.slice(0, location.startOffset) }}</span><mark ref="mark" tabindex="-1">{{ rawContent.slice(location.startOffset, location.endOffset) }}</mark><span>{{ rawContent.slice(location.endOffset) }}</span></pre>
            </section>
          </template>
        </template>
      </template>
    </div>
    <footer>
      <button v-if="evidence && !redacted && !loading" type="button" class="citation-action" @click="openNote">
        打开当前笔记，不定位
      </button>
      <button type="button" class="citation-action" @click="emit('close')">关闭</button>
    </footer>
  </dialog>
</template>

<style scoped>
.citation-dialog {
  width: min(720px, calc(100vw - 32px));
  max-height: min(840px, calc(100dvh - 32px));
  padding: 0;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  color: var(--lb-text);
  box-shadow: var(--lb-shadow-lg);
}
.citation-dialog[open] {
  display: flex;
  flex-direction: column;
}
.citation-dialog::backdrop {
  background: rgba(15, 18, 25, 0.55);
}
.citation-dialog header,
.citation-dialog footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 18px;
}
.citation-dialog header {
  border-bottom: 1px solid var(--lb-border);
}
.citation-dialog header h2 {
  margin: 0;
  font-size: 16px;
}
.citation-dialog header button {
  display: grid;
  place-items: center;
  border: 0;
  padding: 5px;
  border-radius: var(--lb-radius-sm);
  color: var(--lb-text-muted);
  background: transparent;
  cursor: pointer;
}
.citation-dialog footer {
  justify-content: flex-end;
  border-top: 1px solid var(--lb-border);
}
.citation-dialog__body {
  padding: 4px 18px 16px;
  overflow: auto;
  min-height: 0;
  font-size: 13px;
  line-height: 1.7;
  overflow-wrap: anywhere;
}
.citation-dialog__body h3 {
  margin: 14px 0 6px;
  font-size: 13px;
}
.citation-identity,
.citation-meta,
.citation-hint {
  color: var(--lb-text-muted);
  font-size: 12px;
}
.citation-status {
  padding: 9px 12px;
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface-hover);
}
.citation-excerpt,
.citation-raw pre {
  margin: 6px 0;
  padding: 12px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: var(--lb-app-bg);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  font:
    12px/1.7 ui-monospace,
    SFMono-Regular,
    Consolas,
    monospace;
}
.citation-raw pre {
  max-height: 320px;
  overflow: auto;
}
.citation-raw mark {
  background: var(--lb-accent-soft);
  color: var(--lb-text-strong);
  outline: 2px solid var(--lb-accent);
}
.citation-verified {
  color: var(--lb-green-text);
}
.citation-action {
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  padding: 7px 10px;
  background: var(--lb-surface);
  color: var(--lb-text);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}
.citation-action:hover {
  background: var(--lb-surface-hover);
}
</style>
