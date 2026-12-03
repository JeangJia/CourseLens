<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getKnowledgePoints, getVideo, listOutputs } from '@/api/video'
import { getOutput, downloadOutput } from '@/api/output'
import type { KnowledgePoint, Output, OutputDetail, OutputType, Video } from '@/types'

interface SummaryChapter {
  code?: string
  title: string
  points?: string[]
}

interface SummaryContent {
  oneLine?: string
  threeMinute?: string[]
  chapters?: SummaryChapter[]
}

interface PptSlide {
  page?: number
  type?: string
  title?: string
  points?: string[]
}

interface PptContent {
  title?: string
  template?: string
  pageCount?: number
  slides?: PptSlide[]
}

const route = useRoute()
const videoId = Number(route.params.videoId)

const video = ref<Video | null>(null)
const knowledgePoints = ref<KnowledgePoint[]>([])
const outputs = ref<Output[]>([])
const details = ref<Partial<Record<OutputType, OutputDetail>>>({})
const activeType = ref<OutputType>('SUMMARY')

const videoEl = ref<HTMLVideoElement | null>(null)
const currentMs = ref(0)

const OUTPUT_LABEL: Record<OutputType, string> = {
  SUMMARY: '分层总结',
  CARDS: '重点卡',
  PPT: 'PPT 课件',
}

const ITEM_TYPE_LABEL: Record<string, string> = {
  POINT: '要点',
  CARD: '卡片',
  TERM: '名词解释',
  ERROR_POINT: '易错点',
  SLIDE: '幻灯片',
}

const CARD_ORDER = ['POINT', 'TERM', 'ERROR_POINT', 'CARD']

const playUrl = computed(() => (video.value?.filePath ? `/files/${video.value.filePath}` : ''))

const durationMs = computed(() => {
  const fromMeta = video.value?.durationMs ?? 0
  if (fromMeta > 0) return fromMeta
  const fromEl = videoEl.value?.duration
  return fromEl && Number.isFinite(fromEl) ? fromEl * 1000 : 1
})

const percent = (ms: number) => Math.min(100, Math.max(0, (ms / durationMs.value) * 100))

const timelineSegments = computed(() => {
  const level1 = knowledgePoints.value.filter((k) => k.level === 1)
  const source = level1.length ? level1 : knowledgePoints.value
  return source.map((k) => ({
    id: k.id,
    title: k.title,
    startMs: k.startMs,
    left: percent(k.startMs),
    width: Math.max(1.2, percent(k.endMs) - percent(k.startMs)),
  }))
})

const activeKpId = computed(() => {
  const ms = currentMs.value
  return knowledgePoints.value.find((kp) => ms >= kp.startMs && ms < kp.endMs)?.id
})

const cursorLeft = computed(() => percent(currentMs.value))

const summaryContent = computed<SummaryContent | null>(() => parseJson(details.value.SUMMARY?.output.content))

const summaryOutput = computed(() => details.value.SUMMARY?.output)

const kpByCode = computed(() => {
  const map = new Map<string, KnowledgePoint>()
  knowledgePoints.value.forEach((kp) => map.set(kp.code, kp))
  return map
})

const cardGroups = computed(() => {
  const items = details.value.CARDS?.items ?? []
  return CARD_ORDER.map((type) => ({
    type,
    label: ITEM_TYPE_LABEL[type] ?? type,
    items: items.filter((i) => i.itemType === type),
  })).filter((g) => g.items.length > 0)
})

const pptOutput = computed(() => details.value.PPT?.output)
const pptContent = computed<PptContent | null>(() => parseJson(pptOutput.value?.content))
const pptItems = computed(() => details.value.PPT?.items ?? [])

/** 大纲页码 → 证据条目，用于把每页和视频时间段对应起来 */
const pptSlides = computed(() => {
  const slides = pptContent.value?.slides ?? []
  const items = pptItems.value
  if (slides.length === 0) {
    return items.map((item) => ({
      page: item.pageNo ?? 0,
      type: item.itemType,
      title: item.title ?? '',
      points: [] as string[],
      content: item.content,
      item,
    }))
  }
  return slides.map((s, i) => {
    const page = s.page ?? i + 1
    const item = items.find((it) => it.pageNo === page)
    return {
      page,
      type: s.type ?? 'CONTENT',
      title: s.title ?? item?.title ?? '',
      points: s.points ?? [],
      content: item?.content,
      item,
    }
  })
})

onMounted(async () => {
  const [v, kps, outs] = await Promise.all([
    getVideo(videoId),
    getKnowledgePoints(videoId),
    listOutputs(videoId),
  ])
  video.value = v
  knowledgePoints.value = kps
  outputs.value = outs

  // 同一类型可能有多版产出，接口按 id 倒序返回，只取最新一版
  const latest = new Map<OutputType, Output>()
  outs.forEach((o) => {
    if (!latest.has(o.outputType)) {
      latest.set(o.outputType, o)
    }
  })

  const loaded = await Promise.all([...latest.values()].map((o) => getOutput(o.id)))
  loaded.forEach((d) => {
    details.value[d.output.outputType] = d
  })

  const first = (['SUMMARY', 'CARDS', 'PPT'] as OutputType[]).find((t) => details.value[t])
  if (first) activeType.value = first
})

function parseJson<T>(raw?: string): T | null {
  if (!raw) return null
  try {
    return JSON.parse(raw) as T
  } catch {
    return null
  }
}

function seek(ms: number) {
  const el = videoEl.value
  if (!el) {
    ElMessage.info('该视频没有可播放文件（链接登记或尚未上传）')
    return
  }
  el.currentTime = ms / 1000
  el.play().catch(() => undefined)
}

function onTimeUpdate() {
  currentMs.value = Math.round((videoEl.value?.currentTime ?? 0) * 1000)
}

function onTrackClick(event: MouseEvent) {
  const el = event.currentTarget as HTMLElement
  const rect = el.getBoundingClientRect()
  const ratio = (event.clientX - rect.left) / rect.width
  seek(Math.round(ratio * durationMs.value))
}

function fmt(ms?: number) {
  if (ms === undefined || ms === null) return '--:--'
  const total = Math.floor(ms / 1000)
  return `${String(Math.floor(total / 60)).padStart(2, '0')}:${String(total % 60).padStart(2, '0')}`
}

function jumpToChapter(code?: string) {
  if (!code) return
  const kp = kpByCode.value.get(code)
  if (kp) seek(kp.startMs)
}

function exportSummary() {  const s = summaryContent.value
  if (!s) {
    ElMessage.warning('该视频还没有总结产出')
    return
  }
  const lines: string[] = []
  lines.push(`# ${video.value?.title ?? '课程总结'}`, '')
  lines.push('> 本文件由课镜 CourseLens 生成，内容为 AI 生成结果，请核对后使用。', '')
  if (s.oneLine) lines.push('## 一句话概括', '', s.oneLine, '')
  if (s.threeMinute?.length) {
    lines.push('## 三分钟要点', '')
    s.threeMinute.forEach((p) => lines.push(`- ${p}`))
    lines.push('')
  }
  s.chapters?.forEach((c) => {
    lines.push(`## ${c.code ? `${c.code} ` : ''}${c.title}`, '')
    c.points?.forEach((p) => lines.push(`- ${p}`))
    lines.push('')
  })
  lines.push('---', '', '## 来源清单', '')
  lines.push(`- 视频标题：${video.value?.title ?? '-'}`)
  lines.push(`- 时长：${fmt(video.value?.durationMs)}`)
  lines.push(`- 来源类型：${video.value?.sourceType === 'UPLOAD' ? '本地上传' : '链接登记'}`)
  lines.push(`- 生成模型：${summaryOutput.value?.modelName ?? '-'} ${summaryOutput.value?.modelVersion ?? ''}`)
  lines.push(`- 生成时间：${summaryOutput.value?.createdAt ?? '-'}`)
  lines.push('- AI 标识：AI 生成内容')

  const blob = new Blob([lines.join('\n')], { type: 'text/markdown;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `${video.value?.title ?? 'summary'}-总结.md`
  a.click()
  URL.revokeObjectURL(url)
  ElMessage.success('已导出 Markdown')
}

async function exportPptx() {
  const output = pptOutput.value
  if (!output?.filePath) {
    ElMessage.info('该课件的 pptx 还没有渲染完成')
    return
  }
  try {
    const blob = await downloadOutput(output.id)
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `${video.value?.title ?? 'slides'}.pptx`
    a.click()
    URL.revokeObjectURL(url)
    ElMessage.success('已下载 pptx')
  } catch {
    ElMessage.error('下载失败')
  }
}
</script>

<template>
  <div class="study">
    <div class="top">
      <!-- 播放器 -->
      <section class="player-panel">
        <video
          v-if="playUrl"
          ref="videoEl"
          class="player"
          :src="playUrl"
          controls
          preload="metadata"
          @timeupdate="onTimeUpdate"
        />
        <el-empty v-else description="该视频没有可播放文件（链接登记或尚未上传）" :image-size="90" />

        <div class="timeline" @click="onTrackClick">
          <div
            v-for="seg in timelineSegments"
            :key="seg.id"
            class="segment"
            :class="{ active: seg.id === activeKpId }"
            :style="{ left: seg.left + '%', width: seg.width + '%' }"
            :title="seg.title"
            @click.stop="seek(seg.startMs)"
          />
          <div class="cursor" :style="{ left: cursorLeft + '%' }" />
        </div>

        <div class="meta">
          <span class="title">{{ video?.title || '加载中…' }}</span>
          <span class="time mono">{{ fmt(currentMs) }} / {{ fmt(video?.durationMs) }}</span>
          <span class="dim">知识点 {{ knowledgePoints.length }}</span>
          <span class="dim">产出 {{ outputs.length }}</span>
        </div>
      </section>

      <!-- 知识点目录 -->
      <aside class="kp-panel">
        <div class="panel-head">
          <span>知识点目录</span>
          <span class="dim">{{ knowledgePoints.length }} 个</span>
        </div>
        <el-empty v-if="knowledgePoints.length === 0" description="尚未生成知识点" :image-size="70" />
        <div v-else class="kp-list">
          <div
            v-for="kp in knowledgePoints"
            :key="kp.id"
            class="kp-item"
            :class="{ active: kp.id === activeKpId, child: kp.level > 1 }"
            @click="seek(kp.startMs)"
          >
            <span class="kp-code">{{ kp.code }}</span>
            <span class="kp-title">{{ kp.title }}</span>
            <span class="kp-time mono">{{ fmt(kp.startMs) }}</span>
          </div>
        </div>
      </aside>
    </div>

    <!-- 三类产出 -->
    <section class="outputs">
      <el-tabs v-model="activeType" class="tabs">
        <el-tab-pane v-for="type in (['SUMMARY', 'CARDS', 'PPT'] as OutputType[])" :key="type" :name="type">
          <template #label>
            <span class="tab-label">
              {{ OUTPUT_LABEL[type] }}
              <el-tag v-if="details[type]" size="small" type="success" effect="plain">已生成</el-tag>
              <el-tag v-else size="small" type="info" effect="plain">未生成</el-tag>
            </span>
          </template>

          <!-- 空态 -->
          <el-empty
            v-if="!details[type]"
            :description="`该视频还没有${OUTPUT_LABEL[type]}`"
            :image-size="80"
          />

          <!-- 总结 -->
          <div v-else-if="type === 'SUMMARY'" class="summary">
            <div class="output-meta">
              <el-tag v-if="summaryOutput?.aiFlag" size="small" type="warning" effect="plain">
                AI 生成
              </el-tag>
              <span class="dim">v{{ summaryOutput?.version }} · {{ summaryOutput?.modelName }}</span>
              <el-button size="small" class="export" @click="exportSummary">导出 Markdown</el-button>
            </div>

            <div v-if="summaryContent?.oneLine" class="oneline">
              {{ summaryContent.oneLine }}
            </div>

            <div v-if="summaryContent?.threeMinute?.length" class="block">
              <div class="block-title">三分钟要点</div>
              <ol class="points">
                <li v-for="(p, i) in summaryContent.threeMinute" :key="i">{{ p }}</li>
              </ol>
            </div>

            <div v-if="summaryContent?.chapters?.length" class="block">
              <div class="block-title">分章总结</div>
              <div v-for="(c, i) in summaryContent.chapters" :key="i" class="chapter">
                <div class="chapter-head">
                  <span class="chapter-title">{{ c.code ? `${c.code} ` : '' }}{{ c.title }}</span>
                  <el-button
                    v-if="c.code && kpByCode.get(c.code)"
                    link
                    type="primary"
                    size="small"
                    @click="jumpToChapter(c.code)"
                  >
                    {{ fmt(kpByCode.get(c.code)?.startMs) }} 跳转
                  </el-button>
                </div>
                <ul class="points">
                  <li v-for="(p, j) in c.points || []" :key="j">{{ p }}</li>
                </ul>
              </div>
            </div>
          </div>

          <!-- 重点卡 -->
          <div v-else-if="type === 'CARDS'" class="cards">
            <div class="output-meta">
              <el-tag v-if="details.CARDS?.output.aiFlag" size="small" type="warning" effect="plain">
                AI 生成
              </el-tag>
              <span class="dim">共 {{ details.CARDS?.items.length || 0 }} 条</span>
            </div>

            <div v-for="group in cardGroups" :key="group.type" class="card-group">
              <div class="block-title">{{ group.label }} · {{ group.items.length }}</div>
              <div class="card-grid">
                <div v-for="item in group.items" :key="item.id" class="card">
                  <div class="card-head">
                    <span class="card-title">{{ item.title || group.label }}</span>
                    <el-button
                      v-if="item.startMs != null"
                      link
                      type="primary"
                      size="small"
                      @click="seek(item.startMs!)"
                    >
                      {{ fmt(item.startMs) }} 跳转
                    </el-button>
                  </div>
                  <div class="card-body">{{ item.content }}</div>
                  <div v-if="item.evidenceText" class="evidence">依据：{{ item.evidenceText }}</div>
                </div>
              </div>
            </div>
          </div>

          <!-- PPT -->
          <div v-else class="ppt">
            <div class="output-meta">
              <el-tag v-if="pptOutput?.aiFlag" size="small" type="warning" effect="plain">
                AI 生成
              </el-tag>
              <span class="dim">
                {{ pptContent?.title || '课件大纲' }} ·
                {{ pptContent?.pageCount || pptItems.length }} 页
                <template v-if="pptContent?.template"> · 模板 {{ pptContent.template }}</template>
              </span>
              <el-tag v-if="pptOutput?.filePath" size="small" type="success" effect="plain">
                可下载
              </el-tag>
              <el-tag v-else size="small" type="info" effect="plain">仅有大纲</el-tag>
              <el-button
                v-if="pptOutput?.filePath"
                size="small"
                type="primary"
                plain
                @click="exportPptx"
              >
                下载 PPTX
              </el-button>
            </div>

            <div v-if="pptSlides.length" class="slide-list">
              <div v-for="slide in pptSlides" :key="slide.page" class="slide-item">
                <div class="slide-page mono">P{{ slide.page }}</div>
                <div class="slide-main">
                  <div class="slide-title">{{ slide.title }}</div>
                  <ul v-if="slide.points.length" class="points">
                    <li v-for="(p, j) in slide.points" :key="j">{{ p }}</li>
                  </ul>
                  <div v-else-if="slide.content" class="slide-body">{{ slide.content }}</div>
                  <div v-if="slide.item?.evidenceText" class="evidence">
                    依据：{{ slide.item.evidenceText }}
                  </div>
                </div>
                <div class="slide-side">
                  <el-tag size="small" effect="plain">{{ slide.type }}</el-tag>
                  <el-button
                    v-if="slide.item?.startMs != null"
                    link
                    type="primary"
                    size="small"
                    @click="seek(slide.item!.startMs!)"
                  >
                    {{ fmt(slide.item.startMs) }}
                  </el-button>
                </div>
              </div>
            </div>

            <el-empty v-else description="PPT 大纲为空" :image-size="70" />
          </div>
        </el-tab-pane>
      </el-tabs>
    </section>
  </div>
</template>

<style scoped>
.study {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.top {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(280px, 1fr);
  gap: 16px;
}

.player-panel,
.kp-panel,
.outputs {
  background: #fff;
  border: 1px solid #eaeff5;
  border-radius: 10px;
  padding: 16px;
}

.player {
  width: 100%;
  max-height: 400px;
  background: #000;
  border-radius: 6px;
}

.timeline {
  position: relative;
  height: 26px;
  margin: 12px 0 6px;
  background: #f2f5fa;
  border-radius: 5px;
  cursor: pointer;
  overflow: hidden;
}

.segment {
  position: absolute;
  top: 4px;
  bottom: 4px;
  background: #c9dcff;
  border-radius: 3px;
  transition: background 0.2s ease;
}

.segment:hover {
  background: #9dc0ff;
}

.segment.active {
  background: #4c8dff;
}

.cursor {
  position: absolute;
  top: 0;
  bottom: 0;
  width: 2px;
  background: #e05656;
  transform: translateX(-1px);
  transition: left 0.15s linear;
}

.meta {
  display: flex;
  align-items: center;
  gap: 14px;
  font-size: 12px;
  color: #8a94a6;
}

.meta .title {
  flex: 1;
  min-width: 0;
  font-size: 14px;
  font-weight: 600;
  color: #26313f;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.mono {
  font-family: ui-monospace, SFMono-Regular, monospace;
}

.dim {
  color: #9aa5b5;
  font-size: 12px;
}

.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
  font-size: 14px;
  font-weight: 600;
}

.kp-list {
  max-height: 400px;
  overflow-y: auto;
}

.kp-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 6px;
  cursor: pointer;
  font-size: 13px;
}

.kp-item:hover {
  background: #f2f6fd;
}

.kp-item.active {
  background: #e8f1ff;
  color: #2f6fd0;
}

.kp-item.child {
  padding-left: 26px;
  color: #5b6779;
}

.kp-code {
  font-family: ui-monospace, monospace;
  font-size: 12px;
  color: #a3adbb;
}

.kp-title {
  flex: 1;
}

.kp-time {
  font-size: 12px;
  color: #a3adbb;
}

.tab-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.output-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 14px;
}

.export {
  margin-left: auto;
}

.oneline {
  padding: 12px 14px;
  border-left: 3px solid #4c8dff;
  background: #f6f9ff;
  border-radius: 4px;
  font-size: 14px;
  line-height: 1.7;
  color: #26313f;
}

.block {
  margin-top: 18px;
}

.block-title {
  font-size: 13px;
  font-weight: 600;
  color: #5b6779;
  margin-bottom: 8px;
}

.points {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.9;
  color: #3a4658;
}

.chapter {
  padding: 10px 0;
  border-bottom: 1px dashed #edf1f7;
}

.chapter:last-child {
  border-bottom: none;
}

.chapter-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.chapter-title {
  font-size: 13px;
  font-weight: 600;
  color: #26313f;
}

.card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(260px, 1fr));
  gap: 12px;
}

.card-group {
  margin-bottom: 18px;
}

.card {
  padding: 12px 14px;
  border: 1px solid #eef2f7;
  border-radius: 8px;
  background: #fcfdff;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.card-title {
  font-size: 13px;
  font-weight: 600;
  color: #26313f;
}

.card-body {
  margin-top: 6px;
  font-size: 13px;
  line-height: 1.7;
  color: #3a4658;
}

.evidence {
  margin-top: 8px;
  font-size: 12px;
  color: #9aa5b5;
  line-height: 1.6;
}

.slide-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.slide-item {
  display: flex;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid #eef2f7;
  border-radius: 8px;
}

.slide-page {
  width: 40px;
  flex-shrink: 0;
  font-size: 13px;
  font-weight: 600;
  color: #4c8dff;
}

.slide-main {
  flex: 1;
  min-width: 0;
}

.slide-title {
  font-size: 13px;
  font-weight: 600;
  color: #26313f;
}

.slide-body {
  margin-top: 4px;
  font-size: 13px;
  color: #3a4658;
}

.slide-side {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 6px;
  flex-shrink: 0;
}
</style>
