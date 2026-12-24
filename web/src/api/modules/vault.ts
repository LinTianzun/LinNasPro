// 隐私保险箱接口(与 server/vault.go 契约对应)。
// 会话令牌 vt 由 unlock 返回,后续请求带在 X-Vault-Token 头或 ?vt= 参数。
import { api, streamUrl, type ApiOptions } from '../client'

export interface VaultStatus {
  exists: boolean
  unlocked: boolean
  /** 当前令牌的服务端过期时间(unix 秒),未解锁时为 0 */
  expires?: number
}

export interface VaultEntry {
  name: string
  path: string // 相对保险箱根,/ 分隔;多根时带 "lib:<库ID>/" 前缀
  size: number
  modTime: number
  isDir: boolean
  /** 多根:条目所属存储库 ID / 名称(主根为空) */
  lib?: string
  libName?: string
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
  /** 已按手动排序排好的路径列表 */
  paths: string[]
  /** 自定义封面:""/缺省 = 自动;http(s) 外链;或 "@/保险箱内路径" */
  cover?: string
  /** 纯色封面名(客户端调色板);与 cover 互斥 */
  color?: string
}

export interface VaultOpResult {
  ok: boolean
  count: number
  errors: string[]
}

export function vaultStatus(vt = ''): Promise<VaultStatus> {
  return api('/api/vault/status', vtOpts(vt))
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
  return api('/api/vault/series', vtOpts(vt))
}

export function vaultSeriesCreate(vt: string, name: string): Promise<VaultSeriesItem> {
  return api('/api/vault/series', vtOpts(vt, { method: 'POST', body: { name } }))
}

export function vaultSeriesRename(vt: string, id: string, name: string): Promise<VaultSeriesItem> {
  return api('/api/vault/series/update', vtOpts(vt, { method: 'POST', body: { id, name } }))
}

export function vaultSeriesDelete(vt: string, id: string): Promise<{ ok: boolean }> {
  return api('/api/vault/series/delete', vtOpts(vt, { method: 'POST', body: { id } }))
}

export function vaultSeriesAdd(vt: string, id: string, paths: string[]): Promise<VaultSeriesItem> {
  return api('/api/vault/series/entries', vtOpts(vt, { method: 'POST', body: { id, paths } }))
}

export function vaultSeriesRemove(vt: string, id: string, paths: string[]): Promise<VaultSeriesItem> {
  return api('/api/vault/series/entries/remove', vtOpts(vt, { method: 'POST', body: { id, paths } }))
}

/** 改封面:cover 与 color 同时传时以 cover 为准;两者都空 = 恢复自动封面。 */
export function vaultSeriesSetCover(
  vt: string,
  id: string,
  cover: string,
  color = '',
): Promise<VaultSeriesItem> {
  return api('/api/vault/series/cover', vtOpts(vt, { method: 'POST', body: { id, cover, color } }))
}

/** 整列表重排(拖拽落点)。 */
export function vaultSeriesReorder(vt: string, id: string, order: string[]): Promise<VaultSeriesItem> {
  return api('/api/vault/series/reorder', vtOpts(vt, { method: 'POST', body: { id, order } }))
}

/** 单条上移(-1)/下移(+1)。 */
export function vaultSeriesMove(vt: string, id: string, path: string, delta: number): Promise<VaultSeriesItem> {
  return api('/api/vault/series/reorder', vtOpts(vt, { method: 'POST', body: { id, path, delta } }))
}

/** 保险箱后台任务(导入/导出)快照。 */
export interface VaultTask {
  id: string
  kind: string
  state: string
  items?: { source: string; name: string; size: number; done: boolean }[]
  totalBytes?: number
  doneBytes?: number
  errors?: string[]
}

/** 解锁令牌走请求头,不进 URL query(审计日志/浏览器历史不留存)。
 *  <img>/<video>/下载直链无法自定义头,vaultRawUrl/vaultThumbUrl/vaultZipUrl 仍保留 ?vt=,
 *  这是浏览器能力限制的合理例外。 */
function vtOpts(vt: string, opts: ApiOptions = {}): ApiOptions {
  return { ...opts, headers: { ...(opts.headers ?? {}), 'X-Vault-Token': vt } }
}

/** 保险箱「存储库总览」：最外层做库卡片时用，usage 都是字节。 */
export interface VaultRootStat {
  /** "" = 主根（默认保险箱） */
  id: string
  libId: string
  name: string
  libName: string
  usedBytes: number
  totalBytes: number
  freeBytes: number
  files: number
  available: boolean
  /** 该根是否可写。旧版服务端不下发时为空,前端按可用性兜底展示(见 vaultRootSelect.rootWritableText)。 */
  writable?: boolean
}

export function vaultRoots(vt: string): Promise<{ roots: VaultRootStat[] }> {
  return api('/api/vault/roots', vtOpts(vt))
}

export function vaultLs(vt: string, path: string): Promise<VaultEntry[]> {
  return api(`/api/vault/ls?path=${encodeURIComponent(path)}`, vtOpts(vt))
}

/** 全量扁平清单的服务端查询:替代前端 walkVault 的 2000 项递归上限。 */
export interface VaultFlatQuery {
  q?: string
  /** 只递归遍历该目录(目录内搜索用);不传为整个保险箱。 */
  path?: string
  kind?: string
  from?: number
  to?: number
  min?: number
  max?: number
  sort?: 'name' | 'size' | 'mtime'
  order?: 'asc' | 'desc'
  offset?: number
  limit?: number
}

export interface VaultFlatCounts {
  dirs: number
  files: number
  bytes: number
  kinds: Record<string, number>
}

export interface VaultFlatResult {
  items: VaultEntry[]
  total: number
  offset: number
  limit: number
  counts: VaultFlatCounts
}

/** 参数顺序固定,便于测试与缓存键比较;令牌只走请求头。 */
export function vaultFlatQueryString(query: VaultFlatQuery = {}): string {
  const p = new URLSearchParams()
  const keys = ['q', 'path', 'kind', 'from', 'to', 'min', 'max', 'sort', 'order', 'offset', 'limit'] as const
  for (const k of keys) {
    const v = query[k]
    if (v !== undefined && v !== null && v !== '') p.set(k, String(v))
  }
  return p.toString()
}

export function vaultFlat(vt: string, query: VaultFlatQuery = {}): Promise<VaultFlatResult> {
  const qs = vaultFlatQueryString(query)
  return api(`/api/vault/flat${qs ? `?${qs}` : ''}`, vtOpts(vt))
}

/**
 * 上传一个文件到保险箱(原始字节;同名自动加序号)。
 * purpose='cover' 时服务端把它写进封面专用文件夹(保险箱里不显示),path 被忽略。
 */
export function vaultUpload(vt: string, path: string, name: string, blob: Blob, signal?: AbortSignal, purpose?: 'cover'): Promise<{ name: string; path: string; size: number }> {
  const extra = purpose ? `&purpose=${purpose}` : ''
  return api(`/api/vault/upload?path=${encodeURIComponent(path)}&name=${encodeURIComponent(name)}${extra}`, vtOpts(vt, {
    method: 'POST',
    rawBody: blob,
    signal,
  }))
}

export function vaultMkdir(vt: string, path: string): Promise<{ path: string }> {
  return api('/api/vault/mkdir', vtOpts(vt, { method: 'POST', body: { path } }))
}

export function vaultDelete(vt: string, path: string): Promise<{ ok: boolean }> {
  return api('/api/vault/delete', vtOpts(vt, { method: 'POST', body: { path, paths: [path] } }))
}

/** 批量永久删除(重复副本清理等);服务端按 paths 逐项删除并返回成功数。 */
export function vaultDeletePaths(vt: string, paths: string[]): Promise<{ ok: boolean; count: number }> {
  return api('/api/vault/delete', vtOpts(vt, { method: 'POST', body: { paths } }))
}

/** 从存储库导入到保险箱。dest 为保险箱内相对目录(""=根)。 */
export function vaultImport(vt: string, vpaths: string[], dest: string): Promise<VaultOpResult> {
  return api('/api/vault/import', vtOpts(vt, { method: 'POST', body: { vpaths, dest } }))
}

/** 异步导入:服务端立即返回 taskId,后台队列搬运(大目录不再卡住页面)。 */
export async function vaultImportAsync(
  vt: string,
  vpaths: string[],
  dest: string,
): Promise<{ ok: boolean; async: boolean; taskId: string; count: number }> {
  return api('/api/vault/import', vtOpts(vt, {
    method: 'POST',
    body: { vpaths, dest, async: true },
  }))
}

/** 查询保险箱后台任务(导入/导出)进度。 */
export async function vaultTaskPause(vt: string, id: string): Promise<void> {
  await api('/api/vault/tasks/pause', vtOpts(vt, { method: 'POST', body: { id } }))
}

export async function vaultTaskResume(vt: string, id: string): Promise<void> {
  await api('/api/vault/tasks/resume', vtOpts(vt, { method: 'POST', body: { id } }))
}

export function vaultTasksList(vt: string): Promise<{ tasks: VaultTask[] }> {
  return api('/api/vault/tasks', vtOpts(vt))
}

/** 从保险箱导出回存储库。paths 为保险箱内相对路径,names 为对应文件名,dest 为目标库虚拟路径。 */
export function vaultExport(vt: string, paths: string[], names: string[], dest: string): Promise<VaultOpResult> {
  return api('/api/vault/export', vtOpts(vt, { method: 'POST', body: { paths, names, dest } }))
}

/** 异步任务接口的统一返回:{taskId} 存在时用 vaultTasksList 轮询进度。 */
export interface VaultAsyncResult {
  ok: boolean
  count: number
  async?: boolean
  taskId?: string
  errors?: string[]
}

/** 异步导出:后台解密搬运并持久化进度;返回 {async,taskId,count}。 */
export function vaultExportAsync(vt: string, paths: string[], names: string[], dest: string): Promise<VaultAsyncResult> {
  return api('/api/vault/export', vtOpts(vt, { method: 'POST', body: { paths, names, dest, async: true } }))
}

/** 一次性把保险箱里的旧明文文件 / 旧容器加密成 v2 容器;confirm=false 只统计。 */
export function vaultMigrate(vt: string, confirm: boolean): Promise<VaultMigratePlan | VaultMigrateResult> {
  return api('/api/vault/migrate', vtOpts(vt, { method: 'POST', body: { confirm } }))
}

/** 重命名保险箱内的文件 / 文件夹。 */
export function vaultRename(vt: string, path: string, newName: string): Promise<{ name: string; path: string }> {
  return api('/api/vault/rename', vtOpts(vt, { method: 'POST', body: { path, newName } }))
}

/** 移动保险箱条目到保险箱内的目标目录(dest 为相对根路径,""=根)。 */
export function vaultMove(vt: string, paths: string[], dest: string): Promise<VaultOpResult> {
  return api('/api/vault/move', vtOpts(vt, { method: 'POST', body: { paths, dest } }))
}

/** 异步移动(换存储库):后台逐项搬运并持久化进度;返回 {async,taskId,count}。 */
export function vaultMoveAsync(vt: string, paths: string[], dest: string): Promise<VaultAsyncResult> {
  return api('/api/vault/move', vtOpts(vt, { method: 'POST', body: { paths, dest, async: true } }))
}

/** 复制保险箱条目到保险箱内的目标目录。 */
export function vaultCopy(vt: string, paths: string[], dest: string): Promise<VaultOpResult> {
  return api('/api/vault/copy', vtOpts(vt, { method: 'POST', body: { paths, dest } }))
}

/** 异步复制:后台逐项复制并持久化进度;返回 {async,taskId,count}。 */
export function vaultCopyAsync(vt: string, paths: string[], dest: string): Promise<VaultAsyncResult> {
  return api('/api/vault/copy', vtOpts(vt, { method: 'POST', body: { paths, dest, async: true } }))
}

/** 保险箱条目详情(目录会额外返回 fileCount / 总大小)。 */
export function vaultInfo(vt: string, path: string): Promise<VaultInfo> {
  return api('/api/vault/info', vtOpts(vt, { method: 'POST', body: { path } }))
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

/** 保险箱异步导出任务的进度快照(与服务端 vaultTempJobView 对应)。 */
export interface VaultTempJob {
  id?: string
  state?: 'pending' | 'running' | 'done' | 'failed' | 'cancelled' | string
  done?: number
  total?: number
  percent?: number
  url?: string
  bytes?: number
  error?: string
  /** 排队中任务的位次(1 = 下一个拿到并发槽) */
  queuePosition?: number
  /** 运行中导出速率(字节/秒,服务端滑动平均) */
  speedBps?: number
  /** 预计剩余秒数(未知时为 0/缺省) */
  etaSeconds?: number
}

/** 当前登录态的导出任务列表(运行中 / 排队中带位次 / 最近结束)。 */
export function vaultTempJobs(vt: string): Promise<{ jobs: VaultTempJob[] }> {
  return api('/api/vault/temp/jobs', vtOpts(vt))
}

export interface VaultTempProgress {
  percent: number
  state: string
  queuePosition?: number
  speedBps?: number
  etaSeconds?: number
}

export interface VaultTranscodeOptions {
  /** 取消信号:中止轮询并尽力通知服务端取消后台导出任务。 */
  signal?: AbortSignal
  /** 导出进度回调(0-100),同一百分比不重复回调;第二个参数带排队位次/速率/ETA。 */
  onProgress?: (percent: number, info?: VaultTempProgress) => void
  /** 轮询间隔(ms),默认 700。 */
  pollMs?: number
}

function vaultTempPercent(p: unknown): number {
  const n = typeof p === 'number' && Number.isFinite(p) ? Math.round(p) : 0
  return Math.min(100, Math.max(0, n))
}

function vaultTempStreamUrl(temp: string): string {
  return `/api/stream?vpath=${encodeURIComponent(temp)}&force=1`
}

function waitMs(ms: number): Promise<void> {
  return new Promise((resolve) => globalThis.setTimeout(resolve, ms))
}

/**
 * 保险箱视频的转码兜底地址。
 *
 * 直链 vaultRawUrl 只发解密后的原生字节:浏览器解不了的容器(HEVC、AVI/WMV/RMVB、
 * 盘点多帧 MKV)必然播放失败,而普通文件有 /api/stream 的自动转码。转码器需要真实
 * 文件路径,所以先请服务端在已解锁会话下把该文件异步解密导出成一次性临时地址
 * (/api/vault/temp?async=1 → 轮询 /api/vault/temp/status → /api/temp?sid=...),
 * 再交给 /api/stream?force=1 走同一条流水线。
 *
 * 大文件导出会持续几十秒到几分钟:期间回调 onProgress 更新提示、支持 signal 取消
 * (同时请求服务端取消任务并删除残片明文)。失败/取消返回空串,调用方保留原错误。
 */
export async function vaultTranscodeUrl(
  vt: string,
  path: string,
  opts: VaultTranscodeOptions = {},
): Promise<string> {
  const { signal, onProgress } = opts
  const pollMs = Math.max(100, opts.pollMs ?? 700)
  const aborted = () => signal?.aborted === true
  let jobId = ''
  let lastPercent = -1
  const report = (st: VaultTempJob | undefined) => {
    const pct = vaultTempPercent(st?.percent)
    if (pct === lastPercent) return
    lastPercent = pct
    const info: VaultTempProgress = {
      percent: pct,
      state: st?.state ?? '',
      queuePosition: st?.queuePosition,
      speedBps: st?.speedBps,
      etaSeconds: st?.etaSeconds,
    }
    try {
      onProgress?.(pct, info)
    } catch {
      /* 进度回调异常不影响导出 */
    }
  }
  const cancelJob = () => {
    if (!jobId) return
    const id = jobId
    jobId = ''
    void api(
      `/api/vault/temp/cancel?id=${encodeURIComponent(id)}`,
      vtOpts(vt, { method: 'POST', timeoutMs: 8000 }),
    ).catch(() => {})
  }
  const streamOf = (temp: string): string => (temp.trim() ? vaultTempStreamUrl(temp.trim()) : '')
  // 单次尝试:返回 { url } 成功;{ retryable: true } 表示任务失败可再试一次;{} 表示放弃。
  const attemptOnce = async (): Promise<{ url?: string; retryable?: boolean }> => {
    const first = await api<VaultTempJob>(
      `/api/vault/temp?async=1&path=${encodeURIComponent(path)}`,
      vtOpts(vt, { method: 'POST', body: { path }, signal }),
    )
    if (aborted()) {
      cancelJob()
      return {}
    }
    // 服务端已有同一文件的导出结果时直接 done,不必轮询。
    if (first?.state === 'done') {
      const url = streamOf(first.url ?? '')
      if (!url) return {}
      report({ percent: 100, state: 'done' })
      return { url }
    }
    if (first?.state === 'failed' || first?.state === 'cancelled') {
      return first?.state === 'failed' ? { retryable: true } : {}
    }
    jobId = (first?.id ?? '').trim()
    if (!jobId) return {}
    report(first)
    for (;;) {
      if (aborted()) {
        cancelJob()
        return {}
      }
      await waitMs(pollMs)
      if (aborted()) {
        cancelJob()
        return {}
      }
      const st = await api<VaultTempJob>(
        `/api/vault/temp/status?id=${encodeURIComponent(jobId)}`,
        vtOpts(vt, { method: 'GET', signal }),
      )
      if (aborted()) {
        cancelJob()
        return {}
      }
      const state = st?.state ?? ''
      if (state === 'done') {
        jobId = ''
        const url = streamOf(st?.url ?? '')
        if (!url) return {}
        report({ percent: 100, state: 'done' })
        return { url }
      }
      if (state === 'failed') {
        jobId = ''
        return { retryable: true }
      }
      if (state === 'cancelled') {
        jobId = ''
        return {}
      }
      report(st)
    }
  }
  try {
    for (let attempt = 0; attempt < 2; attempt++) {
      const res = await attemptOnce()
      if (res.url) return res.url
      if (!res.retryable || aborted()) return ''
    }
    return ''
  } catch {
    // 取消 / 网络错误:若服务端任务仍在跑,尽力通知取消,避免空耗磁盘。
    cancelJob()
    return ''
  }
}

/** 保险箱图片 / 视频缩略图地址(需已解锁会话 vt)。 */
export function vaultThumbUrl(vt: string, path: string, w = 320): string {
  return streamUrl(`/api/vault/thumb?w=${w}&path=${encodeURIComponent(path)}&vt=${encodeURIComponent(vt)}`)
}

// ---------------- 重复文件扫描(保险箱内部) ----------------
export interface VaultDupFile {
  path: string
  name: string
  size: number
}
export interface VaultDupGroup {
  size: number
  hash: string
  files: VaultDupFile[]
  waste: number
}
export interface VaultDupStatus {
  running: boolean
  done: boolean
  scanned: number
  total: number
  current: string
  files: number
  groups: VaultDupGroup[]
  startedAt: number
  finishedAt: number
  error: string
}

/** 启动后台重复扫描(一次只允许一个)。 */
export function vaultDupScan(vt: string): Promise<{ started: boolean }> {
  return api('/api/vault/dupes/scan', vtOpts(vt, { method: 'POST' }))
}

/** 查询扫描进度与结果。 */
export function vaultDupStatus(vt: string): Promise<VaultDupStatus> {
  return api('/api/vault/dupes', vtOpts(vt))
}

// ---------------- 损坏文件扫描(保险箱内部) ----------------
export interface VaultDamagedFile {
  path: string
  name: string
  reason: string
  size: number
}
export interface VaultIntegrityStatus {
  running: boolean
  done: boolean
  scanned: number
  total: number
  current: string
  files: number
  damaged: VaultDamagedFile[]
  startedAt: number
  finishedAt: number
  error: string
}

/** 启动后台损坏文件扫描(逐个容器/明文做结构与解密校验,一次只允许一个)。 */
export function vaultIntegrityScan(vt: string): Promise<{ started: boolean }> {
  return api('/api/vault/integrity/scan', vtOpts(vt, { method: 'POST' }))
}

/** 查询损坏文件扫描进度与结果。 */
export function vaultIntegrityStatus(vt: string): Promise<VaultIntegrityStatus> {
  return api('/api/vault/integrity', vtOpts(vt))
}
