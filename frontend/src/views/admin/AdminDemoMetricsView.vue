<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import {
  Delete,
  DocumentCopy,
  Odometer,
  Refresh,
  User,
  View,
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus/es/components/message/index'
import { getDemoMetrics, revokeAllDemoSessions } from '@/api/admin'
import { confirmAction } from '@/composables/useConfirm'
import { isHandledError } from '@/utils/handledError'
import type { DemoMetrics } from '@/types/api'

const metrics = ref<DemoMetrics | null>(null)
const loading = ref(true)
const busy = ref(false)
const autoRefresh = ref(false)
let refreshTimer: ReturnType<typeof setInterval> | null = null

onMounted(async () => {
  await reload()
})

onBeforeUnmount(() => {
  stopAutoRefresh()
})

function toggleAutoRefresh() {
  autoRefresh.value = !autoRefresh.value
  if (autoRefresh.value) {
    refreshTimer = setInterval(() => {
      void reload(true)
    }, 15000)
    ElMessage.info('已开启 15 秒自动刷新')
  } else {
    stopAutoRefresh()
    ElMessage.info('已关闭自动刷新')
  }
}

function stopAutoRefresh() {
  if (refreshTimer) {
    clearInterval(refreshTimer)
    refreshTimer = null
  }
}

async function reload(silent = false) {
  if (!silent) loading.value = true
  try {
    metrics.value = await getDemoMetrics()
  } catch (err) {
    if (!isHandledError(err)) {
      ElMessage.error(err instanceof Error ? err.message : '加载指标失败')
    }
  } finally {
    if (!silent) loading.value = false
  }
}

async function revokeAll() {
  const confirmed = await confirmAction({
    title: '高危操作：确认吊销全站全部演示会话？',
    message: '该操作将立刻使所有在线访客的沙箱令牌失效并清空活跃缓存，正在进行的编辑或 AI 生成将立即中断。',
    confirmText: '确认全部吊销',
    cancelText: '取消',
    tone: 'danger',
  })
  if (!confirmed) return

  busy.value = true
  try {
    const result = await revokeAllDemoSessions()
    ElMessage.success(`已成功清退并吊销 ${result.revoked} 个访客会话`)
    await reload()
  } catch (err) {
    if (!isHandledError(err)) {
      ElMessage.error(err instanceof Error ? err.message : '吊销会话失败')
    }
  } finally {
    busy.value = false
  }
}

const sessionUsagePct = computed(() => {
  if (!metrics.value || !metrics.value.maxActiveSessions) return 0
  return Math.min(100, Math.round((metrics.value.activeSessions / metrics.value.maxActiveSessions) * 100))
})

const aiUsagePct = computed(() => {
  if (!metrics.value || !metrics.value.dailyAiQuota) return 0
  return Math.min(100, Math.round((metrics.value.dailyAiUsed / metrics.value.dailyAiQuota) * 100))
})
</script>

<template>
  <div class="admin-page">
    <header class="admin-header">
      <div class="admin-header__content">
        <h1>演示沙箱实时运行指标</h1>
        <p>监控在线访客并发规模、沙箱会话分布及全站每日 AI 算力配额消耗。</p>
      </div>
      <div class="admin-header__actions">
        <button
          type="button"
          class="admin-btn"
          :class="autoRefresh ? 'admin-btn--primary' : 'admin-btn--secondary'"
          @click="toggleAutoRefresh"
        >
          <span class="pulse-dot" :class="{ active: autoRefresh }" />
          <span>{{ autoRefresh ? '自动刷新 (15s)' : '开启自动刷新' }}</span>
        </button>

        <button
          type="button"
          class="admin-btn admin-btn--secondary"
          :disabled="loading || busy"
          @click="() => reload(false)"
        >
          <el-icon><Refresh /></el-icon>
          <span>手动刷新</span>
        </button>

        <button
          type="button"
          class="admin-btn admin-btn--danger"
          :disabled="busy || !metrics?.activeSessions"
          @click="revokeAll"
        >
          <el-icon><Delete /></el-icon>
          <span>吊销全部会话</span>
        </button>
      </div>
    </header>

    <div v-if="loading && !metrics" class="loading-box">
      <span>正在拉取最新监控指标…</span>
    </div>

    <template v-else-if="metrics">
      <!-- Overview Grid -->
      <section class="admin-grid-overview">
        <!-- Status -->
        <article class="admin-stat-card">
          <div class="admin-stat-card__head">
            <span class="admin-stat-card__label">沙箱全局状态</span>
            <el-icon class="admin-stat-card__icon"><Odometer /></el-icon>
          </div>
          <div class="admin-stat-card__value">
            <span :class="metrics.enabled ? 'text-green' : 'text-muted'">
              {{ metrics.enabled ? '开启对外演示' : '已关闭' }}
            </span>
          </div>
          <span class="admin-stat-card__desc">受基础设置开关控制</span>
        </article>

        <!-- Current Release -->
        <article class="admin-stat-card">
          <div class="admin-stat-card__head">
            <span class="admin-stat-card__label">线上快照版本 ID</span>
            <el-icon class="admin-stat-card__icon"><DocumentCopy /></el-icon>
          </div>
          <div class="admin-stat-card__value">
            {{ metrics.publishedReleaseId ? `Release #${metrics.publishedReleaseId}` : '未发布' }}
          </div>
          <span class="admin-stat-card__desc">访客默认加载模板</span>
        </article>

        <!-- Public Sessions -->
        <article class="admin-stat-card">
          <div class="admin-stat-card__head">
            <span class="admin-stat-card__label">公开匿名访客会话</span>
            <el-icon class="admin-stat-card__icon"><User /></el-icon>
          </div>
          <div class="admin-stat-card__value">{{ metrics.publicSessions }}</div>
          <span class="admin-stat-card__desc">通过免登录入口进入</span>
        </article>

        <!-- Preview Sessions -->
        <article class="admin-stat-card">
          <div class="admin-stat-card__head">
            <span class="admin-stat-card__label">预览码授权会话</span>
            <el-icon class="admin-stat-card__icon"><View /></el-icon>
          </div>
          <div class="admin-stat-card__value">{{ metrics.previewSessions }}</div>
          <span class="admin-stat-card__desc">使用管理员预览码进入</span>
        </article>
      </section>

      <!-- Quota Usage Detail Cards -->
      <div class="quota-grid">
        <!-- Session Capacity -->
        <section class="admin-card">
          <div class="admin-card-head">
            <div>
              <h2 class="admin-card-title">并发会话负载容量</h2>
              <p class="admin-card-desc">当前活跃沙箱会话占系统最大允许并发数的比例。</p>
            </div>
            <div class="capacity-badge">
              <strong>{{ metrics.activeSessions }}</strong> / {{ metrics.maxActiveSessions }}
            </div>
          </div>

          <div class="admin-progress">
            <div
              class="admin-progress__bar"
              :class="{
                'admin-progress__bar--warning': sessionUsagePct >= 70 && sessionUsagePct < 90,
                'admin-progress__bar--danger': sessionUsagePct >= 90,
              }"
              :style="{ width: `${sessionUsagePct}%` }"
            />
          </div>

          <div class="progress-footer">
            <span>当前使用率: <strong>{{ sessionUsagePct }}%</strong></span>
            <span v-if="sessionUsagePct >= 90" class="text-danger">负载接近上限，新访客可能被限流</span>
            <span v-else class="text-muted">容量运行平稳</span>
          </div>
        </section>

        <!-- Daily AI Quota -->
        <section class="admin-card">
          <div class="admin-card-head">
            <div>
              <h2 class="admin-card-title">演示环境每日 AI 算力用量</h2>
              <p class="admin-card-desc">全站演示用户发起的 AI 问答及 Agent 思考调用汇总。</p>
            </div>
            <div class="capacity-badge">
              <strong>{{ metrics.dailyAiUsed }}</strong> / {{ metrics.dailyAiQuota }}
            </div>
          </div>

          <div class="admin-progress">
            <div
              class="admin-progress__bar"
              :class="{
                'admin-progress__bar--warning': aiUsagePct >= 70 && aiUsagePct < 90,
                'admin-progress__bar--danger': aiUsagePct >= 90,
              }"
              :style="{ width: `${aiUsagePct}%` }"
            />
          </div>

          <div class="progress-footer">
            <span>今日已用: <strong>{{ aiUsagePct }}%</strong></span>
            <span v-if="aiUsagePct >= 90" class="text-danger">全站今日免费额度即将耗尽</span>
            <span v-else class="text-muted">每日 00:00 自动重置</span>
          </div>
        </section>
      </div>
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

.text-danger {
  color: var(--lb-danger, #ef4444);
  font-weight: 500;
}

.text-muted {
  color: var(--lb-text-muted);
}

.pulse-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--lb-text-muted);
  display: inline-block;
}

.pulse-dot.active {
  background: #10b981;
  box-shadow: 0 0 0 3px rgba(16, 185, 129, 0.25);
}

.quota-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}

.capacity-badge {
  font-size: 15px;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  color: var(--lb-text-muted);
}

.capacity-badge strong {
  font-size: 18px;
  color: var(--lb-text-strong);
}

.progress-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 10px;
  font-size: 12.5px;
}

@media (max-width: 768px) {
  .quota-grid {
    grid-template-columns: 1fr;
  }
}
</style>
