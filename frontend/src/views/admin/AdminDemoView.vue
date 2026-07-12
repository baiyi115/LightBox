<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index'
import {
  getDemoConfig,
  getSiteConfig,
  updateDemoConfig,
  updateSiteConfig,
} from '@/api/admin'
import type { DemoConfig, DemoConfigUpdate, SiteConfig } from '@/types/api'

const loading = ref(true)
const saving = ref(false)
const site = ref<SiteConfig | null>(null)
const form = reactive<DemoConfigUpdate>({
  enabled: false,
  title: '',
  notice: '',
  defaultNoteKey: '',
  suggestedPrompts: [],
  capabilities: {
    NOTE_EDIT: true,
    NOTE_DELETE: true,
    FOLDER_MANAGE: true,
    TAG_MANAGE: true,
    SHARE: true,
    IMAGE_UPLOAD: true,
    AGENT: true,
    AGENT_WRITE: true,
  },
  sessionTtlMinutes: 60,
  maxActiveSessions: 50,
  sessionAiQuota: 20,
  dailyAiQuota: 500,
})

const capabilityKeys = [
  'NOTE_EDIT',
  'NOTE_DELETE',
  'FOLDER_MANAGE',
  'TAG_MANAGE',
  'SHARE',
  'IMAGE_UPLOAD',
  'AGENT',
  'AGENT_WRITE',
] as const

const promptsText = ref('')

onMounted(async () => {
  try {
    const [config, siteConfig] = await Promise.all([getDemoConfig(), getSiteConfig()])
    applyConfig(config)
    site.value = siteConfig
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '加载配置失败')
  } finally {
    loading.value = false
  }
})

function applyConfig(config: DemoConfig) {
  form.enabled = config.enabled
  form.title = config.title
  form.notice = config.notice
  form.defaultNoteKey = config.defaultNoteKey ?? ''
  form.suggestedPrompts = [...(config.suggestedPrompts ?? [])]
  form.capabilities = { ...form.capabilities, ...config.capabilities }
  form.sessionTtlMinutes = config.sessionTtlMinutes
  form.maxActiveSessions = config.maxActiveSessions
  form.sessionAiQuota = config.sessionAiQuota
  form.dailyAiQuota = config.dailyAiQuota
  promptsText.value = form.suggestedPrompts.join('\n')
}

async function save() {
  saving.value = true
  try {
    form.suggestedPrompts = promptsText.value
      .split('\n')
      .map((line) => line.trim())
      .filter(Boolean)
    const config = await updateDemoConfig({ ...form })
    applyConfig(config)
    ElMessage.success('演示配置已保存')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '保存失败')
  } finally {
    saving.value = false
  }
}

async function toggleRegistration() {
  if (!site.value) return
  try {
    site.value = await updateSiteConfig(!site.value.registrationEnabled)
    ElMessage.success(site.value.registrationEnabled ? '已开启注册' : '已关闭注册')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '更新失败')
  }
}
</script>

<template>
  <div class="page">
    <header>
      <h1>演示概览与配置</h1>
      <p>控制公开演示开关、能力边界、配额与站点注册。</p>
    </header>

    <div v-if="loading" class="state">加载中…</div>
    <template v-else>
      <section class="card">
        <div class="row between">
          <div>
            <h2>站点注册</h2>
            <p>{{ site?.registrationEnabled ? '当前允许新用户注册' : '当前关闭注册' }}</p>
          </div>
          <button type="button" @click="toggleRegistration">
            {{ site?.registrationEnabled ? '关闭注册' : '开启注册' }}
          </button>
        </div>
      </section>

      <section class="card form">
        <label class="check">
          <input v-model="form.enabled" type="checkbox" />
          启用公开演示
        </label>

        <label>
          <span>标题</span>
          <input v-model="form.title" type="text" />
        </label>
        <label>
          <span>公告</span>
          <textarea v-model="form.notice" rows="3" />
        </label>
        <label>
          <span>默认笔记 Key</span>
          <input v-model="form.defaultNoteKey" type="text" />
        </label>
        <label>
          <span>推荐提示（每行一条）</span>
          <textarea v-model="promptsText" rows="4" />
        </label>

        <div class="grid">
          <label>
            <span>会话时长（分钟）</span>
            <input v-model.number="form.sessionTtlMinutes" type="number" min="10" max="1440" />
          </label>
          <label>
            <span>最大活跃会话</span>
            <input v-model.number="form.maxActiveSessions" type="number" min="1" max="1000" />
          </label>
          <label>
            <span>会话 AI 配额</span>
            <input v-model.number="form.sessionAiQuota" type="number" min="0" />
          </label>
          <label>
            <span>每日 AI 配额</span>
            <input v-model.number="form.dailyAiQuota" type="number" min="0" />
          </label>
        </div>

        <div class="caps">
          <h3>能力开关</h3>
          <label v-for="key in capabilityKeys" :key="key" class="check">
            <input v-model="form.capabilities[key]" type="checkbox" />
            {{ key }}
          </label>
        </div>

        <button type="button" class="primary" :disabled="saving" @click="save">
          {{ saving ? '保存中…' : '保存配置' }}
        </button>
      </section>
    </template>
  </div>
</template>

<style scoped>
.page {
  max-width: 860px;
}

header h1 {
  margin: 0 0 8px;
  font-size: 28px;
}

header p,
.state,
.card p {
  color: var(--lb-text-muted);
}

.card {
  margin-top: 20px;
  padding: 20px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
}

.row.between {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.form {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

label {
  display: flex;
  flex-direction: column;
  gap: 6px;
  color: var(--lb-text);
}

label span {
  font-size: 13px;
  color: var(--lb-text-muted);
}

input[type='text'],
input[type='number'],
textarea {
  padding: 10px 12px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface-subtle);
}

.check {
  flex-direction: row;
  align-items: center;
  gap: 8px;
}

.grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.caps {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}

.caps h3 {
  grid-column: 1 / -1;
  margin: 8px 0 0;
  font-size: 15px;
}

button {
  height: 38px;
  padding: 0 14px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface);
  cursor: pointer;
}

button.primary {
  align-self: flex-start;
  border: 0;
  background: var(--lb-accent);
  color: #fff;
  font-weight: 600;
}
</style>
