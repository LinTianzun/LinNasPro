// 系统 / 存储库相关接口(P0 所需最小集)。
import { api } from '../client'

export interface HealthInfo {
  ok: boolean
  version: string
  name: string
}

export interface AuthStatus {
  multiUser: boolean
  userCount: number
  idleLockMinutes: number
  version: string
}

export interface AuthMe {
  username: string
  role: string
  multiUser: boolean
  idleLockMinutes?: number
}

export interface Library {
  id: string
  name: string
  path: string
  enabled: boolean
  readOnly?: boolean
  exclude?: string[]
}

export function health(): Promise<HealthInfo> {
  return api('/api/health')
}

export function authStatus(): Promise<AuthStatus> {
  return api('/api/auth/status')
}

export function authMe(): Promise<AuthMe> {
  return api('/api/auth/me')
}

export function libs(): Promise<Library[]> {
  return api('/api/libs')
}

export function addLib(name: string, path: string): Promise<unknown> {
  return api('/api/libs', { method: 'POST', body: { name, path } })
}
