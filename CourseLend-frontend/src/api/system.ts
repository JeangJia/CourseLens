import { http } from './request'
import type { HealthInfo, StatsOverview } from '@/types'

export function getHealth() {
  return http.get<HealthInfo>('/system/health')
}

export function getStats() {
  return http.get<StatsOverview>('/system/stats')
}
