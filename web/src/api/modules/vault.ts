// 隐私保险箱接口(与 server/vault.go 契约对应)。
// 会话令牌 vt 由 unlock 返回,后续请求带在 X-Vault-Token 头或 ?vt= 参数。
import { api, streamUrl } from '../client'

export interface VaultStatus {
  exists: boolean
  unlocked: boolean
}

export interface VaultEntry {
  name: string
  path: string // 相对保险箱根,/ 分隔
  size: number
  modTime: number
  isDir: boolean
  encrypted?: boolean
}

export interface VaultMigratePlan {
  confirm: false
  files: number
  bytes: number
  plaintext: number
  legacyContainers: number
}

export interface VaultMigrateResult {
  confirm: true
  ok: boolean
  migrated: number
  failed: number
  errors: string[]
}

export interface VaultInfo {
  name: string
  path: string
  size: number
  modTime: number
  isDir: boolean
  encrypted: boolean
  kind: string
  fileCount?: number
}

/** 保险箱「我的系列」:按账号保存在服务端,只存元数据(名称 + 保险箱内路径)。 */
export interface VaultSeriesItem {
  id: string
  name: string
  createdAt: number
  updatedAt: number
  paths: string[]
}

export interface VaultOpResult {
  ok: boolean
  count: number
  errors: string[]
}

export function vaultStatus(): Promise<VaultStatus> {
  return api('/api/vault/status')
}

export function vaultSetup(password: string): Promise<{ ok: boolean }> {
  return api('/api/vault/setup', { method: 'POST', body: { password } })
}

export function vaultChangePassword(oldPw: string, newPw: string): Promise<{ ok: boolean }> {
  return api('/api/vault/password', { method: 'POST', body: { oldPassword: oldPw, newPassword: newPw } })
}

export function vaultUnlock(password: string): Promise<{ token: string; expires: number }> {
  return api('/api/vault/unlock', { method: 'POST', body: { password } })
}

export function vaultLock(): Promise<{ ok: boolean }> {
  return api('/api/vault/lock', { method: 'POST' })
}

// ---- 我的系列(需要解锁令牌 vt) ----

export function vaultSeriesList(vt: string): Promise<{ items: VaultSeriesItem[] }> {
  return api(withVt('/api/vault/series', vt))
}

export function vaultSeriesCreate(vt: string, name: string): Promise<VaultSeriesItem> {
  return api(withVt('/api/vault/series', vt), { method: 'POST', body: { name } })
}

export function vaultSeriesRename(vt: string, id: string, name: string): Promise<VaultSeriesItem> {
  return api(withVt('/api/vault/series/update', vt), { method: 'POST', body: { id, name } })
}

export function vaultSeriesDelete(vt: string, id: string): Promise<{ ok: boolean }> {
  return api(withVt('/api/vault/series/delete', vt), { method: 'POST', body: { id } })
}

export function vaultSeriesAdd(vt: string, id: string, paths: string[]): Promise<VaultSeriesItem> {
  return api(withVt('/api/vault/series/entries', vt), { method: 'POST', body: { id, paths } })
}

export function vaultSeriesRemove(vt: string, id: string, paths: string[]): Promise<VaultSeriesItem> {
  return api(withVt('/api/vault/series/entries/remove', vt), { method: 'POST', body: { id, paths } })
}

function withVt(url: string, vt: string): string {
  const sep = url.includes('?') ? '&' : '?'
  return `${url}${sep}vt=${encodeURIComponent(vt)}`
}

export function vaultLs(vt: string, path: string): Promise<VaultEntry[]> {
  return api(withVt(`/api/vault/ls?path=${encodeURIComponent(path)}`, vt))
}

/** 上传一个文件到保险箱(原始字节;同名自动加序号)。 */
export function vaultUpload(vt: string, path: string, name: string, blob: Blob, signal?: AbortSignal): Promise<{ name: string; path: string; size: number }> {
  return api(withVt(`/api/vault/upload?path=${encodeURIComponent(path)}&name=${encodeURIComponent(name)}`, vt), {
    method: 'POST',
    rawBody: blob,
    signal,
  })
}

export function vaultMkdir(vt: string, path: string): Promise<{ path: string }> {
  return api(withVt('/api/vault/mkdir', vt), { method: 'POST', body: { path } })
}

export function vaultDelete(vt: string, path: string): Promise<{ ok: boolean }> {
  return api(withVt('/api/vault/delete', vt), { method: 'POST', body: { path } })
}

/** 从存储库导入到保险箱。dest 为保险箱内相对目录(""=根)。 */
export function vaultImport(vt: string, vpaths: string[], dest: string): Promise<VaultOpResult> {
  return api(withVt('/api/vault/import', vt), { method: 'POST', body: { vpaths, dest } })
}

/** 从保险箱导出回存储库。paths 为保险箱内相对路径,names 为对应文件名,dest 为目标库虚拟路径。 */
export function vaultExport(vt: string, paths: string[], names: string[], dest: string): Promise<VaultOpResult> {
  return api(withVt('/api/vault/export', vt), { method: 'POST', body: { paths, names, dest } })
}

/** 一次性把保险箱里的旧明文文件 / 旧容器加密成 v2 容器;confirm=false 只统计。 */
export function vaultMigrate(vt: string, confirm: boolean): Promise<VaultMigratePlan | VaultMigrateResult> {
  return api(withVt('/api/vault/migrate', vt), { method: 'POST', body: { confirm } })
}

/** 重命名保险箱内的文件 / 文件夹。 */
export function vaultRename(vt: string, path: string, newName: string): Promise<{ name: string; path: string }> {
  return api(withVt('/api/vault/rename', vt), { method: 'POST', body: { path, newName } })
}

/** 移动保险箱条目到保险箱内的目标目录(dest 为相对根路径,""=根)。 */
export function vaultMove(vt: string, paths: string[], dest: string): Promise<VaultOpResult> {
  return api(withVt('/api/vault/move', vt), { method: 'POST', body: { paths, dest } })
}

/** 复制保险箱条目到保险箱内的目标目录。 */
export function vaultCopy(vt: string, paths: string[], dest: string): Promise<VaultOpResult> {
  return api(withVt('/api/vault/copy', vt), { method: 'POST', body: { paths, dest } })
}

/** 保险箱条目详情(目录会额外返回 fileCount / 总大小)。 */
export function vaultInfo(vt: string, path: string): Promise<VaultInfo> {
  return api(withVt('/api/vault/info', vt), { method: 'POST', body: { path } })
}

/** 保险箱打包下载直链(边解密边打包)。 */
export function vaultZipUrl(vt: string, paths: string[], name: string): string {
  const q = `paths=${encodeURIComponent(paths.join(','))}&name=${encodeURIComponent(name)}&vt=${encodeURIComponent(vt)}`
  return streamUrl(`/api/vault/zip?${q}`)
}

/** 保险箱文件直链(<img>/<video> src / 下载;含 vt 与登录 token)。 */
export function vaultRawUrl(vt: string, path: string, dl = false): string {
  const base = streamUrl(`/api/vault/raw?path=${encodeURIComponent(path)}`)
  const dlPart = dl ? '&dl=1' : ''
  return `${base}${dlPart}&vt=${encodeURIComponent(vt)}`
}

/** 保险箱图片 / 视频缩略图地址(需已解锁会话 vt)。 */
export function vaultThumbUrl(vt: string, path: string, w = 320): string {
  return streamUrl(`/api/vault/thumb?w=${w}&path=${encodeURIComponent(path)}&vt=${encodeURIComponent(vt)}`)
}
