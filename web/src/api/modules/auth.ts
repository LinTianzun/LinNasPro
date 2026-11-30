// 登录 / 会话接口。
import { api } from '../client'

export interface LoginResult {
  token: string
  username: string
  role: string
  mustChangePassword?: boolean
}

export function login(username: string, password: string): Promise<LoginResult> {
  return api('/api/auth/login', { method: 'POST', body: { username, password } })
}

export function logout(): Promise<{ ok: boolean }> {
  return api('/api/auth/logout', { method: 'POST' })
}
