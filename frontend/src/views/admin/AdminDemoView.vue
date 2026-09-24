<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { Check, Lock, Refresh, Unlock } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus/es/components/message/index'
import {
  getDemoConfig,
  getSiteConfig,
  updateDemoConfig,
  updateSiteConfig,
} from '@/api/admin'
import { confirmAction } from '@/composables/useConfirm'
import { isHandledError } from '@/utils/handledError'
import type { DemoCapabilities, DemoConfig, DemoConfigUpdate, SiteConfig } from '@/types/api'

const loading = ref(true)
const saving = ref(false)
const togglingSite = ref(false)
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

interface CapabilityMeta {
  key: keyof DemoCapabilities
  label: string
  desc: string
}

const capabilityList: CapabilityMeta[] = [
  { key: 'NOTE_EDIT', label: '编辑笔记', desc: '允许沙箱访客编辑已有或新建笔记正文' },
  { key: 'NOTE_DELETE', label: '删除笔记', desc: '允许沙箱访客将笔记移至回收站或恢复' },
  { key: 'FOLDER_MANAGE', label: '文件夹管理', desc: '允许新建、重命名与组织文件夹目录树' },
  { key: 'TAG_MANAGE', label: '标签管理', desc: '允许为笔记添加、关联或解绑标签' },
  { key: 'SHARE', label: '笔记分享', desc: '允许生成公开外部只读预览链接' },
  { key: 'IMAGE_UPLOAD', label: '图片上传', desc: '允许在编辑器中上传本地图片至沙箱' },
  { key: 'AGENT', label: 'AI 助手交互', desc: '允许使用 LightBox AI 对话与知识库搜索' },
  { key: 'AGENT_WRITE', label: 'Agent 写入权限', desc: '允许 AI 工具直接执行创建或修改笔记' },
]

const promptsText = ref('')

onMounted(async () => {
  await reload()
})

async function reload() {
  loading.value = true
  try {
    const [config, siteConfig] = await Promise.all([getDemoConfig(), getSiteConfig()])
    applyConfig(config)
    site.value = siteConfig
  } catch (err) {
    if (!isHandledError(err)) {
      ElMessage.error(err instanceof Error ? err.message : '加载配置失败')
    }
  } finally {
    loading.value = false
  }
}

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
    ElMessage.success('演示沙箱配置已成功保存')
  } catch (err) {
    if (!isHandledError(err)) {
      ElMessage.error(err instanceof Error ? err.message : '保存失败')
    }
  } finally {
    saving.value = false
  }
}

async function toggleRegistration() {
  if (!site.value || togglingSite.value) return
  const nextState = !site.value.registrationEnabled
  const confirmed = await confirmAction({
    title: nextState ? '开启全站新用户注册' : '关闭全站新用户注册',
    message: nextState
      ? '开启后，公开访问者可以通过注册页面创建个人账号。'
      : '关闭后，非沙箱新访客将无法注册新账号，仅现有用户可登录。',
    confirmText: nextState ? '确认开启' : '确认关闭',
    tone: nextState ? 'default' : 'danger',
  })
  if (!confirmed) return

  togglingSite.value = true
  try {
    site.value = await updateSiteConfig(nextState)
    ElMessage.success(site.value.registrationEnabled ? '全站已开启用户注册' : '全站已关闭用户注册')
  } catch (err) {
    if (!isHandledError(err)) {
      ElMessage.error(err instanceof Error ? err.message : '更新站点注册状态失败')
    }
  } finally {
    togglingSite.value = false
  }
}
</script>

<template>
  <div class="admin-page">
    <header class="admin-header">
      <div class="admin-header__content">
        <h1>演示沙箱基础设置与能力</h1>
        <p>配置公开免登录试用沙箱的各项功能权限边界、会话时效、AI 配额及站点注册总开关。</p>
      </div>
      <div class="admin-header__actions">
        <button
          type="button"
          class="admin-btn admin-btn--secondary"
          :disabled="loading || saving"
          @click="reload"
        >
          <el-icon><Refresh /></el-icon>
          <span>刷新配置</span>
        </button>
        <button
          type="button"
          class="admin-btn admin-btn--primary"
          :disabled="loading || saving"
          @click="save"
        >
          <el-icon><Check /></el-icon>
          <span>{{ saving ? '保存中…' : '保存沙箱设置' }}</span>
        </button>
      </div>
    </header>

    <div v-if="loading" class="loading-box">
      <span>正在加载沙箱与站点配置…</span>
    </div>

    <template v-else>
      <!-- Site Registration Card -->
      <section class="admin-card site-card">
        <div class="site-card-content">
          <div class="site-card-meta">
            <h2 class="admin-card-title">全站新用户注册开关</h2>
            <p class="admin-card-desc">
              {{ site?.registrationEnabled ? '当前允许访客自行注册新账号' : '当前禁止新用户注册（仅已有账号可登录）' }}
            </p>
          </div>
          <button
            type="button"
            class="admin-btn"
            :class="site?.registrationEnabled ? 'admin-btn--danger' : 'admin-btn--primary'"
            :disabled="togglingSite"
            @click="toggleRegistration"
          >
            <el-icon><component :is="site?.registrationEnabled ? Lock : Unlock" /></el-icon>
            <span>{{ site?.registrationEnabled ? '关闭新用户注册' : '开启新用户注册' }}</span>
          </button>
        </div>
      </section>

      <!-- Demo Sandbox Config Form -->
      <section class="admin-card">
        <div class="admin-card-head">
          <div>
            <h2 class="admin-card-title">沙箱模式总开关与界面说明</h2>
            <p class="admin-card-desc">访客进入公开演示时展示的欢迎标题、提示公告及默认选中的演示笔记。</p>
          </div>
        </div>

        <div class="admin-form">
          <label class="admin-checkbox-card" :class="{ 'is-active': form.enabled }">
            <input v-model="form.enabled" type="checkbox" />
            <div class="admin-checkbox-card__body">
              <strong>启用公开试用演示沙箱 (Demo Sandbox)</strong>
              <small>开启后，首页或试用入口将为无账号访客自动派发临时隔离沙箱会话。</small>
            </div>
          </label>

          <div class="form-grid-2">
            <div class="admin-form-group">
              <label><span>演示空间标题</span></label>
              <input
                v-model="form.title"
                type="text"
                class="admin-input"
                placeholder="例如: LightBox 快速在线体验"
              />
            </div>
            <div class="admin-form-group">
              <label><span>默认笔记 Key (Default Note Key)</span></label>
              <input
                v-model="form.defaultNoteKey"
                type="text"
                class="admin-input"
                placeholder="例如: welcome 或 product-tour"
              />
            </div>
          </div>

          <div class="admin-form-group">
            <label><span>沙箱顶部公告提示</span></label>
            <textarea
              v-model="form.notice"
              class="admin-textarea"
              rows="2"
              placeholder="例如: 当前为演示模式，您的数据保存在临时沙箱中，定期自动重置。"
            />
          </div>

          <div class="admin-form-group">
            <label><span>AI 引导词推荐 (Suggested Prompts, 每行一条)</span></label>
            <textarea
              v-model="promptsText"
              class="admin-textarea"
              rows="3"
              placeholder="总结当前笔记的核心要点&#10;帮我整理一份产品发布清单&#10;根据知识库回答架构设计原则"
            />
            <span class="admin-hint">将在沙箱 AI 助手打开时作为快捷推荐提问胶囊呈现给访客。</span>
          </div>
        </div>
      </section>

      <!-- Quotas and Session Limits -->
      <section class="admin-card">
        <div class="admin-card-head">
          <div>
            <h2 class="admin-card-title">会话生命周期与配额防刷限制</h2>
            <p class="admin-card-desc">针对演示访客的防刷限制，保护服务器算力与数据库负载。</p>
          </div>
        </div>

        <div class="form-grid-4">
          <div class="admin-form-group">
            <label><span>会话有效期 (分钟)</span></label>
            <input
              v-model.number="form.sessionTtlMinutes"
              type="number"
              min="10"
              max="1440"
              class="admin-input"
            />
            <span class="admin-hint">到期后自动回收</span>
          </div>

          <div class="admin-form-group">
            <label><span>最大并发活跃会话</span></label>
            <input
              v-model.number="form.maxActiveSessions"
              type="number"
              min="1"
              max="1000"
              class="admin-input"
            />
            <span class="admin-hint">超过将拒绝新访客</span>
          </div>

          <div class="admin-form-group">
            <label><span>单会话 AI 配额</span></label>
            <input
              v-model.number="form.sessionAiQuota"
              type="number"
              min="0"
              class="admin-input"
            />
            <span class="admin-hint">单访客最多提问次数</span>
          </div>

          <div class="admin-form-group">
            <label><span>全站演示 AI 每日上限</span></label>
            <input
              v-model.number="form.dailyAiQuota"
              type="number"
              min="0"
              class="admin-input"
            />
            <span class="admin-hint">全站所有访客每日共用</span>
          </div>
        </div>
      </section>

      <!-- Capabilities Permissions Grid -->
      <section class="admin-card">
        <div class="admin-card-head">
          <div>
            <h2 class="admin-card-title">演示沙箱功能能力授权 (Capabilities)</h2>
            <p class="admin-card-desc">精确控制访客在临时沙箱内可以执行的操作，防止未授权利用或上传恶意数据。</p>
          </div>
        </div>

        <div class="capabilities-grid">
          <label
            v-for="item in capabilityList"
            :key="item.key"
            class="admin-checkbox-card"
            :class="{ 'is-active': form.capabilities[item.key] }"
          >
            <input v-model="form.capabilities[item.key]" type="checkbox" />
            <div class="admin-checkbox-card__body">
              <strong>{{ item.label }}</strong>
              <small>{{ item.desc }}</small>
            </div>
          </label>
        </div>

        <div class="admin-divider" />

        <div class="submit-footer">
          <button
            type="button"
            class="admin-btn admin-btn--primary"
            :disabled="saving"
            @click="save"
          >
            <el-icon><Check /></el-icon>
            <span>{{ saving ? '正在保存…' : '保存沙箱设置' }}</span>
          </button>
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

.site-card {
  background: var(--lb-surface);
}

.site-card-content {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.form-grid-2 {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}

.form-grid-4 {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
}

.capabilities-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.submit-footer {
  display: flex;
  justify-content: flex-end;
}

@media (max-width: 768px) {
  .form-grid-2,
  .form-grid-4,
  .capabilities-grid {
    grid-template-columns: 1fr;
  }
}
</style>
