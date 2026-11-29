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

export function ls(vpath: string): Promise<LsResult> {
  return api(`/api/ls?vpath=${encodeURIComponent(vpath)}`)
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

/** 单文件下载地址(dl=1 强制下载;含 token)。 */
export function rawDownloadUrl(vpath: string): string {
  return streamUrl(`/api/raw?vpath=${encodeURIComponent(vpath)}&dl=1`)
}

/** 在线预览地址(<video>/<img> src 用)。 */
export function rawUrl(vpath: string): string {
  return streamUrl(`/api/raw?vpath=${encodeURIComponent(vpath)}`)
}

/** 多选 / 文件夹 Zip 打包下载地址(服务端流式打包;含 token)。 */
export function zipUrl(vpaths: string[], name: string): string {
  const ps = vpaths.map((v) => `vpaths=${encodeURIComponent(v)}`).join('&')
  return streamUrl(`/api/zip?${ps}&name=${encodeURIComponent(name)}`)
}

/** 缩略图地址(P1 网格用图片/视频缩略图)。 */
export function thumbUrl(vpath: string, w = 320): string {
  return streamUrl(`/api/thumb?w=${w}&vpath=${encodeURIComponent(vpath)}`)
}

/** 切换「不在媒体库展示」:hidden=true 隐藏,hidden=false 恢复。 */
export function mediaHide(vpath: string, hidden: boolean): Promise<{ ok: boolean; hidden: boolean; mediaHide: string[] }> {
  return api('/api/libs/media-hide', { method: 'POST', body: { vpath, hidden } })
}
