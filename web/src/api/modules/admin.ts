// 管理类接口:设置 / 用户 / 会话 / 审计 / 设备 / WoL / 远程访问 / 维护 / 配对。
import { api } from '../client'

export interface SettingsInfo {
  version: string
  serverName: string
  port: number
  host: string
  dataDir: string
  tokenSet: boolean
  libCount: number
  goos: string
  goarch: string
  ffmpeg: boolean
  vaultDir: string
  /** 每个参与保险箱的根(主根 + 各存储库的 .linNasVault);老服务端没有该字段。 */
  vaultRoots?: { id: string; name: string; dir: string; exists?: boolean }[]
  serverNow: number
  idleLockMinutes: number
  multiUser: boolean
  userCount: number
  trashRetentionDays: number
  /** 回收站容量上限(MB);0 = 不限制。老配置没有该字段时为 undefined。 */
  trashMaxMB?: number
  /** 回收站当前占用字节数(只读,用于在设置页显示「已用 / 上限」)。 */
  trashUsedBytes?: number
  transcodeCacheMB: number
  indexRefreshSeconds: number
  spaceWarnPercent: number
  spaceCriticalPercent: number
  spaceQuotaMB?: number
  spaceMaxFileMB?: number
  spaceRetentionDays?: number
  /** 全局单文件上传上限(MB);0 = 不限制。老配置没有该字段时为 undefined。 */
  maxFileMB?: number
  /** 全局访问口令最后一次被设置的时刻(Unix 秒);0 = 未知(老配置)。 */
  tokenSetAt?: number
  /** 全局访问口令的到期时刻(Unix 秒);0 = 未设口令或签发时刻未知。 */
  tokenExpiresAt?: number
  /** 全局访问口令是否已超过绝对寿命上限。 */
  tokenExpired?: boolean
  backupEnabled?: boolean
  backupTarget?: string
  backupIntervalHours?: number
  backupKeep?: number
  backupPasswordSet?: boolean
  /** 用户反馈 → GitHub Issues 通道配置(只读状态;Token 永不回传)。 */
  feedbackRepo?: string
  feedbackTokenSet?: boolean
  feedbackTokenSource?: 'env' | 'config' | 'builtin' | ''
  feedbackConfigured?: boolean
  /** 同时上传数(0 视为默认 3) */
  maxUploads?: number
  /** 同时下载数(0 视为默认 3) */
  maxDownloads?: number
  /** 上传限速 KB/s,0 = 不限 */
  uploadLimitKBps?: number
  /** 下载限速 KB/s,0 = 不限 */
  downloadLimitKBps?: number
  /** 有人正在播放/转码时自动把上传下载压到设定值的 30% */
  throttleDuringPlayback?: boolean
  index: { scanning?: boolean; lastScan?: number; fileCount?: number; stats?: Record<string, unknown> } | null
  vaultExists?: boolean
}

export interface UserItem {
  id: string
  username: string
  role: 'admin' | 'user' | 'viewer'
  createdAt: number
  disabled: boolean
  displayName?: string
  avatarVersion?: number
  avatarUrl?: string
  mustChangePassword?: boolean
}

export interface SessionItem {
  id: string
  userId: string
  username: string
  role: string
  ip: string
  created: number
  lastSeen: number
  current: boolean
}

export interface AuditEntry {
  time: number
  user: string
  ip: string
  action: string
  method: string
  path: string
  target: string
  status: number
}

export interface DeviceItem {
  /** 由服务端按 IP+UA 计算的稳定标识,用于改名 / 禁止 / 踢下线 */
  id: string
  ip: string
  ua: string
  /** 客户端上报的设备名(X-Device-Name);空则由 UA 推导 */
  name?: string
  /** 管理端设置的自定义名称 */
  alias?: string
  /** 是否已被禁止访问 */
  blocked?: boolean
  /** 最近 2 分钟内是否活跃 */
  online?: boolean
  first: number
  last: number
  count: number
}

export interface WolHost {
  id: string
  name: string
  mac: string
}

export interface RemoteInfo {
  port: number
  primaryUrl: string
  lanUrls: string[]
  tray: boolean
  trayEnabled: boolean
  autostart: boolean
  tailscale: {
    installed: boolean
    state: string
    ready: boolean
    version: string
    host: string
    dnsName: string
    tailnetName: string
    ips: string[]
    url: string
    dnsUrl: string
    serveOn: boolean
    serveUrl: string
    hint: string
    error: string
  }
}

export interface ServerTls {
  enabled: boolean
  port: number
  scheme: string
  hosts: string[]
  fingerprint: string
  fingerprintColon: string
  notAfter: string
}

export interface PairInfo {
  name: string
  version: string
  port: number
  ips: string[]
  urls: string[]
  token?: string
  uri: string
}

// ---- 设置 ----
export function settingsInfo(): Promise<SettingsInfo> {
  return api('/api/settings')
}

export function settingsUpdate(patch: Record<string, unknown>): Promise<{ ok: boolean }> {
  return api('/api/settings', { method: 'POST', body: patch })
}

export function serverTls(): Promise<ServerTls> {
  return api('/api/server/tls')
}

/** 信任自签证书的结果:Windows 本机可直接装库,其它平台回退为人工步骤。 */
export interface ServerTlsTrustResult {
  ok: boolean
  supported: boolean
  /** 实际写入的证书库(如 CurrentUser\\Root),仅 supported 时可能有。 */
  store?: string
  /** 服务端命令输出(certutil 等),仅 supported 时可能有。 */
  output?: string
  message: string
  /** 不支持自动安装时的手动操作步骤;缺失时前端用本地兜底步骤。 */
  steps?: string[]
}

/** 自签证书下载地址(公开接口,免登录,可直接 <a download> 下载)。 */
export function serverTlsCertUrl(): string {
  return '/api/server/tls/cert'
}

/** 让服务端把自签证书装进本机信任库(仅管理员)。 */
export function serverTlsTrust(): Promise<ServerTlsTrustResult> {
  return api('/api/server/tls/trust', { method: 'POST' })
}

// ---- 用户 ----
export function usersList(): Promise<UserItem[]> {
  return api('/api/users')
}

export function usersCreate(username: string, password: string, role: string): Promise<UserItem> {
  return api('/api/users', { method: 'POST', body: { username, password, role } })
}

export function usersDelete(id: string): Promise<unknown> {
  return api(`/api/users?id=${encodeURIComponent(id)}`, { method: 'DELETE' })
}

export function usersUpdate(id: string, patch: { role?: string; disabled?: boolean; password?: string }): Promise<unknown> {
  return api('/api/users/update', { method: 'POST', body: { id, ...patch } })
}

/** 修改当前登录用户自己的密码(需要原密码)。 */
export function changeOwnPassword(oldPassword: string, newPassword: string): Promise<{ ok: boolean }> {
  return api('/api/users/password', { method: 'POST', body: { oldPassword, newPassword } })
}

// ---- 会话 ----
export function sessionsList(): Promise<{ sessions: SessionItem[] }> {
  return api('/api/auth/sessions')
}

export function sessionRevoke(id: string): Promise<unknown> {
  return api('/api/auth/revoke', { method: 'POST', body: { id } })
}

// ---- 审计 ----
export function auditList(limit = 200): Promise<{ entries: AuditEntry[] } | AuditEntry[]> {
  return api(`/api/audit?limit=${limit}`)
}

// ---- 设备 ----
export function devicesList(): Promise<DeviceItem[]> {
  return api('/api/devices')
}

export function devicesClear(): Promise<{ ok: boolean }> {
  return api('/api/devices/clear', { method: 'POST' })
}

/** 修改设备别名 / 禁止状态(id 来自 devicesList)。 */
export function devicesUpdate(req: { id: string; alias: string; blocked: boolean }): Promise<{ ok: boolean }> {
  return api('/api/devices/update', { method: 'POST', body: req })
}

/** 踢下线:吊销该设备 IP 上的其它登录会话。 */
export function devicesKick(id: string): Promise<{ ok: boolean; revoked: number }> {
  return api('/api/devices/kick', { method: 'POST', body: { id } })
}

// ---- WoL ----
export function wolList(): Promise<{ hosts: WolHost[] }> {
  return api('/api/wol')
}

export function wolAdd(name: string, mac: string): Promise<unknown> {
  return api('/api/wol', { method: 'POST', body: { name, mac } })
}

export function wolDelete(id: string): Promise<unknown> {
  return api(`/api/wol?id=${encodeURIComponent(id)}`, { method: 'DELETE' })
}

export function wolSend(mac: string): Promise<{ ok: boolean }> {
  return api('/api/wol/send', { method: 'POST', body: { mac } })
}

// ---- 远程访问 ----
export function remoteInfo(): Promise<RemoteInfo> {
  return api('/api/remote')
}

export function remoteServe(on: boolean): Promise<unknown> {
  return api('/api/remote/serve', { method: 'POST', body: { on } })
}

// ---- 开机自启 ----
export interface AutostartInfo {
  supported: boolean
  enabled: boolean
  path?: string
  exe?: string
  target?: string
  stale?: boolean
  tray?: boolean
}

export function autostartInfo(): Promise<AutostartInfo> {
  return api('/api/autostart')
}

export function autostartSet(enable: boolean): Promise<AutostartInfo> {
  return api('/api/autostart', { method: 'POST', body: { enable } })
}

// ---- 维护 ----
export function maintenanceCleanup(): Promise<{ ok: boolean }> {
  return api('/api/maintenance/cleanup', { method: 'POST' })
}

// ---- 配对 ----
export function pairInfo(): Promise<PairInfo> {
  return api('/api/pair')
}
