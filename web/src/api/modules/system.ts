// 系统 / 存储库相关接口(P0 所需最小集)。
import { api, ApiError, authHeaders } from '../client'
import { Sha256 } from '../../lib/sha256'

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
  /** stable=正式版；beta=抢先版（包含 GitHub prerelease） */
  channel?: 'stable' | 'beta' | string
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
  /** verified=已验签；signed=发布提供 .sig（应用时校验）；unsigned=未配置发布公钥；missing=缺少 .sig；invalid=签名无效 */
  signatureState?: 'verified' | 'signed' | 'unsigned' | 'missing' | 'invalid' | string
  applySupported?: boolean
  canRollback?: boolean
  rollbackVersion?: string
  rollbackFile?: string
}

export type UpdateChannel = 'stable' | 'beta'

/** 检查服务端/Web 是否有新版本；refresh=true 时绕过服务端 GitHub 缓存；channel=beta 包含预发布。 */
export function serverUpdate(refresh = false, channel: UpdateChannel = 'stable'): Promise<ServerUpdateInfo> {
  const qs = new URLSearchParams()
  if (refresh) qs.set('refresh', '1')
  if (channel === 'beta') qs.set('channel', 'beta')
  const q = qs.toString()
  return api(`/api/app/server-version${q ? `?${q}` : ''}`, { noCache: true, timeoutMs: 45_000 })
}

export interface ServerUpdateApplyResult {
  ok: boolean
  restarting?: boolean
  message?: string
  signature?: string
  previousVersion?: string
  newVersion?: string
  version?: string
}

/** 让服务端校验并应用更新包（本机/GitHub）：写助手脚本 → 服务端退出 → 替换 exe 并重启。 */
export function applyServerUpdate(source: string, fileName: string): Promise<ServerUpdateApplyResult> {
  return api('/api/app/server/apply', {
    method: 'POST',
    body: { source, fileName },
    timeoutMs: 180_000,
  })
}

/** 回滚到应用更新前的上一版本并重启。 */
export function rollbackServerUpdate(): Promise<ServerUpdateApplyResult> {
  return api('/api/app/server/rollback', { method: 'POST', body: {}, timeoutMs: 30_000 })
}

export interface ServerCleanupResult {
  ok: boolean
  removed: string[]
  kept: { name: string; version: string; dir: string }[]
  freed: number
  message: string
}

/** 清理本机 release 目录中的旧版更新包（每个目录保留最新 2 个版本）。 */
export function cleanupServerReleases(): Promise<ServerCleanupResult> {
  return api('/api/app/server/cleanup', { method: 'POST', body: {}, timeoutMs: 60_000 })
}

export interface ServerUpdateDownload {
  blob: Blob
  fileName: string
  sha256: string
  bytes: number
  /** 为 true 时字节已边收边写入用户选择的文件（sink），调用方校验 SHA-256 后再 commitSink()。 */
  streamed?: boolean
}

/** 边下载边落盘的写入端（File System Access API）；提交前数据仅在临时文件里，abort 不会留下半成品。 */
export interface UpdateFileSink {
  write(chunk: Uint8Array): Promise<void>
  reset(): Promise<void>
  commit(): Promise<void>
  abort(): Promise<void>
}

/**
 * 在支持 File System Access API 的浏览器（Chromium / Edge）里让用户选择保存位置并返回流式写入端；
 * 不支持时返回 null，由调用方回退到 Blob 下载。用户取消选择时抛出 AbortError，调用方应静默处理。
 */
export async function pickUpdateFileSink(suggestedName: string): Promise<UpdateFileSink | null> {
  interface WritableLike {
    write(chunk: Uint8Array): Promise<void>
    truncate(size: number): Promise<void>
    seek(pos: number): Promise<void>
    close(): Promise<void>
    abort(): Promise<void>
  }
  interface HandleLike {
    createWritable(): Promise<WritableLike>
  }
  const picker = (window as unknown as { showSaveFilePicker?: (opts: unknown) => Promise<HandleLike> })
    .showSaveFilePicker
  if (typeof picker !== 'function') return null
  const handle = await picker({
    suggestedName,
    types: [{ description: 'LinNasPro 服务端更新包', accept: { 'application/octet-stream': ['.exe'] } }],
  })
  const writable = await handle.createWritable()
  return {
    async write(chunk: Uint8Array) {
      await writable.write(chunk)
    },
    async reset() {
      await writable.truncate(0)
      await writable.seek(0)
    },
    async commit() {
      await writable.close()
    },
    async abort() {
      try {
        await writable.abort()
      } catch {
        /* 写入端已关闭或已中止 */
      }
    },
  }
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
  // 边收边算 SHA-256，避免把整包再合并/拷贝一份去做 subtle.digest。
  const hasher = new Sha256()
  let loaded = 0
  if (res.body) {
    const reader = res.body.getReader()
    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      if (value && value.length > 0) {
        chunks.push(value)
        hasher.update(value)
        loaded += value.length
        onProgress?.(loaded, total)
      }
    }
  } else {
    const buf = new Uint8Array(await res.arrayBuffer())
    chunks.push(buf)
    hasher.update(buf)
    loaded = buf.length
    onProgress?.(loaded, total)
  }
  const sha256 = hasher.digestHex()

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
  // Blob 直接持有分块数组（浏览器按引用拼装，不复制整包）。
  const blob = new Blob(chunks as BlobPart[], { type: 'application/vnd.microsoft.portable-executable' })
  return { blob, fileName, sha256, bytes: loaded }
}

export interface DownloadSessionProgress {
  loaded: number
  total: number
  resumed: boolean
}

/**
 * 可暂停/继续的服务端更新包下载会话：
 * - 暂停时 abort 当前请求并保留已收字节；继续时带 Range: bytes=<loaded>- 请求，服务端返回 206 后追加；
 * - 若服务端忽略 Range 返回 200，则自动清空已收字节从头重下；
 * - 网络抖动时自动从断点重试 2 次（暂停/取消不重试）；
 * - 完成后合并字节、计算 SHA-256 并返回与 downloadServerUpdate 相同结构。
 */
export class ServerUpdateDownloadSession {
  private chunks: Uint8Array[] = []
  private loaded = 0
  private total = 0
  private paused = false
  private cancelled = false
  private running = false
  private abortCtrl: AbortController | null = null
  private fileName = 'linNasPro-server.exe'
  /** 增量摘要：随分片到达计算，完成后无需再合并整包。 */
  private hasher = new Sha256()
  /** 可选流式落盘写入端；为 null 时字节留在内存分块里，完成后交给 Blob。 */
  private sink: UpdateFileSink | null
  private sinkCommitted = false

  constructor(
    private readonly url: string,
    private readonly onProgress?: (loaded: number, total: number, resumed: boolean) => void,
    sink: UpdateFileSink | null = null,
  ) {
    this.sink = sink
  }

  /** 把流式写入端提交为正式文件（仅在 SHA-256 校验通过后调用）。 */
  async commitSink(): Promise<void> {
    if (!this.sink || this.sinkCommitted) return
    await this.sink.commit()
    this.sinkCommitted = true
  }

  /** 放弃流式写入端（校验失败、取消或异常时调用，不会留下半成品文件）。 */
  async abortSink(): Promise<void> {
    const sink = this.sink
    this.sink = null
    if (sink && !this.sinkCommitted) await sink.abort()
  }

  private async resetBuffer(): Promise<void> {
    this.chunks = []
    this.hasher = new Sha256()
    this.loaded = 0
    if (this.sink) await this.sink.reset()
  }

  get bytes(): number {
    return this.loaded
  }

  get totalBytes(): number {
    return this.total
  }

  get isPaused(): boolean {
    return this.paused
  }

  get isRunning(): boolean {
    return this.running
  }

  pause(): void {
    if (!this.running) return
    this.paused = true
    this.abortCtrl?.abort()
  }

  cancel(): void {
    this.cancelled = true
    this.paused = false
    this.abortCtrl?.abort()
    this.chunks = []
    this.hasher = new Sha256()
    this.loaded = 0
    this.total = 0
    void this.abortSink()
  }

  async start(): Promise<ServerUpdateDownload> {
    if (this.cancelled) throw new DOMException('Aborted', 'AbortError')
    if (this.running) throw new Error('下载已在进行中')
    this.paused = false
    let attempt = 0
    for (;;) {
      try {
        return await this.runOnce()
      } catch (e) {
        if (this.paused || this.cancelled) throw e
        // 非主动中断的网络错误：从已收字节处自动重试（最多 2 次）。
        if (!(e instanceof ApiError) || e.status !== 0 || attempt >= 2) throw e
        attempt++
        await new Promise((r) => setTimeout(r, 500 * attempt))
      }
    }
  }

  private async readErrorMessage(res: Response): Promise<string> {
    let msg = `下载更新包失败（HTTP ${res.status}）`
    try {
      const j = (await res.json()) as { error?: unknown }
      if (j && typeof j.error === 'string' && j.error) msg = j.error
    } catch {
      /* 非 JSON 错误体时使用默认文案 */
    }
    return msg
  }

  private async runOnce(): Promise<ServerUpdateDownload> {
    this.running = true
    const ctrl = new AbortController()
    this.abortCtrl = ctrl
    try {
      const headers: Record<string, string> = { ...authHeaders(), Accept: 'application/octet-stream' }
      const offset = this.loaded
      if (offset > 0) headers.Range = `bytes=${offset}-`
      let res: Response
      try {
        res = await fetch(this.url, { headers, signal: ctrl.signal })
      } catch (e) {
        if (e instanceof DOMException && e.name === 'AbortError') throw e
        throw new ApiError(0, '下载失败，请检查与服务端的连接')
      }
      if (res.status === 401) throw new ApiError(401, '登录状态已失效，请重新登录')
      if (res.status === 416 && offset > 0) {
        // 断点超出服务端文件范围（文件被替换等）：清空进度，交给上层提示重新下载。
        await this.resetBuffer()
        this.total = 0
        throw new ApiError(416, '续传断点已失效，请重新下载更新包')
      }
      if (!res.ok) throw new ApiError(res.status, await this.readErrorMessage(res))

      const resumed = offset > 0 && res.status === 206
      if (offset > 0 && res.status === 200) {
        // 服务端未支持 Range：丢弃已收字节，从头开始。
        await this.resetBuffer()
      }
      const clen = Number(res.headers.get('Content-Length') || 0)
      if (res.status === 206) {
        if (clen > 0) this.total = this.loaded + clen
      } else if (clen > 0) {
        this.total = clen
      }
      const cd = res.headers.get('Content-Disposition') || ''
      const m = /filename\*=UTF-8''([^;]+)/i.exec(cd)
      if (m) {
        try {
          this.fileName = decodeURIComponent(m[1])
        } catch {
          /* 保留默认文件名 */
        }
      }

      this.onProgress?.(this.loaded, this.total, resumed)
      if (res.body) {
        const reader = res.body.getReader()
        try {
          for (;;) {
            const { done, value } = await reader.read()
            if (done) break
            if (value && value.length > 0) {
              // 有流式写入端时边收边落盘，不在内存里保留整包字节。
              if (this.sink) await this.sink.write(value)
              else this.chunks.push(value)
              this.hasher.update(value)
              this.loaded += value.length
              this.onProgress?.(this.loaded, this.total, resumed)
            }
          }
        } catch (e) {
          if (e instanceof DOMException && e.name === 'AbortError') throw e
          throw new ApiError(0, '下载连接中断')
        }
      } else {
        const buf = new Uint8Array(await res.arrayBuffer())
        if (buf.length > 0) {
          if (this.sink) await this.sink.write(buf)
          else this.chunks.push(buf)
          this.hasher.update(buf)
          this.loaded += buf.length
          this.onProgress?.(this.loaded, this.total, resumed)
        }
      }

      const sha256 = this.hasher.digestHex()
      if (this.sink) {
        // 字节已经写入临时文件，等待上层校验 SHA-256 后 commitSink() 或 abortSink()。
        return { blob: new Blob([]), fileName: this.fileName, sha256, bytes: this.loaded, streamed: true }
      }
      // 分块直接交给 Blob（按引用拼装），不再合并复制一份整包字节。
      const blob = new Blob(this.chunks as BlobPart[], { type: 'application/vnd.microsoft.portable-executable' })
      return { blob, fileName: this.fileName, sha256, bytes: this.loaded }
    } finally {
      this.abortCtrl = null
      this.running = false
    }
  }
}
