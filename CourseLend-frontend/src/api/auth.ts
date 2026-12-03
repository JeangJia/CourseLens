import { http } from './request'
import type { LoginResult, UserInfo } from '@/types'

export interface LoginPayload {
  username: string
  password: string
}

export function login(payload: LoginPayload) {
  return http.post<LoginResult>('/auth/login', payload)
}

export function getMe() {
  return http.get<UserInfo>('/auth/me')
}
