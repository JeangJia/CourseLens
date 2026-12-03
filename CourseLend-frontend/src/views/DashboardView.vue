<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type UploadRequestOptions } from 'element-plus'
import { getStats, getHealth } from '@/api/system'
import { uploadVideo } from '@/api/video'
import type { HealthInfo, StatsOverview, TaskStatus } from '@/types'

const router = useRouter()

const loading = ref(false)
const stats = ref<StatsOverview | null>(null)
const health = ref<HealthInfo | null>(null)
const uploading = ref(false)

const STATUS_META: Record<TaskStatus, { label: string; color: string }> = {
  PENDING: { label: '待执行', color: '#9aa5b5' },
  RUNNING: { label: '执行中', color: '#3b82f6' },
  COMPLETED: { label: '已完成', color: '#22a06b' },
  PARTIAL: { label: '部分完成', color: '#e6a23c' },
  FAILED: { label: '失败', color: '#e05656' },
  CANCELED: { label: '已取消', color: '#c0c6d0' },
}

const statusRows = computed(() => {
  const map = stats.value?.taskByStatus ?? {}
  const total = Object.values(map).reduce((a, b) => a + b, 0) || 1
  return (Object.keys(STATUS_META) as TaskStatus[])
    .map((key) => ({
      key,
      ...STATUS_META[key],
      count: map[key] ?? 0,
      percent: Math.round(((map[key] ?? 0) / total) * 100),
    }))
    .filter((row) => row.count > 0)
})

const OUTPUT_LABEL: Record<string, string> = { SUMMARY: '总结', CARDS: '重点卡', PPT: 'PPT' }

async function load() {
  loading.value = true
  try {
    const [s, h] = await Promise.all([getStats(), getHealth()])
    stats.value = s
    health.value = h
  } finally {
    loading.value = false
  }
}

onMounted(load)

async function doUpload(options: UploadRequestOptions) {
  uploading.value = true
  try {
    const video = await uploadVideo(options.file)
    ElMessage.success(`《${video.title}》已入库`)
    await load()
    options.onSuccess?.(video)
  } catch (e) {
    options.onError?.(e as never)
  } finally {
    uploading.value = false
  }
}

function durationText(ms?: number) {
  if (!ms) return '--:--'
  const total = Math.round(ms / 1000)
  return `${Math.floor(total / 60)}:${String(total % 60).padStart(2, '0')}`
}

function goStudy(videoId: number) {
  router.push(`/study/${videoId}`)
}
</script>

<template>
  <div v-loading="loading" class="dashboard">
    <!-- KPI -->
    <div class="kpi-row">
      <div class="kpi">
        <div class="kpi-label">视频总量</div>
        <div class="kpi-value">{{ stats?.videoCount ?? 0 }}</div>
        <div class="kpi-sub">可处理 {{ stats?.readyVideoCount ?? 0 }} 个</div>
      </div>
      <div class="kpi">
        <div class="kpi-label">生成任务</div>
        <div class="kpi-value">{{ stats?.taskCount ?? 0 }}</div>
        <div class="kpi-sub">
          已完成 {{ stats?.taskByStatus?.COMPLETED ?? 0 }}，部分完成
          {{ stats?.taskByStatus?.PARTIAL ?? 0 }}
        </div>
      </div>
      <div class="kpi">
        <div class="kpi-label">学习资料</div>
        <div class="kpi-value">{{ stats?.outputCount ?? 0 }}</div>
        <div class="kpi-sub">
          条目 {{ stats?.itemCount ?? 0 }} · 知识点 {{ stats?.knowledgePointCount ?? 0 }}
        </div>
      </div>
      <div class="kpi">
        <div class="kpi-label">模型调用</div>
        <div class="kpi-value mono">{{ stats?.llmCalls ?? 0 }}<span class="unit">次</span></div>
        <div class="kpi-sub">全部本地推理，无 API 费用</div>
      </div>
    </div>

    <el-row :gutter="16">
      <!-- 快捷开始 -->
      <el-col :span="15">
        <el-card shadow="never" class="panel">
          <template #header>
            <div class="panel-head">
              <span class="panel-title">开始一节课</span>
              <span class="panel-hint">上传视频 → 选择产出 → 带时间轴回看</span>
            </div>
          </template>

          <el-upload
            drag
            :show-file-list="false"
            :http-request="doUpload"
            :disabled="uploading"
            accept="video/*,audio/*"
            class="drop"
          >
            <div class="drop-inner">
              <div class="drop-title">{{ uploading ? '上传并探测中…' : '拖拽视频到这里' }}</div>
              <div class="drop-sub">或点击选择文件，支持 mp4 / mov / mkv / wav</div>
            </div>
          </el-upload>

          <div class="quick-actions">
            <el-button @click="router.push('/videos')">登记视频链接</el-button>
            <el-button @click="router.push('/videos')">视频库</el-button>
            <el-button @click="router.push('/tasks')">任务中心</el-button>
          </div>

          <div class="sub-title">最近视频</div>
          <div v-if="!stats?.recentVideos?.length" class="empty">还没有视频，先上传一个</div>
          <div v-else class="video-list">
            <div v-for="v in stats.recentVideos" :key="v.id" class="video-item">
              <div class="video-main">
                <span class="video-title">{{ v.title }}</span>
                <span class="video-meta">
                  {{ v.sourceType === 'UPLOAD' ? '上传' : '链接' }} · {{ durationText(v.durationMs) }}
                </span>
              </div>
              <el-tag
                size="small"
                :type="v.status === 'READY' ? 'success' : v.status === 'INVALID' ? 'danger' : 'info'"
                effect="plain"
              >
                {{ v.status }}
              </el-tag>
              <el-button link type="primary" size="small" @click="goStudy(v.id)">学习端</el-button>
            </div>
          </div>
        </el-card>
      </el-col>

      <!-- 状态 -->
      <el-col :span="9">
        <el-card shadow="never" class="panel">
          <template #header><span class="panel-title">任务状态分布</span></template>
          <div v-if="!statusRows.length" class="empty">暂无任务</div>
          <div v-for="row in statusRows" :key="row.key" class="bar-row">
            <span class="bar-label">{{ row.label }}</span>
            <div class="bar-track">
              <div class="bar-fill" :style="{ width: row.percent + '%', background: row.color }" />
            </div>
            <span class="bar-count">{{ row.count }}</span>
          </div>

          <div class="divider" />

          <div class="panel-head">
            <span class="panel-title small">系统状态</span>
            <el-button link size="small" @click="load">刷新</el-button>
          </div>
          <div class="status-grid">
            <div class="status-cell">
              <span class="status-key">数据库</span>
              <el-tag size="small" :type="health?.database === 'UP' ? 'success' : 'danger'">
                {{ health?.database ?? '—' }}
              </el-tag>
            </div>
            <div class="status-cell">
              <span class="status-key">AI 服务</span>
              <el-tag size="small" :type="health?.aiService === 'UP' ? 'success' : 'info'">
                {{ health?.aiService ?? '—' }}
              </el-tag>
            </div>
            <div class="status-cell">
              <span class="status-key">FFmpeg</span>
              <el-tag size="small" :type="health?.aiFfmpeg ? 'success' : 'warning'">
                {{ health?.aiFfmpeg ? '可用' : '缺失' }}
              </el-tag>
            </div>
            <div class="status-cell">
              <span class="status-key">本地转写</span>
              <el-tag size="small" :type="health?.aiAsr ? 'success' : 'info'">
                {{ health?.aiAsr ? (health?.aiAsrModel || '可用') : '未就绪' }}
              </el-tag>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 最近任务 -->
    <el-card shadow="never" class="panel">
      <template #header>
        <div class="panel-head">
          <span class="panel-title">最近任务</span>
          <el-button link type="primary" size="small" @click="router.push('/tasks')">
            查看全部
          </el-button>
        </div>
      </template>

      <el-empty v-if="!stats?.recentTasks?.length" description="还没有任务" :image-size="70" />
      <el-table v-else :data="stats.recentTasks" size="small">
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="videoId" label="视频ID" width="90" />
        <el-table-column label="产出" min-width="140">
          <template #default="{ row }">
            {{ row.outputs.split(',').map((o: string) => OUTPUT_LABEL[o] || o).join(' / ') }}
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag size="small" :type="row.status === 'COMPLETED' ? 'success'
              : row.status === 'FAILED' ? 'danger'
              : row.status === 'PARTIAL' ? 'warning' : 'info'">
              {{ row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="创建时间" width="180" />
        <el-table-column label="操作" width="90">
          <template #default>
            <el-button link type="primary" size="small" @click="router.push('/tasks')">
              详情
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<style scoped>
.dashboard {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.kpi-row {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 16px;
}

.kpi {
  position: relative;
  padding: 18px 20px;
  background: #fff;
  border-radius: 10px;
  border: 1px solid #eaeff5;
  overflow: hidden;
}

.kpi::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  width: 3px;
  background: linear-gradient(180deg, #4c8dff, #7aa7ff);
}

.kpi-label {
  font-size: 13px;
  color: #7d8797;
}

.kpi-value {
  margin-top: 8px;
  font-size: 26px;
  font-weight: 650;
  color: #1b2432;
  line-height: 1.1;
}

.kpi-value.mono {
  font-family: ui-monospace, SFMono-Regular, monospace;
}

.unit {
  margin-left: 4px;
  font-size: 13px;
  color: #8a94a6;
  font-weight: 400;
}

.kpi-sub {
  margin-top: 8px;
  font-size: 12px;
  color: #9aa5b5;
}

.panel {
  border-radius: 10px;
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.panel-title {
  font-size: 15px;
  font-weight: 600;
}

.panel-title.small {
  font-size: 13px;
}

.panel-hint {
  font-size: 12px;
  color: #9aa5b5;
}

.drop {
  width: 100%;
}

.drop :deep(.el-upload-dragger) {
  padding: 26px 16px;
  border-radius: 8px;
}

.drop-title {
  font-size: 15px;
  font-weight: 600;
  color: #2d3a4d;
}

.drop-sub {
  margin-top: 6px;
  font-size: 12px;
  color: #9aa5b5;
}

.quick-actions {
  display: flex;
  gap: 10px;
  margin: 14px 0 18px;
}

.sub-title {
  margin-bottom: 10px;
  font-size: 13px;
  font-weight: 600;
  color: #5b6779;
}

.video-list {
  display: flex;
  flex-direction: column;
}

.video-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 0;
  border-bottom: 1px dashed #edf1f7;
}

.video-item:last-child {
  border-bottom: none;
}

.video-main {
  flex: 1;
  min-width: 0;
}

.video-title {
  display: block;
  font-size: 13px;
  color: #26313f;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.video-meta {
  font-size: 12px;
  color: #9aa5b5;
}

.bar-row {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
  font-size: 12px;
}

.bar-label {
  width: 62px;
  color: #5b6779;
}

.bar-track {
  flex: 1;
  height: 8px;
  background: #f1f4f9;
  border-radius: 4px;
  overflow: hidden;
}

.bar-fill {
  height: 100%;
  border-radius: 4px;
  transition: width 0.4s ease;
}

.bar-count {
  width: 28px;
  text-align: right;
  font-family: ui-monospace, monospace;
  color: #5b6779;
}

.divider {
  height: 1px;
  background: #eef2f7;
  margin: 16px 0 14px;
}

.status-grid {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 12px;
}

.status-cell {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.status-key {
  font-size: 13px;
  color: #5b6779;
}

.empty {
  padding: 18px 0;
  text-align: center;
  font-size: 13px;
  color: #9aa5b5;
}
</style>
