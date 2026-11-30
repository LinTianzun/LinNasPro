// 媒体库 / 搜索 / 播放进度 / 字幕接口(与 server/api_index.go、content.go、playback.go、subtitle.go 契约对应)。
import { api } from '../client'

export interface IndexHit {
  libId: string
  path: string
  name: string
  size: number
  modTime: number
  kind: string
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

export function mediaList(
  type: MediaType,
  opts: { lib?: string; sort?: 'name' | 'mtime' | 'size'; offset?: number; limit?: number } = {},
): Promise<IndexHit[]> {
  const p = new URLSearchParams({ type, ...(opts.lib ? { lib: opts.lib } : {}), ...(opts.sort ? { sort: opts.sort } : {}) })
  if (opts.offset !== undefined) p.set('offset', String(opts.offset))
  if (opts.limit !== undefined) p.set('limit', String(opts.limit))
  return api(`/api/media?${p.toString()}`)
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
  return api(`/api/subtitle?vpath=${encodeURIComponent(vpath)}`)
}
