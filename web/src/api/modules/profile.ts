// 个人中心:展示名与头像。头像字节由前端从存储库选图后裁剪生成。
import { api, streamUrl } from '../client'

export interface Profile {
  id: string
  username: string
  displayName: string
  role: string
  avatarUrl: string
  avatarVersion: number
  hasAvatar: boolean
  mustChangePassword: boolean
}

export function profileGet(): Promise<Profile> {
  return api('/api/auth/profile')
}

export function profileSetDisplayName(displayName: string): Promise<{ ok: boolean; displayName: string }> {
  return api('/api/auth/profile', { method: 'POST', body: { displayName } })
}

export function profileSetAvatar(blob: Blob, name: string): Promise<{ ok: boolean; avatarUrl: string; avatarVersion: number }> {
  const form = new FormData()
  form.append('file', blob, name)
  return api('/api/auth/avatar', { method: 'POST', rawBody: form })
}

export function profileResetAvatar(): Promise<{ ok: boolean; avatarUrl: string; avatarVersion: number }> {
  return api('/api/auth/avatar', { method: 'DELETE' })
}

/** <img src> 用:走 HttpOnly Cookie 鉴权,带版本破缓存。 */
export function avatarSrc(id: string, version: number): string {
  return streamUrl('/api/auth/avatar', { id, v: String(version) })
}
