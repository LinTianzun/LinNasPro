// 文件 / 目录操作接口(与 server/api.go、fsops.go 契约对应)。
import { api, streamUrl } from '../client'

export interface LsEntry {
  name: string
  isDir: boolean
  size: number
  modTime: number
  mediaHidden?: boolean
}

export interface LsResult {
  lib: { id: string; name: string; path: string; readOnly?: boolean }
  path: string
  exists: boolean
  entries: LsEntry[]
  /** 过滤后的条目总数;entries 少于 total 说明还有下一页 */
  total?: number
  offset?: number
  limit?: number
}

export interface FsOpError {
  path: string
  msg: string
}

export interface FsOpResult {
  ok: boolean
  count: number
  errors: FsOpError[]
}

export interface InfoResult {
  name: string
  path: string
  isDir: boolean
  size: number
  modTime: number
  ext?: string
  kind?: string
  files?: number
  dirs?: number
  totalBytes?: number
  width?: number
  height?: number
  duration?: number
  bitRate?: number
  videoCodec?: string
  audioCodec?: string
  fps?: string
  /** 照片 EXIF(仅图片;缺失时字段为空)。 */
  shotTime?: number
  camera?: string
  lens?: string
  iso?: number
  fNumber?: string
  exposure?: string
  focalLength?: string
}

export interface DirEntry {
  name: string
  path: string
}

export interface FsDrive {
  /** 盘符根路径,如 "C:\" */
  letter: string
  name?: string
  type?: string
  freeMB?: number
  totalMB?: number
}

export interface FsDirsResult {
  path: string
  parent: string
  dirs: DirEntry[]
  drives?: FsDrive[]
}

/**
 * 列目录。超大目录可以只取一页:服务端返回 total,拿到的条目数小于 total
 * 说明还有下一页(`offset` 再取)。不传分页参数时服务端返回全量,行为与旧版一致。
 */
export function ls(vpath: string, opts: { offset?: number; limit?: number } = {}): Promise<LsResult> {
  const p = new URLSearchParams({ vpath })
  if (opts.limit !== undefined) p.set('limit', String(opts.limit))
  if (opts.offset !== undefined) p.set('offset', String(opts.offset))
  // 目录内容变化(上传/外部改动/删除)频繁，不能复用 1.2s 的 GET 缓存。
  return api(`/api/ls?${p.toString()}`, { noCache: true })
}

export function mkdir(vpath: string): Promise<{ vpath: string }> {
  return api('/api/mkdir', { method: 'POST', body: { vpath } })
}

export function rename(vpath: string, newName: string): Promise<{ vpath: string }> {
  return api('/api/rename', { method: 'POST', body: { vpath, newName } })
}

export function remove(vpath: string, recursive = true): Promise<{ ok: boolean }> {
  return api('/api/delete', { method: 'POST', body: { vpath, recursive } })
}

export function move(vpaths: string[], dest: string): Promise<FsOpResult> {
  return api('/api/move', { method: 'POST', body: { vpaths, dest } })
}

export function copy(vpaths: string[], dest: string): Promise<FsOpResult> {
  return api('/api/copy', { method: 'POST', body: { vpaths, dest } })
}

export function info(vpath: string): Promise<InfoResult> {
  return api(`/api/info?vpath=${encodeURIComponent(vpath)}`)
}

export function fsDirs(path: string): Promise<FsDirsResult> {
  const q = path ? `?path=${encodeURIComponent(path)}` : ''
  return api(`/api/fs/dirs${q}`)
}

export function dirSize(vpath: string): Promise<{ size: number; files?: number; dirs?: number }> {
  return api(`/api/size?vpath=${encodeURIComponent(vpath)}`)
}

/** 单文件下载地址(dl=1 强制下载;鉴权走 HttpOnly Cookie,URL 不带 token)。 */
export function rawDownloadUrl(vpath: string): string {
  return streamUrl(`/api/raw?vpath=${encodeURIComponent(vpath)}&dl=1`)
}

/** 在线预览地址(<video>/<img> src 用)。 */
export function rawUrl(vpath: string): string {
  return streamUrl(`/api/raw?vpath=${encodeURIComponent(vpath)}`)
}

/** 多选 / 文件夹 Zip 打包下载地址(服务端流式打包;鉴权走 HttpOnly Cookie)。 */
export function zipUrl(vpaths: string[], name: string): string {
  const ps = vpaths.map((v) => `vpaths=${encodeURIComponent(v)}`).join('&')
  return streamUrl(`/api/zip?${ps}&name=${encodeURIComponent(name)}`)
}

/** 缩略图地址(P1 网格用图片/视频缩略图)。 */
export function thumbUrl(vpath: string, w = 320): string {
  return streamUrl(`/api/thumb?w=${w}&vpath=${encodeURIComponent(vpath)}`)
}

/**
 * R20:视频在指定时间点的预览画面地址(<img src> 用)。
 * 与 thumbUrl 一样走 HttpOnly Cookie 鉴权;服务端无 ffmpeg / 非视频 / 解码失败时返回
 * 503/415/404,调用方用 img.onerror 静默降级为「仅时间文字」。
 */
export function frameUrl(vpath: string, t: number, w = 200): string {
  const q = new URLSearchParams({
    vpath,
    t: String(t),
    w: String(w),
  })
  return streamUrl(`/api/video/frame?${q.toString()}`)
}

/** 切换「不在媒体库展示」:hidden=true 隐藏,hidden=false 恢复。 */
export function mediaHide(vpath: string, hidden: boolean): Promise<{ ok: boolean; hidden: boolean; mediaHide: string[] }> {
  return api('/api/libs/media-hide', { method: 'POST', body: { vpath, hidden } })
}

// ---------- 归档预览 / 安全解压(ZIP / TAR / TAR.GZ / TGZ / GZ) ----------

export interface ZipEntry {
  /** 归档内完整路径;目录以 "/" 结尾,用于提交选择。 */
  name: string
  /** 当前目录下的显示名。 */
  rel: string
  isDir: boolean
  size: number
  modTime: number
  unsafe?: boolean
  symlink?: boolean
  encrypted?: boolean
  unsupported?: boolean
}

export interface ZipPreviewResult {
  name: string
  size: number
  dir: string
  entries: ZipEntry[]
  total: number
  files: number
  totalSize: number
  truncated: boolean
}

export interface ZipExtractStart {
  id: string
  dest: string
  total: number
  bytesTotal: number
  skipped?: string[]
  /** 重试发起时服务端回填:任务状态与累计重试次数。 */
  state?: string
  retries?: number
}

export interface ZipExtractStatus {
  id: string
  state: 'running' | 'done' | 'error' | 'canceled'
  total: number
  done: number
  bytesTotal: number
  bytesDone: number
  current: string
  error?: string
  skipped?: string[]
  dest: string
  /** 已重试次数与服务端上限(失败后用于展示「重试」)。 */
  retries?: number
  maxRetries?: number
}

export function zipList(vpath: string, dir = ''): Promise<ZipPreviewResult> {
  const q = `vpath=${encodeURIComponent(vpath)}${dir ? `&dir=${encodeURIComponent(dir)}` : ''}`
  return api(`/api/zip/list?${q}`)
}

export interface ZipExtractRequest {
  vpath?: string
  dest?: string
  subdir?: string
  entries?: string[]
  mode?: 'rename' | 'skip' | 'overwrite'
  /** 传入失败任务 id 即重试:其余参数沿用原任务,服务端复用同一任务 id。 */
  retryOf?: string
}

export function zipExtract(req: ZipExtractRequest): Promise<ZipExtractStart> {
  return api('/api/zip/extract', { method: 'POST', body: req })
}

export function zipExtractStatus(id: string): Promise<ZipExtractStatus> {
  return api(`/api/zip/extract/status?id=${encodeURIComponent(id)}`)
}

export function zipExtractCancel(id: string): Promise<{ ok: boolean }> {
  return api('/api/zip/extract/cancel', { method: 'POST', body: { id } })
}

// 跨库「按类型」列表:检索服务端索引,后端已按媒体库口径排除 MediaHide 内容。
export interface KindHit {
  libId: string
  libName: string
  vpath: string
  name: string
  size: number
  modTime: number
  kind: string
  dir: string
}

export interface KindResult {
  items: KindHit[]
  total: number
  limit: number
  offset: number
  kind: string
}

/** 左栏徽标计数聚合:一次请求拿到 6 类文件数 + 收藏/合集/分享/回收站数量。 */
export interface CountsResult {
  kinds: Record<string, number>
  favorites: number
  collections: number
  shares: number
  trash: number
  files: number
  /** 回收站保留天数;0 = 不自动清理。旧服务端可能缺这个字段,前端按缺省处理。 */
  trashRetentionDays?: number
  /** 回收站容量上限(MB);0 = 不限制。 */
  trashMaxMB?: number
}

export function counts(): Promise<CountsResult> {
  return api('/api/counts')
}

export function filesByKind(
  kind: string,
  opts: { lib?: string; limit?: number; offset?: number } = {},
): Promise<KindResult> {
  const q = new URLSearchParams({ kind })
  if (opts.lib) q.set('lib', opts.lib)
  if (opts.limit) q.set('limit', String(opts.limit))
  if (opts.offset) q.set('offset', String(opts.offset))
  return api(`/api/files/by-kind?${q.toString()}`)
}
