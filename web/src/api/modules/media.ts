// 媒体库 / 搜索 / 播放进度 / 字幕接口(与 server/api_index.go、content.go、playback.go、subtitle.go 契约对应)。
import { api } from '../client'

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

export type MediaType = 'video' | 'image' | 'audio'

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
  opts: { sort?: SearchSort; order?: SearchOrder } = {},
): Promise<IndexHit[]> {
  const p = new URLSearchParams({ q, type })
  if (lib) p.set('lib', lib)
  if (limit) p.set('limit', String(limit))
  if (opts.sort) p.set('sort', opts.sort)
  if (opts.order) p.set('order', opts.order)
  return api(`/api/search?${p.toString()}`)
}

export function searchContent(q: string, lib = '', limit = 50): Promise<ContentSearchResp> {
  const p = new URLSearchParams({ q })
  if (lib) p.set('lib', lib)
  if (limit) p.set('limit', String(limit))
  return api(`/api/search/content?${p.toString()}`)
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
