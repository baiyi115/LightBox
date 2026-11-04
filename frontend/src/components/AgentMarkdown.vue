<script setup lang="ts">
import { computed } from 'vue'

interface Source {
  noteId: number
  title: string
  excerpt?: string
  index?: number
}

interface Token {
  type: 'text' | 'reference' | 'strong' | 'code'
  text: string
  noteId?: number
  preview?: string
  unavailable?: boolean
}

interface Block {
  type: 'paragraph' | 'heading' | 'quote' | 'list' | 'code'
  level?: number
  ordered?: boolean
  lines: Token[][]
  raw?: string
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
const blocks = computed(() => parseBlocks(props.content))

function openReference(token: Token) {
  if (!token.unavailable && token.noteId != null) emit('openNote', token.noteId)
}

function parseBlocks(content: string): Block[] {
  const lines = content.replace(/\r/g, '').split('\n')
  const result: Block[] = []
  let index = 0
  while (index < lines.length) {
    const line = lines[index]
    if (!line.trim()) {
      index += 1
      continue
    }
    if (line.trimStart().startsWith('```')) {
      const code: string[] = []
      index += 1
      while (index < lines.length && !lines[index].trimStart().startsWith('```')) {
        code.push(lines[index++])
      }
      index += 1
      result.push({ type: 'code', lines: [], raw: code.join('\n') })
      continue
    }
    const heading = line.match(/^(#{1,3})\s+(.+)$/)
    if (heading) {
      result.push({ type: 'heading', level: heading[1].length, lines: [parseInline(heading[2])] })
      index += 1
      continue
    }
    if (/^>\s?/.test(line)) {
      const quoteLines: Token[][] = []
      while (index < lines.length && /^>\s?/.test(lines[index])) {
        quoteLines.push(parseInline(lines[index++].replace(/^>\s?/, '')))
      }
      result.push({ type: 'quote', lines: quoteLines })
      continue
    }
    const list = line.match(/^\s*(?:([-*])|(\d+)\.)\s+(.+)$/)
    if (list) {
      const ordered = Boolean(list[2])
      const items: Token[][] = []
      while (index < lines.length) {
        const item = lines[index].match(/^\s*(?:([-*])|(\d+)\.)\s+(.+)$/)
        if (!item || Boolean(item[2]) !== ordered) break
        items.push(parseInline(item[3]))
        index += 1
      }
      result.push({ type: 'list', ordered, lines: items })
      continue
    }
    const paragraph = [line]
    index += 1
    while (
      index < lines.length &&
      lines[index].trim() &&
      !/^(#{1,3})\s+/.test(lines[index]) &&
      !/^>\s?/.test(lines[index]) &&
      !/^\s*(?:[-*]|\d+\.)\s+/.test(lines[index]) &&
      !lines[index].trimStart().startsWith('```')
    ) {
      paragraph.push(lines[index++])
    }
    result.push({ type: 'paragraph', lines: [parseInline(paragraph.join('\n'))] })
  }
  return result
}

function parseInline(value: string): Token[] {
  const tokens: Token[] = []
  const pattern = /(\[\d+]|\*\*[^*]+\*\*|`[^`]+`)/g
  let cursor = 0
  let match: RegExpExecArray | null
  while ((match = pattern.exec(value)) !== null) {
    if (match.index > cursor) tokens.push({ type: 'text', text: value.slice(cursor, match.index) })
    const raw = match[0]
    if (/^\[\d+]$/.test(raw)) {
      const idOrIndex = Number(raw.slice(1, -1))
      const source = props.sources.find((item) => item.noteId === idOrIndex || item.index === idOrIndex)
      if (source) {
        const noteId = source.noteId
        tokens.push({
          type: 'reference',
          text: raw,
          noteId,
          preview: props.unavailableNoteIds.includes(noteId)
            ? '该引用已删除或无权访问'
            : source.excerpt
              ? `${source.title}\n${source.excerpt}`
              : source.title,
          unavailable: props.unavailableNoteIds.includes(noteId),
        })
      } else {
        tokens.push({ type: 'text', text: raw })
      }
    } else if (raw.startsWith('**')) {
      tokens.push({ type: 'strong', text: raw.slice(2, -2) })
    } else {
      tokens.push({ type: 'code', text: raw.slice(1, -1) })
    }
    cursor = match.index + raw.length
  }
  if (cursor < value.length) tokens.push({ type: 'text', text: value.slice(cursor) })
  return tokens.length ? tokens : [{ type: 'text', text: value }]
}
</script>

<template>
  <div class="agent-markdown">
    <template v-for="(block, blockIndex) in blocks" :key="blockIndex">
      <pre v-if="block.type === 'code'"><code>{{ block.raw }}</code></pre>
      <component :is="`h${block.level}`" v-else-if="block.type === 'heading'">
        <template v-for="(token, index) in block.lines[0]" :key="index">
          <strong v-if="token.type === 'strong'">{{ token.text }}</strong>
          <code v-else-if="token.type === 'code'">{{ token.text }}</code>
          <button
            v-else-if="token.type === 'reference' && token.noteId != null"
            type="button"
            class="reference"
            :class="{ unavailable: token.unavailable }"
            :aria-disabled="token.unavailable"
            :title="token.unavailable ? token.preview : undefined"
            @click="openReference(token)"
          >
            {{ token.text }}<span>{{ token.preview }}</span>
          </button>
          <span v-else>{{ token.text }}</span>
        </template>
      </component>
      <blockquote v-else-if="block.type === 'quote'">
        <p v-for="(line, lineIndex) in block.lines" :key="lineIndex">
          <template v-for="(token, index) in line" :key="index">
            <strong v-if="token.type === 'strong'">{{ token.text }}</strong>
            <code v-else-if="token.type === 'code'">{{ token.text }}</code>
            <button
              v-else-if="token.type === 'reference' && token.noteId != null"
              type="button"
              class="reference"
              :class="{ unavailable: token.unavailable }"
              :aria-disabled="token.unavailable"
              :title="token.unavailable ? token.preview : undefined"
              @click="openReference(token)"
            >
              {{ token.text }}<span>{{ token.preview }}</span>
            </button>
            <span v-else>{{ token.text }}</span>
          </template>
        </p>
      </blockquote>
      <component :is="block.ordered ? 'ol' : 'ul'" v-else-if="block.type === 'list'">
        <li v-for="(line, lineIndex) in block.lines" :key="lineIndex">
          <template v-for="(token, index) in line" :key="index">
            <strong v-if="token.type === 'strong'">{{ token.text }}</strong>
            <code v-else-if="token.type === 'code'">{{ token.text }}</code>
            <button
              v-else-if="token.type === 'reference' && token.noteId != null"
              type="button"
              class="reference"
              :class="{ unavailable: token.unavailable }"
              :aria-disabled="token.unavailable"
              :title="token.unavailable ? token.preview : undefined"
              @click="openReference(token)"
            >
              {{ token.text }}<span>{{ token.preview }}</span>
            </button>
            <span v-else>{{ token.text }}</span>
          </template>
        </li>
      </component>
      <p v-else>
        <template v-for="(token, index) in block.lines[0]" :key="index">
          <strong v-if="token.type === 'strong'">{{ token.text }}</strong>
          <code v-else-if="token.type === 'code'">{{ token.text }}</code>
          <button
            v-else-if="token.type === 'reference' && token.noteId != null"
            type="button"
            class="reference"
            :class="{ unavailable: token.unavailable }"
            :aria-disabled="token.unavailable"
            :title="token.unavailable ? token.preview : undefined"
            @click="openReference(token)"
          >
            {{ token.text }}<span>{{ token.preview }}</span>
          </button>
          <span v-else>{{ token.text }}</span>
        </template>
      </p>
    </template>
  </div>
</template>

<style scoped>
.agent-markdown p,
.agent-markdown blockquote,
.agent-markdown pre,
.agent-markdown ul,
.agent-markdown ol,
.agent-markdown h1,
.agent-markdown h2,
.agent-markdown h3 {
  margin: 0 0 11px;
}

.agent-markdown > :last-child {
  margin-bottom: 0;
}
.agent-markdown h1 {
  font-size: 1.35em;
}
.agent-markdown h2 {
  font-size: 1.2em;
}
.agent-markdown h3 {
  font-size: 1.08em;
}
.agent-markdown ul,
.agent-markdown ol {
  padding-left: 21px;
}
.agent-markdown li + li {
  margin-top: 4px;
}

.agent-markdown blockquote {
  border-left: 2px solid var(--lb-border-strong);
  padding-left: 10px;
  color: var(--lb-text-muted);
}

.agent-markdown blockquote p {
  margin-bottom: 4px;
}

.agent-markdown pre {
  overflow-x: auto;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-app-bg);
  padding: 10px 12px;
  font-size: 11px;
  line-height: 1.6;
}

/* Code reads as code — monospace, neutral chip — rather than as a highlighted
   phrase. Red inline code is the loudest "chat app" tell in the panel. */
.agent-markdown :not(pre) > code {
  border-radius: var(--lb-radius-sm);
  background: var(--lb-chip-bg);
  padding: 1.5px 5px;
  color: var(--lb-text);
  font-family: ui-monospace, SFMono-Regular, 'SF Mono', Menlo, Consolas, monospace;
  font-size: 0.85em;
}

.reference {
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

.reference:hover,
.reference:focus-visible {
  outline: 0;
  background: var(--lb-accent);
  color: #fff;
}

.reference.unavailable {
  background: var(--lb-surface-hover);
  color: var(--lb-text-muted);
  text-decoration: line-through;
  cursor: not-allowed;
}

.reference.unavailable:hover,
.reference.unavailable:focus-visible {
  background: var(--lb-surface-hover);
  color: var(--lb-text-muted);
}

.reference > span {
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

.reference:hover > span,
.reference:focus-visible > span {
  display: block;
}
</style>
