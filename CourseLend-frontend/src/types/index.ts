/** 后端统一响应体 */
export interface ApiResult<T> {
  code: number
  msg: string
  data: T
}

/** 统一分页结构 */
export interface PageResult<T> {
  records: T[]
  total: number
  current: number
  size: number
}

export interface Video {
  id: number
  title: string
  sourceType: 'UPLOAD' | 'LINK'
  sourceUrl?: string
  filePath?: string
  audioPath?: string
  durationMs?: number
  format?: string
  hasAudio: boolean
  glossary?: string
  sizeBytes?: number
  status: 'REGISTERED' | 'READY' | 'INVALID'
  createdBy: number
  createdAt: string
}

export interface CopyrightRecord {
  id: number
  videoId: number
  licenseType: string
  licenseNote?: string
  evidencePath?: string
  confirmedBy: number
  confirmedAt: string
}

export type OutputType = 'SUMMARY' | 'CARDS' | 'PPT'

export type TaskStatus = 'PENDING' | 'RUNNING' | 'COMPLETED' | 'PARTIAL' | 'FAILED' | 'CANCELED'

export type StepStatus = 'PENDING' | 'RUNNING' | 'OK' | 'DEGRADED' | 'FAILED'

export interface Task {
  id: number
  videoId: number
  outputs: string
  status: TaskStatus
  currentStep?: string
  costCents: number
  startedAt?: string
  finishedAt?: string
  createdBy: number
  createdAt: string
}

export interface TaskStep {
  id: number
  taskId: number
  step: string
  status: StepStatus
  attempt: number
  outputRef?: string
  errorCode?: string
  errorMsg?: string
  startedAt?: string
  finishedAt?: string
}

export interface TaskDetail {
  task: Task
  video: Video | null
  steps: TaskStep[]
}

export interface KnowledgePoint {
  id: number
  videoId: number
  parentId?: number
  code: string
  level: number
  title: string
  summary?: string
  startMs: number
  endMs: number
  orderNo: number
  confidence?: number
}

export interface Output {
  id: number
  taskId: number
  videoId: number
  outputType: OutputType
  version: number
  status: 'OK' | 'DEGRADED' | 'FAILED'
  content?: string
  filePath?: string
  modelName?: string
  modelVersion?: string
  aiFlag: boolean
  createdAt: string
}

export interface OutputItem {
  id: number
  outputId: number
  knowledgePointId?: number
  sentenceId?: number
  itemType: 'POINT' | 'CARD' | 'TERM' | 'ERROR_POINT' | 'SLIDE'
  title?: string
  content: string
  startMs?: number
  endMs?: number
  evidenceText?: string
  pageNo?: number
  editedByUser: boolean
}

export interface OutputDetail {
  output: Output
  items: OutputItem[]
}

export type UserRole = 'ADMIN' | 'STUDENT'

export interface UserInfo {
  id: number
  username: string
  role: UserRole
}

export interface LoginResult {
  token: string
  id: number
  username: string
  role: UserRole
}

export interface StatsOverview {
  videoCount: number
  readyVideoCount: number
  taskCount: number
  taskByStatus: Record<string, number>
  outputCount: number
  itemCount: number
  knowledgePointCount: number
  llmCalls: number
  recentTasks: Task[]
  recentVideos: Video[]
}

export interface HealthInfo {
  status: string
  time: string
  database: string
  aiService: string
  aiFfmpeg?: boolean | null
  aiAsr?: boolean | null
  aiAsrModel?: string | null
}
