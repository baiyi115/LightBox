import { createApp, h, ref } from 'vue'
import AgentPanel from '../../src/components/AgentPanel.vue'
import '../../src/styles/tailwind.css'
import '../../src/styles/global.css'
import { setToken } from '../../src/api/http'

// This isolated fixture origin never holds a real account token.
setToken('local-recovery-fixture-not-a-credential')
localStorage.setItem('lightbox_agent_conversation_id', '1')
createApp({
  setup() {
    const opened = ref(true)
    const openedNote = ref<number | null>(null)
    const scenarios = [
      'running',
      'success',
      'waiting',
      'restart',
      'incomplete',
      'offline',
      'slow',
      'citation-current',
      'citation-stale',
      'citation-unavailable',
      'citation-expired',
      'citation-unlocatable',
      'citation-hash-changed',
    ]
    const scenario = new URLSearchParams(location.search).get('scenario') ?? 'running'
    return () =>
      h('main', { style: 'height:100vh;display:grid;grid-template-columns:260px 1fr;gap:24px;padding:20px' }, [
        h('aside', [
          h('h1', 'Agent L2 / L3 验收'),
          h('p', '真实 AgentPanel + 可控 HTTP 夹具；不是线上环境，也不调用模型。'),
          ...scenarios.map((name) => h('p', [h('a', { href: `?scenario=${name}` }, name)])),
          h(
            'button',
            {
              onClick: () => {
                opened.value = !opened.value
              },
            },
            '打开 / 关闭面板',
          ),
          h('p', [h('a', { href: '/__fixture/stats', target: '_blank' }, '请求计数')]),
          h('p', `场景：${scenario}`),
          h('p', { id: 'opened-note' }, `openNote：${openedNote.value ?? '未调用'}`),
        ]),
        h('div', { style: 'height:calc(100vh - 40px);max-width:1000px;border:1px solid #aaa' }, [
          h(AgentPanel, {
            modelValue: opened.value,
            'onOpen-note': (noteId: number) => {
              openedNote.value = noteId
            },
            'onUpdate:modelValue': (value: boolean) => {
              opened.value = value
            },
          }),
        ]),
      ])
  },
}).mount('#app')
