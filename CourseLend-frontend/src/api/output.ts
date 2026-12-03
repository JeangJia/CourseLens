import { http } from './request'
import type { OutputDetail } from '@/types'

export function getOutput(id: number) {
  return http.get<OutputDetail>(`/outputs/${id}`)
}

/** 下载导出文件（当前为 .pptx） */
export function downloadOutput(id: number) {
  return http.get<Blob>(`/outputs/${id}/download`, { responseType: 'blob', timeout: 0 })
}
