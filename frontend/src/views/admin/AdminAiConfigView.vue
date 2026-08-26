<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index'
import { getAiConfig, testAiConfig, updateAiConfig } from '@/api/admin'
import type { AdminAiConfig, AdminAiConfigTestResponse, AdminAiConfigUpdate } from '@/types/api'

const loading = ref(true)
const saving = ref(false)
const testing = ref(false)
const showApiKey = ref(false)
const currentConfig = ref<AdminAiConfig | null>(null)
const testResult = ref<AdminAiConfigTestResponse | null>(null)

const form = reactive<AdminAiConfigUpdate>({
  baseUrl: 'https://api.openai.com/v1',
  apiKey: '',
  model: 'gpt-4o-mini',
  enabled: true,
  dailyFreeQuota: 0,
})

const hasApiKeyConfigured = computed(() => !!currentConfig.value?.hasApiKey)
const maskedApiKey = computed(() => currentConfig.value?.apiKeyMasked || '未配置')

onMounted(async () => {
  await loadConfig()
})

async function loadConfig() {
  loading.value = true
  try {
    const config = await getAiConfig()
    currentConfig.value = config
    form.baseUrl = config.baseUrl || 'https://api.openai.com/v1'
    form.model = config.model || 'gpt-4o-mini'
    form.enabled = config.enabled
    form.dailyFreeQuota = config.dailyFreeQuota ?? 0
    form.apiKey = ''
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '加载 AI 配置失败')
  } finally {
    loading.value = false
  }
}

async function handleSave() {
  if (!form.baseUrl.trim()) {
    ElMessage.warning('请输入 AI 服务的 Base URL')
    return
  }
  if (!form.model.trim()) {
    ElMessage.warning('请输入模型名称')
    return
  }

  saving.value = true
  try {
    const payload: AdminAiConfigUpdate = {
      baseUrl: form.baseUrl.trim(),
      apiKey: form.apiKey ? form.apiKey.trim() : undefined,
      model: form.model.trim(),
      enabled: form.enabled,
      dailyFreeQuota: Number(form.dailyFreeQuota) || 0,
    }
    const updated = await updateAiConfig(payload)
    currentConfig.value = updated
    form.apiKey = ''
    ElMessage.success('AI 配置已成功保存')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '保存配置失败')
  } finally {
    saving.value = false
  }
}

async function handleTestConnection() {
  if (!form.baseUrl.trim()) {
    ElMessage.warning('请先输入 Base URL 再进行测试')
    return
  }

  testing.value = true
  testResult.value = null
  try {
    const res = await testAiConfig({
      baseUrl: form.baseUrl.trim(),
      apiKey: form.apiKey ? form.apiKey.trim() : undefined,
      model: form.model.trim() || undefined,
    })
    testResult.value = res
    if (res.success) {
      ElMessage.success(`连接测试成功 (耗时 ${res.latencyMs}ms)`)
    } else {
      ElMessage.error(`连接测试失败: ${res.message}`)
    }
  } catch (err) {
    const msg = err instanceof Error ? err.message : '测试请求异常'
    testResult.value = {
      success: false,
      model: form.model.trim(),
      message: msg,
      latencyMs: 0,
    }
    ElMessage.error(msg)
  } finally {
    testing.value = false
  }
}
</script>

<template>
  <div class="page">
    <header>
      <h1>AI 模型配置</h1>
      <p>管理全站公共 AI 供应商连接、模型与用户每日免费调用额度。</p>
    </header>

    <div v-if="loading" class="state">加载中…</div>
    <template v-else>
      <section class="grid-overview">
        <article class="overview-card">
          <span class="card-label">全站 AI 功能</span>
          <strong :class="{ 'text-active': currentConfig?.enabled, 'text-muted': !currentConfig?.enabled }">
            {{ currentConfig?.enabled ? '已启用' : '已禁用' }}
          </strong>
        </article>
        <article class="overview-card">
          <span class="card-label">当前模型</span>
          <strong>{{ currentConfig?.model || '—' }}</strong>
        </article>
        <article class="overview-card">
          <span class="card-label">API 密钥状态</span>
          <strong class="key-status">{{ hasApiKeyConfigured ? '已配置 (' + maskedApiKey + ')' : '未配置' }}</strong>
        </article>
        <article class="overview-card">
          <span class="card-label">每日免费额度</span>
          <strong>{{ currentConfig?.dailyFreeQuota === 0 ? '无限制' : `${currentConfig?.dailyFreeQuota} 次 / 天` }}</strong>
        </article>
      </section>

      <section class="card form-section">
        <div class="section-title">
          <h2>基础连接设置</h2>
          <p>配置 OpenAI 兼容格式的 API 接口地址与身份验证密钥。</p>
        </div>

        <label>
          <span>服务地址 (Base URL) <em class="required">*</em></span>
          <input
            v-model="form.baseUrl"
            type="text"
            placeholder="例如: https://api.openai.com/v1 或 https://api.deepseek.com/v1"
          />
          <small class="hint">OpenAI 标准兼容接口根地址，包含版本路径（如 /v1）。</small>
        </label>

        <label>
          <span>模型名称 (Model) <em class="required">*</em></span>
          <input
            v-model="form.model"
            type="text"
            placeholder="例如: gpt-4o-mini, deepseek-chat, qwen-plus"
          />
          <small class="hint">全站 AI Agent、问答与智能总结所调用的模型名称。</small>
        </label>

        <label>
          <div class="key-header">
            <span>API 密钥 (API Key)</span>
            <span v-if="hasApiKeyConfigured" class="badge">已存储密钥: {{ maskedApiKey }}</span>
          </div>
          <div class="input-with-action">
            <input
              v-model="form.apiKey"
              :type="showApiKey ? 'text' : 'password'"
              :placeholder="hasApiKeyConfigured ? '留空则保持现有密钥不变' : '请输入 API Key (例如 sk-...)'"
              autocomplete="off"
            />
            <button
              type="button"
              class="action-btn"
              @click="showApiKey = !showApiKey"
            >
              {{ showApiKey ? '隐藏' : '显示' }}
            </button>
          </div>
          <small class="hint">API Key 安全保存在服务端数据库中，前端仅脱敏展示。</small>
        </label>

        <div class="divider"></div>

        <div class="section-title">
          <h2>全站配额与访问控制</h2>
          <p>控制 AI 服务的全站可用性与单个用户的每日免费请求次数。</p>
        </div>

        <label class="check-label">
          <input v-model="form.enabled" type="checkbox" />
          <div class="check-info">
            <strong>启用全站 AI 服务</strong>
            <small>开启后，全站用户可使用 AI 助手、智能问答及自动标签功能。</small>
          </div>
        </label>

        <label>
          <span>用户每日免费额度 (次 / 天)</span>
          <input
            v-model.number="form.dailyFreeQuota"
            type="number"
            min="0"
            step="1"
            placeholder="0 表示不限制"
          />
          <small class="hint">
            设置为 <code>0</code> 表示无限制。设置为具体正整数（如 <code>50</code>）时，每个普通用户每日最多可发起该次数的 AI 请求，每日零点自动刷新。
          </small>
        </label>

        <div v-if="testResult" class="test-banner" :class="{ success: testResult.success, failure: !testResult.success }">
          <div class="test-header">
            <strong>{{ testResult.success ? '连接测试通过' : '连接测试失败' }}</strong>
            <span v-if="testResult.latencyMs > 0" class="latency">{{ testResult.latencyMs }} ms</span>
          </div>
          <div class="test-body">{{ testResult.message }}</div>
        </div>

        <div class="form-actions">
          <button
            type="button"
            class="primary"
            :disabled="saving || testing"
            @click="handleSave"
          >
            {{ saving ? '保存中…' : '保存配置' }}
          </button>
          <button
            type="button"
            class="secondary"
            :disabled="saving || testing"
            @click="handleTestConnection"
          >
            {{ testing ? '正在测试连接…' : '测试连接' }}
          </button>
        </div>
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
  color: var(--lb-text-strong);
}

header p,
.state {
  color: var(--lb-text-muted);
}

.grid-overview {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  margin-top: 20px;
}

.overview-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 16px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
}

.card-label {
  font-size: 13px;
  color: var(--lb-text-muted);
}

.overview-card strong {
  font-size: 18px;
  color: var(--lb-text-strong);
  word-break: break-all;
}

.key-status {
  font-size: 14px !important;
}

.text-active {
  color: var(--lb-green-text, #2e7d4f) !important;
}

.text-muted {
  color: var(--lb-text-muted) !important;
}

.card {
  margin-top: 20px;
  padding: 24px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-lg);
  background: var(--lb-surface);
}

.section-title {
  margin-bottom: 6px;
}

.section-title h2 {
  margin: 0 0 4px;
  font-size: 17px;
  color: var(--lb-text-strong);
}

.section-title p {
  margin: 0;
  font-size: 13px;
  color: var(--lb-text-muted);
}

.form-section {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.divider {
  height: 1px;
  background: var(--lb-border);
  margin: 8px 0;
}

label {
  display: flex;
  flex-direction: column;
  gap: 6px;
  color: var(--lb-text);
}

label span {
  font-size: 13px;
  font-weight: 500;
  color: var(--lb-text-strong);
}

.required {
  color: var(--lb-danger);
  font-style: normal;
}

.hint {
  font-size: 12px;
  color: var(--lb-text-muted);
  line-height: 1.4;
}

.hint code {
  padding: 2px 4px;
  border-radius: 4px;
  background: var(--lb-surface-hover);
  font-family: monospace;
}

.key-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.badge {
  font-size: 12px;
  font-weight: normal;
  color: var(--lb-text-muted);
  background: var(--lb-surface-hover);
  padding: 2px 8px;
  border-radius: var(--lb-radius-sm);
  font-family: monospace;
}

.input-with-action {
  display: flex;
  gap: 8px;
}

.input-with-action input {
  flex: 1;
}

.action-btn {
  height: 38px;
  padding: 0 14px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface);
  color: var(--lb-text);
  cursor: pointer;
  white-space: nowrap;
}

.action-btn:hover {
  background: var(--lb-surface-hover);
}

input[type='text'],
input[type='password'],
input[type='number'] {
  height: 38px;
  padding: 0 12px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface-subtle);
  color: var(--lb-text);
}

input:focus {
  border-color: var(--lb-accent);
}

.check-label {
  flex-direction: row;
  align-items: flex-start;
  gap: 10px;
  padding: 12px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface-subtle);
  cursor: pointer;
}

.check-label input[type='checkbox'] {
  margin-top: 3px;
  width: 16px;
  height: 16px;
  cursor: pointer;
}

.check-info {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.check-info strong {
  font-size: 14px;
  color: var(--lb-text-strong);
}

.check-info small {
  font-size: 12px;
  color: var(--lb-text-muted);
}

.test-banner {
  padding: 14px 16px;
  border-radius: var(--lb-radius-md);
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.test-banner.success {
  background: var(--lb-green-bg, #eaf7ef);
  border: 1px solid rgba(46, 125, 79, 0.2);
  color: var(--lb-green-text, #2e7d4f);
}

.test-banner.failure {
  background: var(--lb-danger-soft, #fff0ed);
  border: 1px solid rgba(180, 35, 24, 0.2);
  color: var(--lb-danger, #b42318);
}

.test-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 14px;
}

.latency {
  font-size: 12px;
  font-family: monospace;
  background: rgba(0, 0, 0, 0.05);
  padding: 2px 6px;
  border-radius: 4px;
}

.test-body {
  font-size: 13px;
  line-height: 1.4;
  word-break: break-all;
}

.form-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 8px;
}

button {
  height: 38px;
  padding: 0 16px;
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-md);
  background: var(--lb-surface);
  cursor: pointer;
  font-size: 14px;
  font-weight: 500;
}

button.primary {
  border: 0;
  background: var(--lb-accent);
  color: #fff;
}

button.primary:hover:not(:disabled) {
  background: var(--lb-accent-strong);
}

button.secondary:hover:not(:disabled) {
  background: var(--lb-surface-hover);
}

button:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

@media (max-width: 900px) {
  .grid-overview {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 600px) {
  .grid-overview {
    grid-template-columns: 1fr;
  }
}
</style>
