<script setup lang="ts">
import { computed, ref, watch } from 'vue'

const props = defineProps<{
  before: string
  after: string
  beforeLabel?: string
  afterLabel?: string
}>()

type DiffType = 'context' | 'removed' | 'added'

interface DiffLine {
  type: DiffType
  text: string
  beforeLine: number | null
  afterLine: number | null
}

type DiffRow = DiffLine | { type: 'gap'; count: number }

const FOLD_CONTEXT_LINES = 2
/** Above this the quadratic table would be wasteful; long notes get a coarse diff. */
const LCS_CELL_LIMIT = 4_000_000

const expanded = ref(false)

const diff = computed(() => buildDiff(props.before.split('\n'), props.after.split('\n')))
const rows = computed<DiffRow[]>(() => (expanded.value ? diff.value : foldContext(diff.value)))
const addedCount = computed(() => diff.value.filter((line) => line.type === 'added').length)
const removedCount = computed(() => diff.value.filter((line) => line.type === 'removed').length)

watch(
  () => [props.before, props.after],
  () => {
    expanded.value = false
  },
)

function buildDiff(before: string[], after: string[]): DiffLine[] {
  if (before.length * after.length > LCS_CELL_LIMIT) {
    return prefixSuffixDiff(before, after)
  }
  // dp[i][j] = LCS length of before[i:] and after[j:].
  const dp: Uint32Array[] = Array.from(
    { length: before.length + 1 },
    () => new Uint32Array(after.length + 1),
  )
  for (let i = before.length - 1; i >= 0; i -= 1) {
    for (let j = after.length - 1; j >= 0; j -= 1) {
      dp[i][j] = before[i] === after[j]
        ? dp[i + 1][j + 1] + 1
        : Math.max(dp[i + 1][j], dp[i][j + 1])
    }
  }

  const lines: DiffLine[] = []
  let i = 0
  let j = 0
  while (i < before.length || j < after.length) {
    if (i < before.length && j < after.length && before[i] === after[j]) {
      lines.push({ type: 'context', text: before[i], beforeLine: i + 1, afterLine: j + 1 })
      i += 1
      j += 1
    } else if (j < after.length && (i === before.length || dp[i][j + 1] >= dp[i + 1][j])) {
      lines.push({ type: 'added', text: after[j], beforeLine: null, afterLine: j + 1 })
      j += 1
    } else {
      lines.push({ type: 'removed', text: before[i], beforeLine: i + 1, afterLine: null })
      i += 1
    }
  }
  return lines
}

/** Fallback for very long notes: trim the unchanged head and tail only. */
function prefixSuffixDiff(before: string[], after: string[]): DiffLine[] {
  let start = 0
  while (start < before.length && start < after.length && before[start] === after[start]) {
    start += 1
  }
  let endBefore = before.length
  let endAfter = after.length
  while (endBefore > start && endAfter > start && before[endBefore - 1] === after[endAfter - 1]) {
    endBefore -= 1
    endAfter -= 1
  }
  const lines: DiffLine[] = []
  for (let i = 0; i < start; i += 1) {
    lines.push({ type: 'context', text: before[i], beforeLine: i + 1, afterLine: i + 1 })
  }
  for (let i = start; i < endBefore; i += 1) {
    lines.push({ type: 'removed', text: before[i], beforeLine: i + 1, afterLine: null })
  }
  for (let i = start; i < endAfter; i += 1) {
    lines.push({ type: 'added', text: after[i], beforeLine: null, afterLine: i + 1 })
  }
  for (let i = endBefore; i < before.length; i += 1) {
    lines.push({
      type: 'context',
      text: before[i],
      beforeLine: i + 1,
      afterLine: after.length - (before.length - i),
    })
  }
  return lines
}

/** Collapse long unchanged runs so a one-line edit does not hide under context. */
function foldContext(lines: DiffLine[]): DiffRow[] {
  const rows: DiffRow[] = []
  let index = 0
  while (index < lines.length) {
    if (lines[index].type !== 'context') {
      rows.push(lines[index])
      index += 1
      continue
    }
    let end = index
    while (end < lines.length && lines[end].type === 'context') {
      end += 1
    }
    const run = lines.slice(index, end)
    if (run.length <= FOLD_CONTEXT_LINES * 2 + 1) {
      rows.push(...run)
    } else {
      rows.push(...run.slice(0, FOLD_CONTEXT_LINES))
      rows.push({ type: 'gap', count: run.length - FOLD_CONTEXT_LINES * 2 })
      rows.push(...run.slice(-FOLD_CONTEXT_LINES))
    }
    index = end
  }
  return rows
}
</script>

<template>
  <details class="text-diff">
    <summary class="text-diff__summary">
      查看内容差异
      <span class="text-diff__stats">
        <span v-if="addedCount" class="text-diff__stat text-diff__stat--added">+{{ addedCount }}</span>
        <span v-if="removedCount" class="text-diff__stat text-diff__stat--removed">−{{ removedCount }}</span>
      </span>
    </summary>

    <div class="text-diff__legend">
      <span>− {{ beforeLabel || '原内容' }}</span>
      <span>＋ {{ afterLabel || '新内容' }}</span>
    </div>

    <p v-if="!diff.length" class="text-diff__empty">内容一致</p>
    <div v-else class="text-diff__body" role="table" aria-label="逐行内容差异">
      <template v-for="(row, index) in rows" :key="index">
        <button
          v-if="row.type === 'gap'"
          type="button"
          class="text-diff__gap"
          @click.prevent="expanded = true"
        >… 展开 {{ row.count }} 行未修改</button>
        <div v-else class="text-diff__row" :class="`text-diff__row--${row.type}`" role="row">
          <span class="text-diff__gutter">{{ row.beforeLine ?? '' }}</span>
          <span class="text-diff__gutter">{{ row.afterLine ?? '' }}</span>
          <span class="text-diff__sign" aria-hidden="true">
            {{ row.type === 'removed' ? '−' : row.type === 'added' ? '＋' : ' ' }}
          </span>
          <code class="text-diff__text">{{ row.text || ' ' }}</code>
        </div>
      </template>
    </div>
  </details>
</template>

<style scoped>
.text-diff {
  margin-top: 12px;
  min-width: 0;
  font-size: 12px;
}

.text-diff__summary {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 0;
  color: var(--lb-text-muted);
  cursor: pointer;
}

.text-diff__summary:hover {
  color: var(--lb-text-strong);
}

.text-diff__stats {
  display: inline-flex;
  gap: 6px;
  font-family: var(--lb-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 11px;
}

.text-diff__stat--added {
  color: var(--lb-diff-added-text);
}

.text-diff__stat--removed {
  color: var(--lb-diff-removed-text);
}

.text-diff__legend {
  display: flex;
  gap: 16px;
  margin: 2px 0 8px;
  color: var(--lb-text-faint);
  font-size: 11px;
}

.text-diff__empty {
  margin: 4px 0;
  color: var(--lb-text-faint);
}

.text-diff__body {
  max-height: 320px;
  overflow: auto;
  border: 1px solid var(--lb-border-soft);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface-subtle);
  padding: 4px 0;
}

.text-diff__row {
  display: grid;
  grid-template-columns: 34px 34px 18px minmax(0, 1fr);
  align-items: start;
  min-height: 20px;
  line-height: 1.55;
}

.text-diff__gutter {
  padding: 0 4px;
  color: var(--lb-diff-gutter);
  font-family: var(--lb-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 11px;
  text-align: right;
  user-select: none;
}

.text-diff__sign {
  color: var(--lb-text-faint);
  text-align: center;
  user-select: none;
}

.text-diff__text {
  padding: 0 8px 0 2px;
  color: var(--lb-text);
  font-family: var(--lb-font-mono, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 12px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.text-diff__row--added {
  background: var(--lb-diff-added-bg);
}

.text-diff__row--added .text-diff__text,
.text-diff__row--added .text-diff__sign {
  color: var(--lb-diff-added-text);
}

.text-diff__row--removed {
  background: var(--lb-diff-removed-bg);
}

.text-diff__row--removed .text-diff__text,
.text-diff__row--removed .text-diff__sign {
  color: var(--lb-diff-removed-text);
}

.text-diff__gap {
  width: 100%;
  border: 0;
  background: transparent;
  padding: 3px 8px;
  color: var(--lb-text-faint);
  font: inherit;
  font-size: 11px;
  text-align: center;
  cursor: pointer;
}

.text-diff__gap:hover,
.text-diff__gap:focus-visible {
  outline: 0;
  color: var(--lb-accent);
}
</style>
