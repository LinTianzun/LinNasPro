// 媒体库 / 搜索 / 播放进度 / 字幕接口(与 server/api_index.go、content.go、playback.go、subtitle.go 契约对应)。
import { api, streamUrl } from '../client'

export interface IndexHit {
  libId: string
  path: string
  name: string
  size: number
  modTime: number
  kind: string
  /** 拍摄时间(EXIF 优先,缺失回退修改时间),媒体库查询才有。 */
  takenTime?: number
}

export interface ContentSnippet {
  text: string
  start: number
  len: number
}

export interface ContentHit {
  libId: string
  path: string
  name: string
  size: number
  modTime: number
  snippets: ContentSnippet[]
}

export interface ContentSearchResp {
  hits: ContentHit[]
  total: number
  truncated: boolean
}

export interface PlaybackInfo {
  vpath: string
  position: number
  duration: number
  updated: number
  found: boolean
}

export interface SubTrack {
  label: string
  lang?: string
  name: string
  url: string
}

export type MediaType = 'video' | 'image' | 'audio' | 'doc'

/** 文档正文读取结果(/api/media/doc?vpath=)。 */
export interface DocChapter {
  title: string
  text: string
  /** 1=卷/部标题,2=章节标题,缺失视为未分类。 */
  level?: number
}
export interface DocRead {
  name: string
  format: string
  size: number
  modTime: number
  supported: boolean
  reason?: string
  truncated?: boolean
  text: string
  chapters?: DocChapter[]
  words: number
}

export function mediaDoc(vpath: string, opts?: { assets?: boolean }): Promise<DocRead> {
  const suffix = opts?.assets ? '&assets=1' : ''
  return api(`/api/media/doc?vpath=${encodeURIComponent(vpath)}${suffix}`)
}

/** EPUB 内嵌图片地址(<img src> 直链,鉴权走 HttpOnly 媒体 Cookie)。 */
export function docAssetUrl(vpath: string, id: string): string {
  return streamUrl(`/api/media/doc/asset?vpath=${encodeURIComponent(vpath)}&id=${encodeURIComponent(id)}`)
}

/** 文档 / 小说阅读进度(跨设备同步,按账号隔离,at 为客户端毫秒时间戳)。 */
export interface DocProgress {
  vpath: string
  chapter: number
  para: number
  page: number
  pct: number
  chapterTitle?: string
  mode?: string
  /** 最后写入端:web 的 page 为全文页码;android 的 page/para 为章内位置,跨端按 pct 换算。 */
  platform?: 'web' | 'android' | ''
  words?: number
  chapterCount?: number
  at: number
  updated?: number
}

export function docProgressGet(vpath: string): Promise<{ found: boolean; progress?: DocProgress }> {
  return api(`/api/doc/progress?vpath=${encodeURIComponent(vpath)}`, { timeoutMs: 8000 })
}

export function docProgressList(): Promise<{ items: DocProgress[] }> {
  return api('/api/doc/progress', { timeoutMs: 8000, noCache: true })
}

export function docProgressSet(progress: DocProgress): Promise<{ ok: boolean; accepted: boolean; progress: DocProgress }> {
  return api('/api/doc/progress', { method: 'POST', body: progress, timeoutMs: 8000 })
}

/** 跨设备同步的文档书签(删除墓碑 deleted=true 也会随快照返回)。 */
export interface DocSavedBookmark {
  id: string
  vpath: string
  name?: string
  page?: number
  pct?: number
  chapter?: number
  para?: number
  chapterTitle?: string
  snippet?: string
  platform?: 'web' | 'android' | ''
  at: number
  deleted?: boolean
}

export interface DocSavedListItem {
  path: string
  name?: string
  size?: number
  modTime?: number
  page?: number
  pct?: number
  at: number
}

export interface DocSavedList {
  id: string
  name?: string
  createdAt?: number
  updatedAt: number
  deleted?: boolean
  items?: DocSavedListItem[]
}

export interface DocSavedState {
  bookmarks: DocSavedBookmark[]
  booklists: DocSavedList[]
}

export function docSavedGet(): Promise<DocSavedState> {
  return api('/api/doc/saved', { timeoutMs: 8000, noCache: true })
}

export function docSavedSync(patch: Partial<DocSavedState>): Promise<DocSavedState> {
  return api('/api/doc/saved', { method: 'POST', body: patch, timeoutMs: 8000 })
}

export interface MediaListOptions {
  lib?: string
  sort?: 'taken' | 'mtime' | 'name' | 'size'
  order?: 'asc' | 'desc'
  /** 虚拟路径前缀(相册下钻,含子目录)。 */
  prefix?: string
  /** taken_time >= from(unix 秒)。 */
  from?: number
  /** taken_time <= to(unix 秒)。 */
  to?: number
  minSizeMB?: number
  /** 扩展名精确筛选(如 pdf / epub / md,文档库格式筛选)。 */
  ext?: string
  offset?: number
  limit?: number
}

export interface MediaYearCount {
  year: string
  count: number
}

export interface MediaMonthCount {
  year: string
  month: number
  count: number
}

export interface MediaAlbum {
  libId: string
  path: string
  name: string
  count: number
  cover?: string
  latest?: number
}

export interface MediaStats {
  total: number
  years: MediaYearCount[]
  months: MediaMonthCount[]
  albums: MediaAlbum[]
}

export function mediaList(type: MediaType, opts: MediaListOptions = {}): Promise<IndexHit[]> {
  const p = new URLSearchParams({ type })
  if (opts.lib) p.set('lib', opts.lib)
  if (opts.sort) p.set('sort', opts.sort)
  if (opts.order) p.set('order', opts.order)
  if (opts.prefix) p.set('prefix', opts.prefix)
  if (opts.from) p.set('from', String(opts.from))
  if (opts.to) p.set('to', String(opts.to))
  if (opts.minSizeMB) p.set('minSizeMB', String(opts.minSizeMB))
  if (opts.ext) p.set('ext', opts.ext)
  if (opts.offset !== undefined) p.set('offset', String(opts.offset))
  if (opts.limit !== undefined) p.set('limit', String(opts.limit))
  return api(`/api/media?${p.toString()}`)
}

/** 媒体库统计:年份 / 月份分布与自动相册(库根下一级目录)。 */
export function mediaStats(type: MediaType, opts: { lib?: string; prefix?: string } = {}): Promise<MediaStats> {
  const p = new URLSearchParams({ type })
  if (opts.lib) p.set('lib', opts.lib)
  if (opts.prefix) p.set('prefix', opts.prefix)
  return api(`/api/media/stats?${p.toString()}`)
}

export type SearchType = 'file' | 'dir' | 'all'
export type SearchSort = 'name' | 'mtime' | 'size'
export type SearchOrder = 'asc' | 'desc'

export function search(
  q: string,
  lib = '',
  type: SearchType = 'file',
  limit = 200,
  opts: { sort?: SearchSort; order?: SearchOrder; signal?: AbortSignal } = {},
): Promise<IndexHit[]> {
  const p = new URLSearchParams({ q, type })
  if (lib) p.set('lib', lib)
  if (limit) p.set('limit', String(limit))
  if (opts.sort) p.set('sort', opts.sort)
  if (opts.order) p.set('order', opts.order)
  return api(`/api/search?${p.toString()}`, { signal: opts.signal })
}

export function searchContent(q: string, lib = '', limit = 50, signal?: AbortSignal): Promise<ContentSearchResp> {
  const p = new URLSearchParams({ q })
  if (lib) p.set('lib', lib)
  if (limit) p.set('limit', String(limit))
  return api(`/api/search/content?${p.toString()}`, { signal })
}

export function playbackGet(vpath: string): Promise<PlaybackInfo> {
  return api(`/api/playback?vpath=${encodeURIComponent(vpath)}`)
}

export function playbackSet(vpath: string, position: number, duration: number): Promise<PlaybackInfo & { ok: boolean }> {
  return api('/api/playback', { method: 'POST', body: { vpath, position, duration } })
}

export function playbackRecent(limit = 20): Promise<{ items: PlaybackInfo[] }> {
  return api(`/api/playback/recent?limit=${limit}`)
}

export function subtitleList(vpath: string): Promise<SubTrack[]> {
  // embedded=1:一并列出容器内嵌软字幕轨(mkv/mp4 等),由服务端 ffprobe 探测;
  // Android 暂不传(它直接播原文件、内嵌字幕原生渲染,避免与 VTT 轨叠加重复)。
  return api(`/api/subtitle?vpath=${encodeURIComponent(vpath)}&embedded=1`)
}
