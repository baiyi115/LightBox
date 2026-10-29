<script setup lang="ts">
import { computed } from 'vue'
const props = defineProps<{ before: string; after: string; beforeLabel?: string; afterLabel?: string }>()
const lines = computed(() => {
  const before = props.before.split('\n'), after = props.after.split('\n')
  let start = 0, end = 0
  while (start < before.length && start < after.length && before[start] === after[start]) start++
  while (end < before.length - start && end < after.length - start && before[before.length - 1 - end] === after[after.length - 1 - end]) end++
  if (start === before.length && start === after.length) return []
  return [
    ...before.slice(Math.max(0, start - 2), start).map(text => ({ type: 'context', text })),
    ...before.slice(start, before.length - end).map(text => ({ type: 'removed', text })),
    ...after.slice(start, after.length - end).map(text => ({ type: 'added', text })),
    ...after.slice(after.length - end, after.length - end + 2).map(text => ({ type: 'context', text })),
  ]
})
</script>
<template>
  <details class="text-diff"><summary>查看内容差异</summary>
    <p><span>− {{ beforeLabel || '原内容' }}</span> / <span>＋ {{ afterLabel || '新内容' }}</span></p>
    <p v-if="!lines.length">内容一致</p>
    <pre v-else aria-label="逐行内容差异"><code v-for="(line, index) in lines" :key="index" :class="line.type">{{ line.type === 'removed' ? '− ' : line.type === 'added' ? '＋ ' : '  ' }}{{ line.text }}{{ '\n' }}</code></pre>
  </details>
</template>
<style scoped>
.text-diff { margin-top: 12px; font-size: 12px; min-width: 0; } summary { cursor: pointer; padding: 8px 0; }
pre { max-height: 320px; overflow: auto; white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.6; padding: 10px; border: 1px solid var(--border-color, #ccc); border-radius: 6px; }
code { display: inline; }.removed { background: #b423181a; color: #c24138; }.added { background: #16803c1a; color: #198044; }
</style>
