<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  Check,
  CopyDocument,
  EditPen,
  Key,
  Promotion,
  Refresh,
  RefreshRight,
} from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus/es/components/message/index'
import {
  createPreviewCode,
  createTemplateSession,
  listDemoReleases,
  publishDemoRelease,
  rollbackDemoRelease,
} from '@/api/admin'
import { confirmAction } from '@/composables/useConfirm'
import { useRuntimeContextStore } from '@/stores/runtimeContext'
import { copyText } from '@/utils/clipboard'
import { formatTime } from '@/utils/formatTime'
import { isHandledError } from '@/utils/handledError'
import type { DemoPreviewCode, DemoRelease } from '@/types/api'

const router = useRouter()
const runtime = useRuntimeContextStore()
const releases = ref<DemoRelease[]>([])
const loading = ref(true)
const busy = ref(false)
const preview = ref<DemoPreviewCode | null>(null)
const previewUrl = ref('')

onMounted(async () => {
  await reload()
})

async function reload() {
  loading.value = true
  try {
    releases.value = await listDemoReleases()
  } catch (err) {
    if (!isHandledError(err)) {
      ElMessage.error(err instanceof Error ? err.message : '加载发布历史失败')
    }
  } finally {
    loading.value = false
  }
}

async function openTemplate() {
  busy.value = true
  try {
    const token = await createTemplateSession()
    runtime.enterTemplate(token.accessToken, { expiresAt: token.expiresAt })
    await router.push({ name: 'admin-template' })
  } catch (err) {
    if (!isHandledError(err)) {
      ElMessage.error(err instanceof Error ? err.message : '打开模板工作区失败')
    }
  } finally {
    busy.value = false
  }
}

async function publish() {
  const confirmed = await confirmAction({
    title: '确认发布当前模板为全站演示版本？',
    message: '系统将为当前模板工作区内容创建不可变快照版本。发布后，所有在线试用的外部访客将以该快照初始化工作区。',
    confirmText: '确认发布快照',
    cancelText: '取消',
  })
  if (!confirmed) return

  busy.value = true
  try {
    await publishDemoRelease()
    ElMessage.success('已成功发布新演示版本快照')
    await reload()
  } catch (err) {
    if (!isHandledError(err)) {
      ElMessage.error(err instanceof Error ? err.message : '发布演示版本失败')
    }
  } finally {
    busy.value = false
  }
}

async function rollback(item: DemoRelease) {
  const confirmed = await confirmAction({
    title: `确认将全站演示回滚至版本 v${item.version}？`,
    message: `回滚后，公开演示环境将立即指向历史快照 (校验和: ${item.checksum?.slice(0, 8)})，是否确认回退？`,
    confirmText: '确认立即回滚',
    cancelText: '取消',
    tone: 'danger',
  })
  if (!confirmed) return

  busy.value = true
  try {
    await rollbackDemoRelease(item.id)
    ElMessage.success(`已成功回滚至版本 v${item.version}`)
    await reload()
  } catch (err) {
    if (!isHandledError(err)) {
      ElMessage.error(err instanceof Error ? err.message : '回滚失败')
    }
  } finally {
    busy.value = false
  }
}

async function makePreviewCode() {
  busy.value = true
  try {
    preview.value = await createPreviewCode()
    const origin = window.location.origin
    previewUrl.value = `${origin}/demo?code=${encodeURIComponent(preview.value.code)}`
    ElMessage.success('已生成专属预览码与访问链接')
  } catch (err) {
    if (!isHandledError(err)) {
      ElMessage.error(err instanceof Error ? err.message : '生成预览码失败')
    }
  } finally {
    busy.value = false
  }
}

async function copyPreviewUrl() {
  if (!previewUrl.value) return
  await copyText(previewUrl.value)
  ElMessage.success('预览链接已复制到剪贴板')
}

async function copyChecksum(hash: string) {
  await copyText(hash)
  ElMessage.success('快照哈希校验和已复制')
}
</script>

<template>
  <div class="admin-page">
    <header class="admin-header">
      <div class="admin-header__content">
        <h1>演示内容版本与快照发布</h1>
        <p>在隔离的模板工作区中编写演示笔记，发布生产不可变版本快照，或生成带权限的演示体验预览码。</p>
      </div>
      <div class="admin-header__actions">
        <button
          type="button"
          class="admin-btn admin-btn--secondary"
          :disabled="loading || busy"
          @click="reload"
        >
          <el-icon><Refresh /></el-icon>
          <span>刷新历史</span>
        </button>
      </div>
    </header>

    <!-- Action Shortcuts -->
    <section class="admin-card action-toolbar">
      <div class="toolbar-info">
        <h2 class="admin-card-title">演示模板与版本操作</h2>
        <p class="admin-card-desc">进入专属工作区设计笔记内容，或即时把模板固化并发布上线。</p>
      </div>
      <div class="toolbar-buttons">
        <button
          type="button"
          class="admin-btn admin-btn--secondary"
          :disabled="busy"
          @click="openTemplate"
        >
          <el-icon><EditPen /></el-icon>
          <span>打开模板工作区</span>
        </button>
        <button
          type="button"
          class="admin-btn admin-btn--secondary"
          :disabled="busy"
          @click="makePreviewCode"
        >
          <el-icon><Key /></el-icon>
          <span>生成管理预览码</span>
        </button>
        <button
          type="button"
          class="admin-btn admin-btn--primary"
          :disabled="busy"
          @click="publish"
        >
          <el-icon><Promotion /></el-icon>
          <span>发布当前模板为新版本</span>
        </button>
      </div>
    </section>

    <!-- Preview Code Banner -->
    <section v-if="preview" class="admin-card preview-card">
      <div class="admin-card-head">
        <div>
          <h2 class="admin-card-title">管理员预览码与链接</h2>
          <p class="admin-card-desc">
            此预览码可绕过部分沙箱限制，直接预览未发布模板效果。有效时间至：{{ formatTime(preview.expiresAt) }}
          </p>
        </div>
      </div>
      <div class="preview-content">
        <div class="preview-field">
          <span class="preview-label">授权码 (Code):</span>
          <code class="preview-code">{{ preview.code }}</code>
        </div>
        <div class="preview-field preview-link-row">
          <span class="preview-label">快速访问链接:</span>
          <span class="preview-url">{{ previewUrl }}</span>
          <button type="button" class="admin-btn admin-btn--sm" @click="copyPreviewUrl">
            <el-icon><CopyDocument /></el-icon>
            <span>复制链接</span>
          </button>
        </div>
      </div>
    </section>

    <!-- Release History Table -->
    <section class="admin-card">
      <div class="admin-card-head">
        <div>
          <h2 class="admin-card-title">历史快照版本记录</h2>
          <p class="admin-card-desc">全站历史发布过的快照版本清单，支持一键热回滚至任意稳定版本。</p>
        </div>
      </div>

      <div v-if="loading" class="loading-box">
        <span>正在读取历史发布数据…</span>
      </div>

      <div v-else-if="releases.length" class="admin-table-wrapper">
        <table class="admin-table">
          <thead>
            <tr>
              <th style="width: 100px;">版本</th>
              <th style="width: 130px;">当前状态</th>
              <th>快照 SHA256 校验和</th>
              <th style="width: 180px;">生效/发布时间</th>
              <th style="width: 120px; text-align: right;">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in releases" :key="item.id">
              <td>
                <strong>v{{ item.version }}</strong>
              </td>
              <td>
                <span
                  class="admin-badge"
                  :class="item.status === 'PUBLISHED' ? 'admin-badge--success' : 'admin-badge--neutral'"
                >
                  <el-icon v-if="item.status === 'PUBLISHED'"><Check /></el-icon>
                  {{ item.status === 'PUBLISHED' ? '当前线上生效' : '历史存档' }}
                </span>
              </td>
              <td>
                <div class="checksum-cell">
                  <code class="mono-code">{{ item.checksum?.slice(0, 16) }}…</code>
                  <button
                    type="button"
                    class="icon-btn"
                    title="复制完整快照校验和"
                    @click="item.checksum && copyChecksum(item.checksum)"
                  >
                    <el-icon :size="13"><CopyDocument /></el-icon>
                  </button>
                </div>
              </td>
              <td>
                <span class="time-cell">
                  {{ item.publishedAt ? formatTime(item.publishedAt) : formatTime(item.createdAt) }}
                </span>
              </td>
              <td style="text-align: right;">
                <button
                  v-if="item.status !== 'PUBLISHED'"
                  type="button"
                  class="admin-btn admin-btn--sm admin-btn--secondary"
                  :disabled="busy"
                  @click="rollback(item)"
                >
                  <el-icon><RefreshRight /></el-icon>
                  <span>回滚到此版</span>
                </button>
                <span v-else class="active-pill">服务中</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <div v-else class="empty-box">
        <p>暂无发布版本记录，请点击上方“发布当前模板为新版本”创建首个快照。</p>
      </div>
    </section>
  </div>
</template>

<style scoped>
.loading-box,
.empty-box {
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 40px;
  color: var(--lb-text-muted);
  font-size: 13.5px;
}

.action-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
}

.toolbar-buttons {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.preview-card {
  background: rgba(16, 185, 129, 0.03);
  border-color: rgba(16, 185, 129, 0.25);
}

.preview-content {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.preview-field {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13.5px;
}

.preview-label {
  color: var(--lb-text-muted);
  font-weight: 500;
}

.preview-code {
  padding: 2px 8px;
  background: var(--lb-surface);
  border: 1px solid var(--lb-border);
  border-radius: var(--lb-radius-sm);
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-weight: 600;
  color: var(--lb-accent-strong);
}

.preview-link-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.preview-url {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 12.5px;
  color: var(--lb-text-strong);
  word-break: break-all;
}

.checksum-cell {
  display: flex;
  align-items: center;
  gap: 6px;
}

.mono-code {
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  font-size: 12px;
  color: var(--lb-text-muted);
  background: var(--lb-surface-hover);
  padding: 2px 6px;
  border-radius: var(--lb-radius-sm);
}

.icon-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border: none;
  background: transparent;
  color: var(--lb-text-muted);
  cursor: pointer;
  padding: 4px;
  border-radius: var(--lb-radius-sm);
}

.icon-btn:hover {
  color: var(--lb-text-strong);
  background: var(--lb-surface-hover);
}

.time-cell {
  font-size: 12.5px;
  color: var(--lb-text-muted);
}

.active-pill {
  font-size: 12px;
  color: var(--lb-green-text, #2e7d4f);
  font-weight: 500;
}
</style>
