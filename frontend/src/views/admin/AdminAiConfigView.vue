<script setup lang="ts">
import VectorIndexMaintenance from '@/components/VectorIndexMaintenance.vue'
import { computed, onMounted, reactive, ref } from 'vue'
import {
  Check,
  Close,
  Cpu,
  Hide,
  Lightning,
  Refresh,
  Search,
  Timer,
  View,
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus/es/components/message/index'
import { getAiConfig, testAiConfig, updateAiConfig } from '@/api/admin'
import { isHandledError } from '@/utils/handledError'
import type {
  AdminAiConfig,
  AdminAiConfigTestResponse,
  AdminAiConfigUpdate,
} from '@/types/api'

const loading = ref(true)
const saving = ref(false)
const testingChat = ref(false)
const testingEmbedding = ref(false)
const showApiKey = ref(false)
const showEmbeddingApiKey = ref(false)
const useCustomEmbeddingEndpoint = ref(false)

const currentConfig = ref<AdminAiConfig | null>(null)
const chatTestResult = ref<AdminAiConfigTestResponse | null>(null)
const embeddingTestResult = ref<AdminAiConfigTestResponse | null>(null)

const form = reactive<AdminAiConfigUpdate>({
  baseUrl: 'https://api.openai.com/v1',
  apiKey: '',
  model: 'gpt-4o-mini',
  embeddingModel: 'text-embedding-3-small',
  embeddingBaseUrl: '',
  embeddingApiKey: '',
  vectorSearchEnabled: true,
  enabled: true,
  dailyFreeQuota: 50,
})

const hasApiKeyConfigured = computed(() => {
  return !!currentConfig.value?.hasApiKey || !!currentConfig.value?.apiKey
})

const maskedApiKey = computed(() => {
  return currentConfig.value?.apiKeyMasked || currentConfig.value?.apiKey || '未配置'
})

const hasEmbeddingApiKeyConfigured = computed(() => {
  return !!currentConfig.value?.hasEmbeddingApiKey || !!currentConfig.value?.embeddingApiKey
})

const maskedEmbeddingApiKey = computed(() => {
  return currentConfig.value?.embeddingApiKey || '未配置'
})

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
    form.embeddingModel = config.embeddingModel || 'text-embedding-3-small'
    form.embeddingBaseUrl = config.embeddingBaseUrl || ''
    form.embeddingApiKey = ''
    useCustomEmbeddingEndpoint.value = !!config.embeddingBaseUrl || !!config.hasEmbeddingApiKey
    form.vectorSearchEnabled = config.vectorSearchEnabled !== false
    form.enabled = config.enabled !== false
    form.dailyFreeQuota = config.dailyFreeQuota ?? 50
    form.apiKey = ''
  } catch (err) {
    if (!isHandledError(err)) {
      ElMessage.error(err instanceof Error ? err.message : '加载 AI 配置失败')
    }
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
    ElMessage.warning('请输入对话模型名称')
    return
  }

  saving.value = true
  try {
    const payload: AdminAiConfigUpdate = {
      baseUrl: form.baseUrl.trim(),
      apiKey: form.apiKey?.trim() ? form.apiKey.trim() : undefined,
      model: form.model.trim(),
      embeddingModel: form.embeddingModel?.trim() ? form.embeddingModel.trim() : 'text-embedding-3-small',
      embeddingBaseUrl: useCustomEmbeddingEndpoint.value && form.embeddingBaseUrl?.trim() ? form.embeddingBaseUrl.trim() : '',
      embeddingApiKey: useCustomEmbeddingEndpoint.value && form.embeddingApiKey?.trim() ? form.embeddingApiKey.trim() : undefined,
      vectorSearchEnabled: form.vectorSearchEnabled,
      enabled: form.enabled,
      dailyFreeQuota: Math.max(0, Number(form.dailyFreeQuota) || 0),
    }
    const updated = await updateAiConfig(payload)
    currentConfig.value = updated
    form.apiKey = ''
    form.embeddingApiKey = ''
    ElMessage.success('AI 与向量检索配置已保存并即时生效')
  } catch (err) {
    if (!isHandledError(err)) {
      ElMessage.error(err instanceof Error ? err.message : '保存配置失败')
    }
  } finally {
    saving.value = false
  }
}

async function handleTestChat() {
  if (!form.baseUrl.trim()) {
    ElMessage.warning('请先输入 Base URL 再进行测试')
    return
  }

  testingChat.value = true
  chatTestResult.value = null
  try {
    const res = await testAiConfig({
      baseUrl: form.baseUrl.trim(),
      apiKey: form.apiKey?.trim() ? form.apiKey.trim() : undefined,
      model: form.model.trim() || undefined,
      testType: 'chat',
    })
    chatTestResult.value = res
    if (res.success) {
      ElMessage.success(`对话模型测试成功 (耗时 ${res.latencyMs}ms)`)
    } else {
      ElMessage.error(`对话模型测试失败: ${res.message}`)
    }
  } catch (err) {
    if (!isHandledError(err)) {
      const msg = err instanceof Error ? err.message : '测试请求异常'
      chatTestResult.value = {
        success: false,
        model: form.model.trim(),
        message: msg,
        latencyMs: 0,
      }
      ElMessage.error(msg)
    }
  } finally {
    testingChat.value = false
  }
}

async function handleTestEmbedding() {
  const effectiveBaseUrl = (useCustomEmbeddingEndpoint.value && form.embeddingBaseUrl?.trim())
    ? form.embeddingBaseUrl.trim()
    : form.baseUrl.trim()

  if (!effectiveBaseUrl) {
    ElMessage.warning('请先输入 Base URL 再进行测试')
    return
  }
  if (!form.embeddingModel?.trim()) {
    ElMessage.warning('请先输入 Embedding 模型名称再进行测试')
    return
  }

  testingEmbedding.value = true
  embeddingTestResult.value = null
  try {
    const res = await testAiConfig({
      baseUrl: form.baseUrl.trim(),
      apiKey: form.apiKey?.trim() ? form.apiKey.trim() : undefined,
      embeddingModel: form.embeddingModel.trim(),
      embeddingBaseUrl: useCustomEmbeddingEndpoint.value && form.embeddingBaseUrl?.trim() ? form.embeddingBaseUrl.trim() : undefined,
      embeddingApiKey: useCustomEmbeddingEndpoint.value && form.embeddingApiKey?.trim() ? form.embeddingApiKey.trim() : undefined,
      testType: 'embedding',
    })
    embeddingTestResult.value = res
    if (res.success) {
      const dimInfo = res.dimension ? `，向量维度: ${res.dimension}` : ''
      ElMessage.success(`Embedding 接口测试成功 (耗时 ${res.latencyMs}ms${dimInfo})`)
    } else {
      ElMessage.error(`Embedding 测试失败: ${res.message}`)
    }
  } catch (err) {
    if (!isHandledError(err)) {
      const msg = err instanceof Error ? err.message : '测试请求异常'
      embeddingTestResult.value = {
        success: false,
        model: form.embeddingModel?.trim() || null,
        message: msg,
        latencyMs: 0,
      }
      ElMessage.error(msg)
    }
  } finally {
    testingEmbedding.value = false
  }
}
</script>

<template>
  <div class="admin-page">
    <header class="admin-header">
      <div class="admin-header__content">
        <h1>AI 模型与向量检索配置</h1>
        <p>管理全站公共大模型接入、Embedding 向量服务、RRF 混合召回与用户每日配额。</p>
      </div>
      <div class="admin-header__actions">
        <button
          type="button"
          class="admin-btn admin-btn--secondary"
          :disabled="loading || saving"
          @click="loadConfig"
        >
          <el-icon><Refresh /></el-icon>
          <span>重新加载</span>
        </button>
        <button
          type="button"
          class="admin-btn admin-btn--primary"
          :disabled="loading || saving"
          @click="handleSave"
        >
          <el-icon><Check /></el-icon>
          <span>{{ saving ? '保存中…' : '保存全部配置' }}</span>
        </button>
      </div>
    </header>

    <div v-if="loading" class="loading-box">
      <span>正在获取系统 AI 配置…</span>
    </div>

    <template v-else>
      <!-- Stat Cards Overview -->
      <section class="admin-grid-overview">
        <article class="admin-stat-card">
          <div class="admin-stat-card__head">
            <span class="admin-stat-card__label">全站 AI 开关</span>
            <el-icon class="admin-stat-card__icon"><Lightning /></el-icon>
          </div>
          <div class="admin-stat-card__value">
            <span :class="currentConfig?.enabled ? 'text-green' : 'text-muted'">
              {{ currentConfig?.enabled ? '已启用' : '已停用' }}
            </span>
          </div>
          <span class="admin-stat-card__desc">控制用户侧 AI 助手与智能标签</span>
        </article>

        <article class="admin-stat-card">
          <div class="admin-stat-card__head">
            <span class="admin-stat-card__label">对话大模型</span>
            <el-icon class="admin-stat-card__icon"><Cpu /></el-icon>
          </div>
          <div class="admin-stat-card__value">
            <span class="stat-text-truncate" :title="currentConfig?.model || ''">
              {{ currentConfig?.model || '—' }}
            </span>
          </div>
          <span class="admin-stat-card__desc">负责智能问答与 Agent 推理生成</span>
        </article>

        <article class="admin-stat-card">
          <div class="admin-stat-card__head">
            <span class="admin-stat-card__label">向量语义检索 (RAG)</span>
            <el-icon class="admin-stat-card__icon"><Search /></el-icon>
          </div>
          <div class="admin-stat-card__value">
            <span :class="currentConfig?.vectorSearchEnabled ? 'text-green' : 'text-amber'">
              {{ currentConfig?.vectorSearchEnabled ? '已开启 (RRF)' : '纯词法 (停用)' }}
            </span>
          </div>
          <span class="admin-stat-card__desc">{{ currentConfig?.embeddingModel || 'text-embedding-3-small' }}</span>
        </article>

        <article class="admin-stat-card">
          <div class="admin-stat-card__head">
            <span class="admin-stat-card__label">用户每日免费配额</span>
            <el-icon class="admin-stat-card__icon"><Timer /></el-icon>
          </div>
          <div class="admin-stat-card__value">
            {{ currentConfig?.dailyFreeQuota === 0 ? '无限制' : `${currentConfig?.dailyFreeQuota} 次/天` }}
          </div>
          <span class="admin-stat-card__desc">每日 00:00 自动重置</span>
        </article>
      </section>

      <!-- Section 1: Chat LLM Configuration -->
      <section class="admin-card">
        <div class="admin-card-head">
          <div>
            <h2 class="admin-card-title">1. LLM 对话模型连接设置</h2>
            <p class="admin-card-desc">配置 OpenAI 兼容标准格式的 API 根地址、API 鉴权密钥及对话生成模型。</p>
          </div>
        </div>

        <div class="admin-form">
          <div class="admin-form-group">
            <label>
              <span>API 服务根地址 (Base URL)<em class="admin-required">*</em></span>
            </label>
            <input
              v-model="form.baseUrl"
              type="text"
              class="admin-input"
              placeholder="https://api.openai.com/v1"
            />
            <span class="admin-hint">
              OpenAI 兼容接口基地址，包含版本号路径（例如 <code>/v1</code>）。
            </span>
          </div>

          <div class="admin-form-group">
            <label>
              <span>API 访问密钥 (API Key)</span>
              <span v-if="hasApiKeyConfigured" class="admin-badge admin-badge--neutral">
                已存储: {{ maskedApiKey }}
              </span>
            </label>
            <div class="input-with-action">
              <input
                v-model="form.apiKey"
                :type="showApiKey ? 'text' : 'password'"
                class="admin-input"
                :placeholder="hasApiKeyConfigured ? '留空表示保持当前存储的密钥不变' : '请输入 API 密钥 (例如 sk-...)'"
                autocomplete="off"
              />
              <button
                type="button"
                class="admin-btn admin-btn--secondary"
                @click="showApiKey = !showApiKey"
              >
                {{ showApiKey ? '隐藏' : '显示' }}
              </button>
            </div>
            <span class="admin-hint">API Key 加密存储于服务端，前端脱敏显示，留空不会清除已有密钥。</span>
          </div>

          <div class="admin-form-group">
            <label>
              <span>对话模型名称 (Chat Model)<em class="admin-required">*</em></span>
            </label>
            <input
              v-model="form.model"
              type="text"
              class="admin-input"
              placeholder="gpt-4o-mini 或 deepseek-chat"
            />
            <span class="admin-hint">用于用户问答、Agent 思考推理及正文生成的模型名称。</span>
          </div>

          <!-- Chat Test Banner -->
          <div
            v-if="chatTestResult"
            class="test-result-box"
            :class="{ 'is-success': chatTestResult.success, 'is-failure': !chatTestResult.success }"
          >
            <div class="test-result-header">
              <span class="test-title">
                <el-icon><component :is="chatTestResult.success ? Check : Close" /></el-icon>
                {{ chatTestResult.success ? '对话连接测试成功' : '对话连接测试失败' }}
              </span>
              <span v-if="chatTestResult.latencyMs != null" class="test-latency">
                {{ chatTestResult.latencyMs }} ms
              </span>
            </div>
            <p class="test-msg">{{ chatTestResult.message }}</p>
          </div>

          <div class="form-row-actions">
            <button
              type="button"
              class="admin-btn admin-btn--secondary"
              :disabled="testingChat"
              @click="handleTestChat"
            >
              <el-icon><Lightning /></el-icon>
              <span>{{ testingChat ? '正在测试对话连接…' : '测试对话模型连接' }}</span>
            </button>
          </div>
        </div>
      </section>

      <VectorIndexMaintenance />

      <!-- Section 2: Embedding & Vector Search (RAG) -->
      <section class="admin-card">
        <div class="admin-card-head">
          <div>
            <h2 class="admin-card-title">2. Embedding 向量模型与 RAG 检索配置</h2>
            <p class="admin-card-desc">配置用于知识库切片嵌入的向量模型与多路召回（RRF）开关。</p>
          </div>
        </div>

        <div class="admin-form">
          <label class="admin-checkbox-card" :class="{ 'is-active': form.vectorSearchEnabled }">
            <input v-model="form.vectorSearchEnabled" type="checkbox" />
            <div class="admin-checkbox-card__body">
              <strong>启用 Redis 向量检索与 RRF 混合多路召回 (Reciprocal Rank Fusion)</strong>
              <small>
                启用后，问答检索将同时执行 MySQL 全文分词与 Redis Cosine 向量语义匹配，并通过 RRF (k=60) 融合排序。
                如遇网络超时或向量端点异常，系统将自动优雅降级为 MySQL 全文词法检索。
              </small>
            </div>
          </label>

          <div class="admin-form-group">
            <label>
              <span>Embedding 嵌入模型名称<em class="admin-required">*</em></span>
            </label>
            <input
              v-model="form.embeddingModel"
              type="text"
              class="admin-input"
              placeholder="例如: text-embedding-3-small 或 BAAI/bge-m3"
            />
            <span class="admin-hint">
              提供 <code>/embeddings</code> 端点的标准模型名称，系统将调用该模型生成向量并存入 Redis。
            </span>
          </div>

          <!-- Independent Custom Embedding Endpoint Toggle -->
          <label class="admin-checkbox-card admin-checkbox-card--nested" :class="{ 'is-active': useCustomEmbeddingEndpoint }">
            <input v-model="useCustomEmbeddingEndpoint" type="checkbox" />
            <div class="admin-checkbox-card__body">
              <strong>使用独立的 Embedding 端点与 API Key (按需配置)</strong>
              <small>
                主对话服务（如 DeepSeek 官方 API）不提供向量接口时，开启此项可将 Embedding 请求路由到独立的提供商（如硅基流动 SiliconFlow、通义千问 DashScope 或本地 Ollama）。未勾选时默认继承上方的通用 Base URL 与 API Key。
              </small>
            </div>
          </label>

          <template v-if="useCustomEmbeddingEndpoint">
            <div class="admin-form-group">
              <label>
                <span>独立 Embedding Base URL</span>
              </label>
              <input
                v-model="form.embeddingBaseUrl"
                type="text"
                class="admin-input"
                placeholder="例如: https://api.siliconflow.cn/v1 或 http://localhost:11434/v1 (留空则继承主地址)"
              />
              <span class="admin-hint">
                向量服务提供商的基础 API 地址，留空则默认回退使用主 Base URL。
              </span>
            </div>

            <div class="admin-form-group">
              <label>
                <span>独立 Embedding API Key</span>
              </label>
              <div class="input-with-action">
                <input
                  v-model="form.embeddingApiKey"
                  :type="showEmbeddingApiKey ? 'text' : 'password'"
                  class="admin-input"
                  :placeholder="hasEmbeddingApiKeyConfigured ? `已配置独立密钥 (${maskedEmbeddingApiKey})，留空保持不变` : '请输入独立向量提供商的 API Key (本地 Ollama 可不填)'"
                  autocomplete="new-password"
                />
                <button
                  type="button"
                  class="admin-btn admin-btn--ghost"
                  @click="showEmbeddingApiKey = !showEmbeddingApiKey"
                  :title="showEmbeddingApiKey ? '隐藏独立 Key' : '显示独立 Key'"
                >
                  <el-icon><component :is="showEmbeddingApiKey ? Hide : View" /></el-icon>
                </button>
              </div>
              <span class="admin-hint">
                独立向量服务专属的身份凭据。若留空且未输入新密钥，系统将自动继承使用主 API Key。
              </span>
            </div>
          </template>

          <!-- Embedding Test Banner -->
          <div
            v-if="embeddingTestResult"
            class="test-result-box"
            :class="{ 'is-success': embeddingTestResult.success, 'is-failure': !embeddingTestResult.success }"
          >
            <div class="test-result-header">
              <span class="test-title">
                <el-icon><component :is="embeddingTestResult.success ? Check : Close" /></el-icon>
                {{ embeddingTestResult.success ? 'Embedding 向量测试通过' : 'Embedding 向量测试失败' }}
              </span>
              <div class="test-tags">
                <span v-if="embeddingTestResult.dimension" class="test-dim-tag">
                  {{ embeddingTestResult.dimension }} 维向量
                </span>
                <span v-if="embeddingTestResult.latencyMs != null" class="test-latency">
                  {{ embeddingTestResult.latencyMs }} ms
                </span>
              </div>
            </div>
            <p class="test-msg">{{ embeddingTestResult.message }}</p>
          </div>

          <div class="form-row-actions">
            <button
              type="button"
              class="admin-btn admin-btn--secondary"
              :disabled="testingEmbedding"
              @click="handleTestEmbedding"
            >
              <el-icon><Search /></el-icon>
              <span>{{ testingEmbedding ? '正在测试 Embedding…' : '测试 Embedding 端点连通性' }}</span>
            </button>
          </div>
        </div>
      </section>

      <!-- Section 3: Global Quota & Access Control -->
      <section class="admin-card">
        <div class="admin-card-head">
          <div>
            <h2 class="admin-card-title">3. 全站配额与访问控制</h2>
            <p class="admin-card-desc">控制 AI 服务的全局可用性与单个注册用户的每日免费调用额度。</p>
          </div>
        </div>

        <div class="admin-form">
          <label class="admin-checkbox-card" :class="{ 'is-active': form.enabled }">
            <input v-model="form.enabled" type="checkbox" />
            <div class="admin-checkbox-card__body">
              <strong>启用全站 AI 服务总开关</strong>
              <small>关闭后，用户工作区 AI 助手、搜索问答及智能打标将暂停可用，并提示管理员已维护。</small>
            </div>
          </label>

          <div class="admin-form-group">
            <label>
              <span>单个用户每日免费调用配额 (次 / 天)</span>
            </label>
            <input
              v-model.number="form.dailyFreeQuota"
              type="number"
              min="0"
              step="1"
              class="admin-input"
              placeholder="0 表示不限制"
            />
            <span class="admin-hint">
              设置为 <code>0</code> 表示无限制。设置为具体正整数（如 <code>50</code>）时，每个注册用户每日最多可发起该次数的 AI 请求，每日零点自动刷新。
            </span>
          </div>

          <div class="admin-divider" />

          <div class="submit-footer">
            <button
              type="button"
              class="admin-btn admin-btn--primary"
              :disabled="saving"
              @click="handleSave"
            >
              <el-icon><Check /></el-icon>
              <span>{{ saving ? '正在保存全部配置…' : '保存全部配置' }}</span>
            </button>
          </div>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.loading-box {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 48px;
  color: var(--lb-text-muted);
}

.text-green {
  color: var(--lb-green-text, #2e7d4f);
}

.text-amber {
  color: #b45309;
}

.text-muted {
  color: var(--lb-text-muted);
}

.stat-text-truncate {
  display: block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.admin-checkbox-card--nested {
  margin-top: 14px;
  margin-bottom: 14px;
  background: var(--lb-surface-subtle, #fcfcfd);
  border-left: 3px solid var(--lb-primary, #0f766e);
}

.admin-btn--ghost {
  background: transparent;
  border: 1px solid var(--lb-border, #eaecf0);
  color: var(--lb-text-secondary, #475467);
  padding: 0 10px;
}

.admin-btn--ghost:hover {
  background: var(--lb-surface-hover, #f8f9fa);
}

.input-with-action {
  display: flex;
  gap: 8px;
}

.input-with-action .admin-input {
  flex: 1;
}

.test-result-box {
  padding: 12px 16px;
  border-radius: var(--lb-radius-md);
  border: 1px solid transparent;
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;
}

.test-result-box.is-success {
  background: var(--lb-green-bg, #eaf7ef);
  border-color: rgba(46, 125, 79, 0.25);
  color: var(--lb-green-text, #2e7d4f);
}

.test-result-box.is-failure {
  background: var(--lb-danger-soft, #fff0ed);
  border-color: rgba(180, 35, 24, 0.25);
  color: var(--lb-danger, #b42318);
}

.test-result-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-weight: 600;
}

.test-title {
  display: flex;
  align-items: center;
  gap: 6px;
}

.test-tags {
  display: flex;
  align-items: center;
  gap: 6px;
}

.test-dim-tag,
.test-latency {
  font-size: 11.5px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  background: rgba(0, 0, 0, 0.06);
  padding: 2px 6px;
  border-radius: var(--lb-radius-sm);
}

.test-msg {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.45;
  word-break: break-all;
}

.form-row-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.submit-footer {
  display: flex;
  justify-content: flex-end;
}
</style>
