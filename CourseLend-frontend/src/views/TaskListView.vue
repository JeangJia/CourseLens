<script setup lang="ts">
import { onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { cancelTask, getTask, pageTasks, retryStep } from '@/api/task'
import type { Task, TaskDetail, TaskStatus } from '@/types'

const loading = ref(false)
const list = ref<Task[]>([])
const total = ref(0)
const query = reactive({ current: 1, size: 10, status: '' })

const STATUS_TYPE: Record<TaskStatus, 'success' | 'info' | 'warning' | 'danger'> = {
  PENDING: 'info',
  RUNNING: 'warning',
  COMPLETED: 'success',
  PARTIAL: 'warning',
  FAILED: 'danger',
  CANCELED: 'info',
}

const STEP_TYPE: Record<string, 'success' | 'info' | 'warning' | 'danger'> = {
  PENDING: 'info',
  RUNNING: 'warning',
  OK: 'success',
  DEGRADED: 'warning',
  FAILED: 'danger',
}

const STEP_LABEL: Record<string, string> = {
  PROBE: '探测元信息',
  EXTRACT_AUDIO: '抽取音轨',
  TRANSCRIBE: '语音转写',
  SEGMENT: '知识点切分',
  SUMMARY: '分层总结',
  CARDS: '重点卡',
  PPT: 'PPT 渲染',
}

async function load() {
  loading.value = true
  try {
    const page = await pageTasks({
      current: query.current,
      size: query.size,
      status: query.status || undefined,
    })
    list.value = page.records
    total.value = page.total
  } finally {
    loading.value = false
  }
}

let timer = 0

onMounted(() => {
  load()
  timer = window.setInterval(() => {
    if (list.value.some((t) => t.status === 'RUNNING' || t.status === 'PENDING')) {
      load()
    }
  }, 3000)
})

onBeforeUnmount(() => window.clearInterval(timer))

/* ---------- 详情 ---------- */
const drawerVisible = ref(false)
const detail = ref<TaskDetail | null>(null)

async function openDetail(task: Task) {
  drawerVisible.value = true
  detail.value = await getTask(task.id)
}

async function refreshDetail() {
  if (!detail.value) return
  detail.value = await getTask(detail.value.task.id)
}

async function onRetry(step: string) {
  if (!detail.value) return
  detail.value = await retryStep(detail.value.task.id, step)
  ElMessage.success(`${STEP_LABEL[step] || step} 已重置为待执行（AI 未接入，暂不会实际执行）`)
  load()
}

async function onCancel() {
  if (!detail.value) return
  detail.value = await cancelTask(detail.value.task.id)
  ElMessage.success('任务已取消')
  load()
}

const OUTPUT_LABEL: Record<string, string> = { SUMMARY: '总结', CARDS: '重点卡', PPT: 'PPT' }

function outputsText(outputs: string) {
  return outputs
    .split(',')
    .map((o) => OUTPUT_LABEL[o] || o)
    .join(' / ')
}
</script>

<template>
  <div class="page">
    <el-card shadow="never">
      <div class="toolbar">
        <el-select v-model="query.status" placeholder="全部状态" clearable class="status-filter" @change="load">
          <el-option label="待执行" value="PENDING" />
          <el-option label="执行中" value="RUNNING" />
          <el-option label="已完成" value="COMPLETED" />
          <el-option label="部分完成" value="PARTIAL" />
          <el-option label="失败" value="FAILED" />
          <el-option label="已取消" value="CANCELED" />
        </el-select>
        <el-button @click="load">刷新</el-button>
        <span class="hint">执行中的任务每 3 秒自动刷新</span>
      </div>

      <el-table v-loading="loading" :data="list" stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="videoId" label="视频ID" width="90" />
        <el-table-column label="产出" min-width="180">
          <template #default="{ row }">{{ outputsText(row.outputs) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag size="small" :type="STATUS_TYPE[row.status as TaskStatus] || 'info'">
              {{ row.status }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="费用" width="90">
          <template #default="{ row }">{{ (row.costCents / 100).toFixed(2) }} 元</template>
        </el-table-column>
        <el-table-column prop="createdAt" label="创建时间" width="180" />
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager">
        <el-pagination
          v-model:current-page="query.current"
          v-model:page-size="query.size"
          :total="total"
          layout="total, prev, pager, next"
          background
          @current-change="load"
        />
      </div>
    </el-card>

    <el-drawer v-model="drawerVisible" title="任务详情" size="520px">
      <template v-if="detail">
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="任务">#{{ detail.task.id }}</el-descriptions-item>
          <el-descriptions-item label="视频">{{ detail.video?.title || '-' }}</el-descriptions-item>
          <el-descriptions-item label="产出">{{ outputsText(detail.task.outputs) }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag size="small" :type="STATUS_TYPE[detail.task.status]">
              {{ detail.task.status }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="费用">
            {{ (detail.task.costCents / 100).toFixed(2) }} 元
          </el-descriptions-item>
        </el-descriptions>

        <div class="section-title">
          步骤
          <el-button link type="primary" size="small" @click="refreshDetail">刷新</el-button>
        </div>

        <el-table :data="detail.steps" size="small" border>
          <el-table-column label="步骤" min-width="120">
            <template #default="{ row }">{{ STEP_LABEL[row.step] || row.step }}</template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag size="small" :type="STEP_TYPE[row.status] || 'info'">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="attempt" label="次数" width="60" />
          <el-table-column label="操作" width="80">
            <template #default="{ row }">
              <el-button
                v-if="['FAILED', 'DEGRADED', 'PENDING'].includes(row.status)"
                link
                type="primary"
                size="small"
                @click="onRetry(row.step)"
              >
                重试
              </el-button>
            </template>
          </el-table-column>
        </el-table>

        <div class="drawer-footer">
          <el-button
            v-if="['PENDING', 'RUNNING', 'PARTIAL'].includes(detail.task.status)"
            type="danger"
            plain
            @click="onCancel"
          >
            取消任务
          </el-button>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 16px;
}

.status-filter {
  width: 160px;
}

.hint {
  font-size: 12px;
  color: #8a94a6;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

.section-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: 20px 0 10px;
  font-weight: 600;
}

.drawer-footer {
  margin-top: 20px;
  display: flex;
  justify-content: flex-end;
}
</style>
