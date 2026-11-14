import { createServer } from 'vite'
import vue from '@vitejs/plugin-vue'
import tailwindcss from '@tailwindcss/vite'
import { fileURLToPath } from 'node:url'
import { createHash } from 'node:crypto'

const citationScenes = new Set([
  'citation-current',
  'citation-stale',
  'citation-unavailable',
  'citation-expired',
  'citation-unlocatable',
  'citation-hash-changed',
])
const citationContent = '# 版本化证据 😀\n\n## 精确定位\n\n- **历史原始片段🚀**\n\n同名词语不应触发近似定位。\n'
const citationExcerpt = '**历史原始片段🚀**'
const citationOffset = citationContent.indexOf(citationExcerpt)
const citationHash = (value) => createHash('sha256').update(value, 'utf8').digest('hex')
const citationSource = (ordinal = 1) => ({ citationId: `E7_${ordinal}`, runId: 7, noteId: 42, sourceVersion: 3 })
const citationResponse = (scene) => {
  const locatorStatus =
    scene === 'citation-stale'
      ? 'stale'
      : scene === 'citation-unavailable'
        ? 'unavailable'
        : scene === 'citation-expired'
          ? 'expired'
          : scene === 'citation-unlocatable'
            ? 'unlocatable'
            : 'current'
  const descriptor = { ...citationSource(), locatorStatus }
  if (locatorStatus === 'unavailable' || locatorStatus === 'expired') return descriptor
  return {
    ...descriptor,
    title: '服务器核验的笔记标题',
    headingPath: ['版本化证据 😀', '精确定位'],
    sourceUpdatedAt: '2026-11-13T09:00:00Z',
    contentHash: citationHash(citationContent),
    excerpt: citationExcerpt,
    excerptHash: citationHash(citationExcerpt),
    startOffset: citationOffset,
    endOffset: citationOffset + citationExcerpt.length,
  }
}

const root = fileURLToPath(new URL('../../', import.meta.url))
const counts = new Map()
const requests = []
const stamp = () => new Date().toISOString()
const action = {
  actionId: 'fixture-action',
  toolCallId: 'tool-1',
  type: 'create_note',
  status: 'pending',
  title: '待确认测试笔记',
  contentMd: '只有点击确认才可写入',
  expiresAt: Date.now() + 3600000,
}
const server = await createServer({
  configFile: false,
  root,
  envDir: fileURLToPath(new URL('./', import.meta.url)),
  define: { 'import.meta.env.VITE_API_BASE_URL': JSON.stringify('') },
  resolve: { alias: { '@': `${root}src` } },
  plugins: [
    vue(),
    tailwindcss(),
    {
      name: 'isolated-recovery-http-fixture',
      configureServer(vite) {
        vite.middlewares.use((req, res, next) => {
          const url = new URL(req.url, 'http://localhost')
          if (url.pathname === '/') {
            req.url = `/tests/recovery-harness/index.html${url.search}`
            return next()
          }
          if (url.pathname === '/__fixture/stats') {
            res.setHeader('Content-Type', 'application/json')
            return res.end(JSON.stringify({ requests, mutations: requests.filter((r) => r.method !== 'GET').length }))
          }
          if (!url.pathname.startsWith('/api/')) return next()
          const scene = new URL(req.headers.referer ?? 'http://localhost').searchParams.get('scenario') ?? 'running'
          requests.push({ method: req.method, path: url.pathname + url.search, scene })
          const reply = (data, code = 200) => {
            res.statusCode = code
            res.setHeader('Content-Type', 'application/json')
            res.end(
              JSON.stringify({ code: code === 200 ? 0 : code, data, message: code === 200 ? '' : 'fixture offline' }),
            )
          }
          const isCitation = citationScenes.has(scene)
          if (req.method !== 'GET') return reply({ unexpectedMutation: true }, 405)
          if (isCitation && url.pathname === '/api/agent/runs/7/citations/E7_1') return reply(citationResponse(scene))
          if (isCitation && url.pathname === '/api/agent/runs/7/citations/E7_2')
            return reply({ ...citationResponse(scene), ...citationSource(2) })
          if (isCitation && url.pathname === '/api/notes/42') {
            return reply({
              id: 42,
              title: '当前笔记',
              version: 3,
              contentMd: scene === 'citation-hash-changed' ? `${citationContent}追加更新` : citationContent,
            })
          }
          if (url.pathname === '/api/agent/conversations')
            return reply({
              records: [1, 2].map((id) => ({
                id,
                title: `恢复验收会话 ${id}`,
                status: 'active',
                createdAt: stamp(),
                updatedAt: stamp(),
              })),
              total: 2,
            })
          const conversation = Number(url.pathname.match(/conversations\/(\d+)/)?.[1] ?? 1)
          const key = `${scene}:${conversation}`
          const status = () =>
            conversation === 2
              ? 'SUCCEEDED'
              : scene === 'running' || scene === 'slow'
                ? (counts.get(key) ?? 0) >= 3
                  ? 'SUCCEEDED'
                  : 'RUNNING'
                : scene === 'waiting'
                  ? 'WAITING_APPROVAL'
                  : scene === 'restart'
                    ? 'FAILED'
                    : 'SUCCEEDED'
          const message = () => ({
            id: conversation * 20,
            conversationId: conversation,
            role: 'assistant',
            status: status() === 'RUNNING' ? 'generating' : status() === 'FAILED' ? 'failed' : 'completed',
            content:
              status() === 'RUNNING'
                ? ''
                : isCitation
                  ? '已登记引用 [E7_1]，同笔记另一片段 [E7_2]。未知引用 [E7_999]，其他运行 [E8_1]，旧数字 [42]、序号 [1]。\n\n> 系统说明：无效引用保持为纯文本。\n\n代码 `[E7_1]` 不作为可点击引用。'
                  : scene === 'restart' && conversation === 1
                    ? '服务重启中断，未重新执行。'
                    : `会话 ${conversation} 的数据库权威回答，不采用临时流式文字。`,
            metadataJson: JSON.stringify({
              references: isCitation
                ? [
                    { ...citationSource(), title: '不可展示的历史缓存标题', excerpt: '不可展示的历史缓存正文' },
                    { noteId: 42, title: '旧数字来源', index: 1 },
                  ]
                : [],
              tools: [{ id: 'tool-1', name: 'list_notes', status: 'completed', summary: '已读取测试来源' }],
              actions: scene === 'waiting' && conversation === 1 ? [action] : [],
            }),
            createdAt: stamp(),
            updatedAt: stamp(),
          })
          if (url.pathname.endsWith('/messages'))
            return reply({
              records: [
                {
                  id: conversation * 20 - 1,
                  conversationId: conversation,
                  role: 'user',
                  content: `会话 ${conversation} 的测试问题`,
                  status: 'completed',
                  createdAt: stamp(),
                  updatedAt: stamp(),
                },
                message(),
              ],
              total: 2,
            })
          if (url.pathname.endsWith('/recovery')) {
            counts.set(key, (counts.get(key) ?? 0) + 1)
            if (scene === 'offline' && counts.get(key) === 1) return reply(null, 503)
            const data = {
              run: {
                id: conversation * 7,
                conversationId: conversation,
                assistantMessageId: conversation * 20,
                status: status(),
              },
              highWatermark: 3,
              eventsComplete: scene !== 'incomplete',
              pendingActions: scene === 'waiting' && conversation === 1 ? [action] : [],
            }
            if (scene === 'slow' && conversation === 1) return setTimeout(() => reply(data), 6000)
            return reply(data)
          }
          if (url.pathname.endsWith('/event-page')) {
            if (isCitation) {
              const references = [
                citationSource(),
                citationSource(2),
                { ref: 'E7_999', noteId: 42, title: '候选检索 ref' },
              ]
              return reply({
                events: [
                  {
                    runId: 7,
                    seq: 1,
                    eventType: 'references',
                    payloadJson: JSON.stringify({ type: 'references', data: JSON.stringify(references) }),
                  },
                  {
                    runId: 7,
                    seq: 2,
                    eventType: 'answer',
                    payloadJson: JSON.stringify({ type: 'answer', data: message().content }),
                  },
                  {
                    runId: 7,
                    seq: 3,
                    eventType: 'references',
                    payloadJson: JSON.stringify({ type: 'references', data: JSON.stringify(references) }),
                  },
                ],
                nextSeq: 3,
                hasMore: false,
                highWatermark: 3,
                eventsComplete: true,
              })
            }
            if (scene === 'incomplete')
              return reply({ events: [], nextSeq: 0, hasMore: false, highWatermark: 0, eventsComplete: false })
            const runId = Number(url.pathname.match(/runs\/(\d+)/)[1])
            const after = Number(url.searchParams.get('afterSeq'))
            const event = (seq) => ({
              runId,
              seq,
              eventType: seq === 1 ? 'thinking' : seq === 2 ? 'tool_call' : 'tool_result',
              payloadJson: JSON.stringify({
                type: seq === 1 ? 'thinking' : seq === 2 ? 'tool_call' : 'tool_result',
                id: seq === 1 ? null : 'tool-1',
                name: seq === 1 ? null : 'list_notes',
                data: seq === 1 ? '恢复已提交步骤' : seq === 2 ? '{}' : '已读取测试来源',
              }),
            })
            return reply({
              events: after === 0 ? [event(1), event(2)] : [event(2), event(3)],
              nextSeq: after === 0 ? 2 : 3,
              hasMore: after === 0,
              highWatermark: 3,
              eventsComplete: true,
            })
          }
          return reply(null, 404)
        })
      },
    },
  ],
  server: { host: '127.0.0.1', port: 4191, strictPort: true },
})
await server.listen()
server.printUrls()
