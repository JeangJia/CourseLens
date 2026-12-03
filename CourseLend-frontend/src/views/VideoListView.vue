<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type UploadFile } from 'element-plus'
import { pageVideos, registerLink, updateGlossary, uploadVideo, uploadTranscript } from '@/api/video'
import { createTask } from '@/api/task'
import type { Video } from '@/types'

const router = useRouter()

const loading = ref(false)
const list = ref<Video[]>([])
const total = ref(0)
const query = reactive({ current: 1, size: 10, keyword: '' })

const LICENSE_OPTIONS = [
  { label: '自录课程', value: 'SELF_RECORDED' },
  { label: '公开授权(CC)', value: 'CC' },
  { label: '机构书面授权', value: 'PROVIDER_AUTHORIZED' },
  { label: '仅登记来源', value: 'LINK_ONLY' },
]

const STATUS_TYPE: Record<string, 'success' | 'info' | 'warning' | 'danger'> = {
  READY: 'success',
  REGISTERED: 'info',
  INVALID: 'danger',
}

async function load() {
  loading.value = true
  try {
    const page = await pageVideos(query)
    list.value = page.records
    total.value = page.total
  } finally {
    loading.value = false
  }
}

onMounted(load)

function onSearch() {
  query.current = 1
  load()
}

function durationText(ms?: number) {
  if (!ms) return '-'
  const totalSeconds = Math.round(ms / 1000)
  const m = Math.floor(totalSeconds / 60)
  const s = totalSeconds % 60
  return `${m}:${String(s).padStart(2, '0')}`
}

/* ---------- 上传 ---------- */
const uploadVisible = ref(false)
const uploadTitle = ref('')
const uploadFile = ref<File | null>(null)
const uploading = ref(false)

function onFileChange(file: UploadFile) {
  uploadFile.value = (file.raw as File) ?? null
}

function onFileRemove() {
  uploadFile.value = null
}

async function submitUpload() {
  if (!uploadFile.value) {
    ElMessage.warning('请先选择视频文件')
    return
  }
  uploading.value = true
  try {
    await uploadVideo(uploadFile.value, uploadTitle.value || undefined)
    ElMessage.success('上传成功，已建档（音轨信息待 AI 服务接入后补全）')
    uploadVisible.value = false
    uploadTitle.value = ''
    uploadFile.value = null
    load()
  } finally {
    uploading.value = false
  }
}

/* ---------- 链接登记 ---------- */
const linkVisible = ref(false)
const linkForm = ref({
  title: '',
  sourceUrl: '',
  durationMs: 0,
  licenseType: 'CC',
  licenseNote: '',
})

async function submitLink() {
  if (!linkForm.value.title || !linkForm.value.sourceUrl) {
    ElMessage.warning('标题与来源地址必填')
    return
  }
  await registerLink({
    ...linkForm.value,
    durationMs: linkForm.value.durationMs || undefined,
  })
  ElMessage.success('已登记来源与授权（不解析视频流）')
  linkVisible.value = false
  linkForm.value.title = ''
  linkForm.value.sourceUrl = ''
  linkForm.value.licenseNote = ''
  load()
}

/* ---------- 生成任务 ---------- */
const taskVisible = ref(false)
const taskVideo = ref<Video | null>(null)
const selectedOutputs = ref<string[]>(['SUMMARY'])
const OUTPUT_OPTIONS = [
  { label: '分层总结', value: 'SUMMARY' },
  { label: '重点卡', value: 'CARDS' },
  { label: 'PPT 课件', value: 'PPT' },
]

function openTask(video: Video) {
  taskVideo.value = video
  selectedOutputs.value = ['SUMMARY']
  taskVisible.value = true
}

async function submitTask() {
  if (!taskVideo.value) return
  if (selectedOutputs.value.length === 0) {
    ElMessage.warning('至少选择一种产出')
    return
  }
  const detail = await createTask({
    videoId: taskVideo.value.id,
    outputs: selectedOutputs.value,
  })
  ElMessage.success(`任务 #${detail.task.id} 已创建`)
  taskVisible.value = false
  router.push('/tasks')
}

function goStudy(video: Video) {
  router.push(`/study/${video.id}`)
}

/* ---------- 导入字幕 ---------- */
const transcriptVisible = ref(false)
const transcriptVideo = ref<Video | null>(null)
const transcriptFile = ref<File | null>(null)
const importing = ref(false)

function openTranscript(video: Video) {
  transcriptVideo.value = video
  transcriptFile.value = null
  transcriptVisible.value = true
}

function onTranscriptChange(file: UploadFile) {
  transcriptFile.value = (file.raw as File) ?? null
}

async function submitTranscript() {
  if (!transcriptVideo.value || !transcriptFile.value) {
    ElMessage.warning('请先选择字幕文件')
    return
  }
  importing.value = true
  try {
    const result = await uploadTranscript(transcriptVideo.value.id, transcriptFile.value)
    ElMessage.success(`已导入 ${result.sentences} 条字幕，未完成的任务会自动重跑`)
    transcriptVisible.value = false
    load()
  } finally {
    importing.value = false
  }
}

/* ---------- 术语表 ---------- */
const glossaryVisible = ref(false)
const glossaryVideo = ref<Video | null>(null)
const glossaryText = ref('')
const glossaryRetranscribe = ref(true)
const savingGlossary = ref(false)

function openGlossary(video: Video) {
  glossaryVideo.value = video
  glossaryText.value = video.glossary ?? ''
  glossaryRetranscribe.value = true
  glossaryVisible.value = true
}

async function submitGlossary() {
  if (!glossaryVideo.value) return
  savingGlossary.value = true
  try {
    await updateGlossary(glossaryVideo.value.id, glossaryText.value, glossaryRetranscribe.value)
    ElMessage.success(
      glossaryRetranscribe.value ? '术语已保存，将重新转写并生成' : '术语已保存',
    )
    glossaryVisible.value = false
    load()
  } finally {
    savingGlossary.value = false
  }
}
</script>

<template>
  <div class="page">
    <el-card shadow="never">
      <div class="toolbar">
        <el-input
          v-model="query.keyword"
          placeholder="按标题搜索"
          clearable
          class="search"
          @keyup.enter="onSearch"
          @clear="onSearch"
        />
        <el-button @click="onSearch">查询</el-button>
        <div class="toolbar-right">
          <el-button @click="linkVisible = true">登记链接</el-button>
          <el-button type="primary" @click="uploadVisible = true">上传视频</el-button>
        </div>
      </div>

      <el-table v-loading="loading" :data="list" stripe>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="title" label="标题" min-width="220" show-overflow-tooltip />
        <el-table-column label="来源" width="100">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">
              {{ row.sourceType === 'UPLOAD' ? '上传' : '链接' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="时长" width="90">
          <template #default="{ row }">{{ durationText(row.durationMs) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag size="small" :type="STATUS_TYPE[row.status] || 'info'">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createdAt" label="创建时间" width="180" />
        <el-table-column label="操作" width="290" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="goStudy(row)">学习端</el-button>
            <el-button link type="primary" @click="openTask(row)">生成资料</el-button>
            <el-button link type="primary" @click="openGlossary(row)">术语</el-button>
            <el-button link type="primary" @click="openTranscript(row)">字幕</el-button>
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

    <!-- 上传 -->
    <el-dialog v-model="uploadVisible" title="上传视频" width="520px">
      <el-form label-width="80px">
        <el-form-item label="标题">
          <el-input v-model="uploadTitle" placeholder="留空则使用文件名" />
        </el-form-item>
        <el-form-item label="文件">
          <el-upload
            drag
            :auto-upload="false"
            :limit="1"
            :on-change="onFileChange"
            :on-remove="onFileRemove"
            class="uploader"
          >
            <div class="el-upload__text">拖拽视频到这里，或<em>点击选择</em></div>
            <template #tip>
              <div class="el-upload__tip">上传即视为已确认该视频的使用授权</div>
            </template>
          </el-upload>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="uploadVisible = false">取消</el-button>
        <el-button type="primary" :loading="uploading" @click="submitUpload">上传</el-button>
      </template>
    </el-dialog>

    <!-- 链接登记 -->
    <el-dialog v-model="linkVisible" title="登记视频来源" width="560px">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="链接只登记标题、时长、来源与授权声明，不下载、不转存、不绕过访问控制"
        class="tip"
      />
      <el-form label-width="90px">
        <el-form-item label="标题" required>
          <el-input v-model="linkForm.title" />
        </el-form-item>
        <el-form-item label="来源地址" required>
          <el-input v-model="linkForm.sourceUrl" placeholder="https://" />
        </el-form-item>
        <el-form-item label="时长(ms)">
          <el-input-number v-model="linkForm.durationMs" :min="0" :step="60000" controls-position="right" />
        </el-form-item>
        <el-form-item label="授权类型" required>
          <el-select v-model="linkForm.licenseType">
            <el-option
              v-for="item in LICENSE_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="授权说明">
          <el-input v-model="linkForm.licenseNote" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="linkVisible = false">取消</el-button>
        <el-button type="primary" @click="submitLink">提交</el-button>
      </template>
    </el-dialog>

    <!-- 生成任务 -->
    <el-dialog v-model="taskVisible" title="选择产出类型" width="480px">
      <p class="task-video">{{ taskVideo?.title }}</p>
      <el-checkbox-group v-model="selectedOutputs">
        <el-checkbox
          v-for="item in OUTPUT_OPTIONS"
          :key="item.value"
          :value="item.value"
          border
          class="output-check"
        >
          {{ item.label }}
        </el-checkbox>
      </el-checkbox-group>
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="当前为骨架阶段：任务会创建并生成步骤，但 AI 链路尚未接入，不会真正产出内容"
        class="tip"
      />
      <template #footer>
        <el-button @click="taskVisible = false">取消</el-button>
        <el-button type="primary" @click="submitTask">创建任务</el-button>
      </template>
    </el-dialog>

    <!-- 导入字幕 -->
    <el-dialog v-model="transcriptVisible" title="导入字幕" width="520px">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="转写服务不可用时的降级通道：导入字幕后，该视频最近一个未完成的任务会自动重跑"
        class="tip"
      />
      <p class="task-video">{{ transcriptVideo?.title }}</p>
      <el-upload
        drag
        :auto-upload="false"
        :limit="1"
        accept=".srt,.vtt,.txt"
        :on-change="onTranscriptChange"
      >
        <div class="el-upload__text">拖入 srt / vtt / txt，或<em>点击选择</em></div>
        <template #tip>
          <div class="el-upload__tip">
            srt/vtt 会按原有时间轴解析；txt 会按字数比例铺满视频时长
          </div>
        </template>
      </el-upload>
      <template #footer>
        <el-button @click="transcriptVisible = false">取消</el-button>
        <el-button type="primary" :loading="importing" @click="submitTranscript">导入</el-button>
      </template>
    </el-dialog>

    <!-- 术语表 -->
    <el-dialog v-model="glossaryVisible" title="专业术语表" width="540px">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="术语会作为语音识别的偏置词，显著减少同音字错误（如「驻点」被识别成「柱点」）"
        class="tip"
      />
      <p class="task-video">{{ glossaryVideo?.title }}</p>
      <el-input
        v-model="glossaryText"
        type="textarea"
        :rows="4"
        maxlength="500"
        show-word-limit
        placeholder="用逗号分隔，例如：导数, 函数, 极值, 驻点, 单调性"
      />
      <el-checkbox v-model="glossaryRetranscribe" class="glossary-check">
        保存后清空逐字稿并重新转写
      </el-checkbox>
      <template #footer>
        <el-button @click="glossaryVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingGlossary" @click="submitGlossary">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 16px;
}

.toolbar-right {
  margin-left: auto;
  display: flex;
  gap: 10px;
}

.search {
  width: 240px;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

.uploader {
  width: 100%;
}

.tip {
  margin-bottom: 16px;
}

.task-video {
  margin: 0 0 14px;
  font-weight: 600;
}

.output-check {
  margin-right: 10px;
}

.glossary-check {
  margin-top: 12px;
}
</style>
