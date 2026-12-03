import { http } from './request'
import type { CopyrightRecord, KnowledgePoint, Output, PageResult, Video } from '@/types'

export interface VideoQuery {
  current?: number
  size?: number
  keyword?: string
}

export function pageVideos(params: VideoQuery = {}) {
  return http.get<PageResult<Video>>('/videos', { params })
}

export function getVideo(id: number) {
  return http.get<Video>(`/videos/${id}`)
}

export function uploadVideo(file: File, title?: string) {
  const form = new FormData()
  form.append('file', file)
  return http.post<Video>('/videos/upload', form, {
    params: { title },
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 0,
  })
}

export interface LinkPayload {
  title: string
  sourceUrl: string
  durationMs?: number
  licenseType: string
  licenseNote?: string
}

export function registerLink(payload: LinkPayload) {
  return http.post<Video>('/videos/link', payload)
}

export interface AuthorizationPayload {
  licenseType: string
  licenseNote?: string
  evidencePath?: string
}

export function authorizeVideo(videoId: number, payload: AuthorizationPayload) {
  return http.post<CopyrightRecord>(`/videos/${videoId}/authorization`, payload)
}

export function getAuthorization(videoId: number) {
  return http.get<CopyrightRecord | null>(`/videos/${videoId}/authorization`)
}

export function getKnowledgePoints(videoId: number) {
  return http.get<KnowledgePoint[]>(`/videos/${videoId}/knowledge-points`)
}

export function listOutputs(videoId: number) {
  return http.get<Output[]>(`/videos/${videoId}/outputs`)
}

/** 保存术语表；retranscribe=true 时会清空逐字稿并重跑任务 */
export function updateGlossary(videoId: number, glossary: string, retranscribe: boolean) {
  return http.put<Video>(`/videos/${videoId}/glossary`, { glossary, retranscribe })
}

/** 导入字幕（srt / vtt / txt），作为转写不可用时的降级通道 */
export function uploadTranscript(videoId: number, file: File) {
  const form = new FormData()
  form.append('file', file)
  return http.post<{ sentences: number }>(`/videos/${videoId}/transcript`, form, {
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 0,
  })
}
