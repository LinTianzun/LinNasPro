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
  mustChangePassword?: boolean
  displayName?: string
  avatarUrl?: string
  avatarVersion?: number
}

// ---- 首次启动向导 ----
export interface SetupStep {
  done: boolean
  hint?: string
}

export interface SetupStatus {
  needsSetup: boolean
  done: boolean
  /** 是否仍在使用默认 admin/admin 密码 */
  defaultAdmin: boolean
  steps: Record<'library' | 'account' | 'phone', SetupStep>
}

export function setupStatus(): Promise<SetupStatus> {
  return api('/api/setup/status')
}

export function completeSetup(): Promise<{ ok: boolean; status: SetupStatus }> {
  return api('/api/setup/complete', { method: 'POST' })
}

// ---- 通知中心 ----
export interface NotificationItem {
  id: string
  type: 'disk' | 'index' | 'backup' | 'upload' | 'system'
  level: 'info' | 'warn' | 'error' | 'success'
  title: string
  detail?: string
  time: number
  link?: string
  acked?: boolean
  active: boolean
}

export interface NotificationsResp {
  items: NotificationItem[]
  unread: number
  generatedAt: number
}

export function notifications(signal?: AbortSignal): Promise<NotificationsResp> {
  return api('/api/notifications', { signal })
}

/** 标记告警为已读(all=true 标记全部)。 */
export function ackAlerts(all = true, ids: string[] = []): Promise<{ acked: number; unread: number }> {
  return api('/api/alerts/ack', { method: 'POST', body: { all, ids } })
}

export interface Library {
  id: string
  name: string
  path: string
  enabled: boolean
  readOnly?: boolean
  exclude?: string[]
  /** 「不在媒体库展示」的路径:相对库根、正斜杠(文件或目录)。仍索引、可在浏览/搜索访问。 */
  mediaHide?: string[]
}

export function health(signal?: AbortSignal): Promise<HealthInfo> {
  return api('/api/health', { signal })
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

/** 修改存储库名称/路径等(仅改名时也要回传 readOnly/enabled,避免被重置)。 */
export function updateLib(
  id: string,
  patch: Partial<Pick<Library, 'name' | 'path' | 'readOnly' | 'enabled' | 'exclude' | 'mediaHide'>>,
): Promise<Library> {
  return api('/api/libs/update', { method: 'POST', body: { id, ...patch } })
}

/** 移除存储库(仅取消注册,不删除磁盘文件)。 */
export function removeLib(id: string): Promise<{ ok: boolean }> {
  return api(`/api/libs?id=${encodeURIComponent(id)}`, { method: 'DELETE' })
}

// ---- 手机连接:Windows 移动热点(仅管理员 / 单机) ----
export interface HotspotStatus {
  supported: boolean
  running: boolean
  capability?: string
  state?: string
  ssid?: string
  password?: string
  band?: string
  auth?: string
  maxClients?: number
  clients?: number
  reason?: string
  error?: string
  result?: string
  configure?: string
}

export function hotspotStatus(): Promise<HotspotStatus> {
  return api('/api/hotspot')
}

export function hotspotAction(action: 'start' | 'stop', ssid?: string, password?: string): Promise<HotspotStatus> {
  return api('/api/hotspot', { method: 'POST', body: { action, ssid, password } })
}

export function openSystemSettings(target: 'mobilehotspot' | 'wifi' | 'network'): Promise<unknown> {
  return api('/api/system/open', { method: 'POST', body: { target } })
}

/** Wi-Fi 扫码加入文本 → 二维码 PNG(含 token)。 */
export function wifiQrUrl(text: string, size = 240): string {
  return `/api/qr?text=${encodeURIComponent(text)}&size=${size}`
}

/** 已发布 Android 客户端版本(`GET /api/app/version`);服务端未放 APK 时抛错。 */
export interface AppVersionResp {
  versionName: string
  versionCode: number
  url: string
  notes: string
}

export function appVersion(): Promise<AppVersionResp> {
  return api('/api/app/version')
}
