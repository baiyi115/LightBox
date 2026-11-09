<script setup lang="ts">
import { computed } from 'vue'
import MarkdownIt from 'markdown-it'
import DOMPurify from 'dompurify'

interface Source {
  noteId: number
  title: string
  excerpt?: string
  index?: number
}

const props = withDefaults(
  defineProps<{
    content: string
    sources: Source[]
    unavailableNoteIds?: number[]
  }>(),
  {
    unavailableNoteIds: () => [],
  },
)
const emit = defineEmits<{ openNote: [noteId: number] }>()

/** Citations are note ids in brackets, e.g. `[13848]`. */
const NOTE_REFERENCE = /^\[(\d+)]/

const md = new MarkdownIt({ html: false, linkify: true, breaks: true })

/**
 * Turn `[123]` into a chip instead of literal text. Registered before the `link`
 * rule so a citation inside a table cell or list item still wins, except when it
 * is followed by `(`, which makes it a real markdown link.
 */
md.inline.ruler.before('link', 'note_reference', (state, silent) => {
  if (state.src.charCodeAt(state.pos) !== 0x5b) return false
  const match = NOTE_REFERENCE.exec(state.src.slice(state.pos, state.posMax))
  if (!match || state.src.charCodeAt(state.pos + match[0].length) === 0x28) return false
  if (!silent) {
    const token = state.push('note_reference', '', 0)
    token.content = match[1]
  }
  state.pos += match[0].length
  return true
})

md.renderer.rules.note_reference = (tokens, index) => {
  const label = `[${tokens[index].content}]`
  const numeric = Number(tokens[index].content)
  const source = props.sources.find((item) => item.noteId === numeric || item.index === numeric)
  if (!source) return md.utils.escapeHtml(label)
  const unavailable = props.unavailableNoteIds.includes(source.noteId)
  const preview = unavailable
    ? '该引用已删除或无权访问'
    : source.excerpt
      ? `${source.title}\n${source.excerpt}`
      : source.title
  const attributes = unavailable
    ? `aria-disabled="true" title="${md.utils.escapeHtml(preview)}"`
    : `data-note-id="${source.noteId}"`
  return (
    `<button type="button" class="reference${unavailable ? ' unavailable' : ''}" ${attributes}>` +
    `${md.utils.escapeHtml(label)}<span class="reference-preview">${md.utils.escapeHtml(preview)}</span></button>`
  )
}

// Answers cite pages, not the web: any link leaves the app in a new tab and
// cannot reach back through window.opener.
const renderLinkOpen =
  md.renderer.rules.link_open ?? ((tokens, index, options, _env, self) => self.renderToken(tokens, index, options))
md.renderer.rules.link_open = (tokens, index, options, env, self) => {
  tokens[index].attrSet('target', '_blank')
  tokens[index].attrSet('rel', 'noopener noreferrer')
  return renderLinkOpen(tokens, index, options, env, self)
}

// A table wider than the panel scrolls on its own instead of stretching the answer.
md.renderer.rules.table_open = () => '<div class="md-table"><table>\n'
md.renderer.rules.table_close = () => '</table></div>\n'

const html = computed(() =>
  DOMPurify.sanitize(md.render(props.content ?? ''), {
    ADD_ATTR: ['target'],
    // Model output is untrusted. markdown-it already refuses raw HTML; these stay
    // blocked so a crafted answer cannot pull in remote media or restyle the panel.
    FORBID_TAGS: ['style', 'img', 'iframe', 'video', 'audio', 'form', 'input', 'textarea', 'select'],
  }),
)

function onReferenceClick(event: MouseEvent) {
  const chip = (event.target as HTMLElement | null)?.closest<HTMLElement>('.reference')
  if (!chip?.dataset.noteId) return
  const noteId = Number(chip.dataset.noteId)
  if (Number.isFinite(noteId)) emit('openNote', noteId)
}
</script>

<template>
  <div class="agent-markdown" @click="onReferenceClick" v-html="html" />
</template>

<style scoped>
/* The answer is injected with v-html, so its nodes carry no scope attribute and
   every selector below has to pierce into it with :deep(). */
.agent-markdown :deep(h1),
.agent-markdown :deep(h2),
.agent-markdown :deep(h3),
.agent-markdown :deep(h4),
.agent-markdown :deep(h5),
.agent-markdown :deep(h6),
.agent-markdown :deep(p),
.agent-markdown :deep(ul),
.agent-markdown :deep(ol),
.agent-markdown :deep(blockquote),
.agent-markdown :deep(pre),
.agent-markdown :deep(hr),
.agent-markdown :deep(.md-table) {
  margin: 0 0 11px;
}

.agent-markdown > :deep(:last-child) {
  margin-bottom: 0;
}

.agent-markdown :deep(h1) {
  font-size: 1.35em;
}

.agent-markdown :deep(h2) {
  font-size: 1.2em;
}

.agent-markdown :deep(h3) {
  font-size: 1.08em;
}

.agent-markdown :deep(h4),
.agent-markdown :deep(h5),
.agent-markdown :deep(h6) {
  font-size: 1em;
  font-weight: 600;
}

.agent-markdown :deep(h1),
.agent-markdown :deep(h2),
.agent-markdown :deep(h3),
.agent-markdown :deep(h4) {
  font-weight: 650;
  line-height: 1.35;
}

.agent-markdown :deep(ul),
.agent-markdown :deep(ol) {
  padding-left: 21px;
}

.agent-markdown :deep(li + li) {
  margin-top: 4px;
}

.agent-markdown :deep(li > p) {
  margin: 0 0 4px;
}

.agent-markdown :deep(li > p:last-child) {
  margin-bottom: 0;
}

.agent-markdown :deep(ul ul),
.agent-markdown :deep(ul ol),
.agent-markdown :deep(ol ul),
.agent-markdown :deep(ol ol) {
  margin: 4px 0 0;
}

.agent-markdown :deep(blockquote) {
  border-left: 2px solid var(--lb-border-strong);
  padding-left: 10px;
  color: var(--lb-text-muted);
}

.agent-markdown :deep(blockquote p) {
  margin-bottom: 4px;
}

.agent-markdown :deep(hr) {
  border: 0;
  border-top: 1px solid var(--lb-border);
}

.agent-markdown :deep(pre) {
  overflow-x: auto;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-app-bg);
  padding: 10px 12px;
  font-size: 12px;
  line-height: 1.6;
}

.agent-markdown :deep(.md-table) {
  overflow-x: auto;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
}

.agent-markdown :deep(table) {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
  line-height: 1.5;
}

.agent-markdown :deep(th),
.agent-markdown :deep(td) {
  border-right: 1px solid var(--lb-border);
  border-bottom: 1px solid var(--lb-border);
  padding: 6px 9px;
  text-align: left;
  vertical-align: top;
}

.agent-markdown :deep(th) {
  background: var(--lb-surface-hover);
  font-weight: 600;
  white-space: nowrap;
}

.agent-markdown :deep(th:last-child),
.agent-markdown :deep(td:last-child) {
  border-right: 0;
}

.agent-markdown :deep(tr:last-child td) {
  border-bottom: 0;
}

.agent-markdown :deep(a) {
  color: var(--lb-accent-strong);
  text-decoration: underline;
  text-underline-offset: 2px;
}

/* Code reads as code — monospace, neutral chip — rather than as a highlighted
   phrase. Red inline code is the loudest "chat app" tell in the panel. */
.agent-markdown :deep(:not(pre) > code) {
  border-radius: var(--lb-radius-sm);
  background: var(--lb-chip-bg);
  padding: 1.5px 5px;
  color: var(--lb-text);
  font-family: ui-monospace, SFMono-Regular, 'SF Mono', Menlo, Consolas, monospace;
  font-size: 0.85em;
}

.agent-markdown :deep(.reference) {
  position: relative;
  display: inline;
  margin: 0 1px;
  border: 0;
  border-radius: var(--lb-radius-sm);
  background: var(--lb-accent-soft);
  padding: 1px 4px;
  color: var(--lb-accent-strong);
  font: inherit;
  font-weight: 700;
  cursor: pointer;
}

.agent-markdown :deep(.reference:hover),
.agent-markdown :deep(.reference:focus-visible) {
  outline: 0;
  background: var(--lb-accent);
  color: #fff;
}

.agent-markdown :deep(.reference.unavailable) {
  background: var(--lb-surface-hover);
  color: var(--lb-text-muted);
  text-decoration: line-through;
  cursor: not-allowed;
}

.agent-markdown :deep(.reference.unavailable:hover),
.agent-markdown :deep(.reference.unavailable:focus-visible) {
  background: var(--lb-surface-hover);
  color: var(--lb-text-muted);
}

.agent-markdown :deep(.reference-preview) {
  position: absolute;
  top: calc(100% + 7px);
  left: 50%;
  z-index: 3;
  width: 220px;
  display: none;
  transform: translateX(-50%);
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
  padding: 8px 9px;
  box-shadow: var(--lb-shadow-popover);
  color: var(--lb-text);
  font-size: 12px;
  font-weight: 400;
  line-height: 1.5;
  text-align: left;
  white-space: pre-wrap;
}

.agent-markdown :deep(.reference:hover .reference-preview),
.agent-markdown :deep(.reference:focus-visible .reference-preview) {
  display: block;
}
</style>
