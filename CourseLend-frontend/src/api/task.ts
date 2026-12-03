import { http } from './request'
import type { PageResult, Task, TaskDetail } from '@/types'

export interface TaskQuery {
  current?: number
  size?: number
  status?: string
}

export function pageTasks(params: TaskQuery = {}) {
  return http.get<PageResult<Task>>('/tasks', { params })
}

export function getTask(id: number) {
  return http.get<TaskDetail>(`/tasks/${id}`)
}

export interface CreateTaskPayload {
  videoId: number
  outputs: string[]
}

export function createTask(payload: CreateTaskPayload) {
  return http.post<TaskDetail>('/tasks', payload)
}

export function retryStep(taskId: number, step: string) {
  return http.post<TaskDetail>(`/tasks/${taskId}/steps/${step}/retry`)
}

export function cancelTask(taskId: number) {
  return http.post<TaskDetail>(`/tasks/${taskId}/cancel`)
}
