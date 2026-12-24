// 系统 / 存储库相关接口(P0 所需最小集)。
import { api, ApiError, authHeaders } from '../client'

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

// ---- 服务端 / Web 管理端更新检测（本地 release 优先，GitHub Release 兜底） ----
export interface ServerUpdateInfo {
  currentVersion: string
  latestVersion: string
  hasUpdate: boolean
  /** local=本机 release 目录；github=GitHub 最新 Release；none=未发现可用更新源 */
  source: 'local' | 'github' | 'none' | string
  downloadUrl?: string
  fileName?: string
  sha256?: string
  size?: number
  notes?: string
  publishedAt?: string
  htmlUrl?: string
  repo?: string
  message?: string
  checkedAt?: number
}

/** 检查服务端/Web 是否有新版本；refresh=true 时绕过服务端 GitHub 缓存。 */
export function serverUpdate(refresh = false): Promise<ServerUpdateInfo> {
  return api(`/api/app/server-version${refresh ? '?refresh=1' : ''}`, { noCache: true, timeoutMs: 45_000 })
}

export interface ServerUpdateDownload {
  blob: Blob
  fileName: string
  sha256: string
  bytes: number
}

/**
 * 下载新版服务端 exe（带流式进度，令牌走 X-Token 头）。
 * 返回的 sha256 由浏览器计算，调用方与清单里的 sha256 比对通过后再落盘保存。
 */
export async function downloadServerUpdate(
  url: string,
  onProgress?: (loaded: number, total: number) => void,
  signal?: AbortSignal,
): Promise<ServerUpdateDownload> {
  let res: Response
  try {
    res = await fetch(url, {
      headers: { ...authHeaders(), Accept: 'application/octet-stream' },
      signal,
    })
  } catch (e) {
    if (e instanceof DOMException && e.name === 'AbortError') throw e
    throw new ApiError(0, '下载失败，请检查与服务端的连接')
  }
  if (res.status === 401) throw new ApiError(401, '登录状态已失效，请重新登录')
  if (!res.ok) {
    let msg = `下载更新包失败（HTTP ${res.status}）`
    try {
      const j = (await res.json()) as { error?: unknown }
      if (j && typeof j.error === 'string' && j.error) msg = j.error
    } catch {
      /* 非 JSON 错误体时使用默认文案 */
    }
    throw new ApiError(res.status, msg)
  }

  const total = Number(res.headers.get('Content-Length') || 0)
  const chunks: Uint8Array[] = []
  let loaded = 0
  if (res.body) {
    const reader = res.body.getReader()
    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      if (value && value.length > 0) {
        chunks.push(value)
        loaded += value.length
        onProgress?.(loaded, total)
      }
    }
  } else {
    const buf = new Uint8Array(await res.arrayBuffer())
    chunks.push(buf)
    loaded = buf.length
    onProgress?.(loaded, total)
  }
  const merged = new Uint8Array(loaded)
  let offset = 0
  for (const c of chunks) {
    merged.set(c, offset)
    offset += c.length
  }

  let sha256 = ''
  try {
    if (globalThis.crypto?.subtle) {
      const digest = await crypto.subtle.digest('SHA-256', merged)
      sha256 = Array.from(new Uint8Array(digest))
        .map((b) => b.toString(16).padStart(2, '0'))
        .join('')
    }
  } catch {
    /* 非安全上下文没有 subtle 时留空，由调用方在清单有校验值时拦下 */
  }

  let fileName = 'linNasPro-server.exe'
  const cd = res.headers.get('Content-Disposition') || ''
  const m = /filename\*=UTF-8''([^;]+)/i.exec(cd)
  if (m) {
    try {
      fileName = decodeURIComponent(m[1])
    } catch {
      /* 保留默认文件名 */
    }
  }
  const blob = new Blob([merged], { type: 'application/vnd.microsoft.portable-executable' })
  return { blob, fileName, sha256, bytes: loaded }
}
