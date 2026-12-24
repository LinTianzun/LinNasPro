// 共享 API 客户端:统一 JSON 请求、X-Token 鉴权、401 处理。
// 令牌一律走 X-Token 请求头;媒体直链(<video>/<img>/<a download>)改用登录时下发的
// HttpOnly Cookie(linnas_media),不再把 token 拼进 URL。
import { localDeviceId, localDeviceName } from '@/lib/device'
import { humanizeError } from '@/lib/messages'
import { recordRequestFailure, recordRequestSuccess } from './offline'

export class ApiError extends Error {
  status: number
  /** 服务端机器可读错误码(如 upload_paused),供客户端触发专门流程。 */
  code?: string
  constructor(status: number, message: string, code?: string) {
    super(message)
    this.status = status
    this.code = code
    this.name = 'ApiError'
  }
}

export interface ApiOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'DELETE'
  /** JSON body;传对象自动序列化并带 Content-Type */
  body?: unknown
  /** 原始请求体(如分块上传的字节),绕过 JSON 序列化 */
  rawBody?: BodyInit
  contentType?: string
  signal?: AbortSignal
  /** 绕过 1.2s 的 GET 短期缓存(目录列表 / 同步拉取等必须拿到最新数据的请求)。 */
  noCache?: boolean
  /** 覆盖默认超时(毫秒);分块上传(rawBody)默认不超时,由任务中心的取消按钮负责中断 */
  timeoutMs?: number
  /** 附加请求头(如保险箱解锁令牌 X-Vault-Token)。鉴权头不可覆盖——
   *  误传 X-Token / X-Device-Id 会静默换身份或改写设备标识,这里只放行白名单。 */
  headers?: Record<string, string>
}

/** 允许调用方通过 opts.headers 注入的非鉴权头白名单(鉴权头一律以 authHeaders() 为准)。 */
const HEADER_WHITELIST = new Set(['X-Vault-Token', 'Content-Type', 'Accept', 'X-Audit-Target'])

// 默认请求超时:服务端 hang 时快速失败,不让 UI 无限等待。
// 分块上传走 rawBody(16 MiB/块,弱 WiFi 下可能超过 30s),默认不超时——
// uploader 有自己的任务状态机,卡住的块由用户取消或下一块失败暴露。
const DEFAULT_TIMEOUT_MS = 30_000

// ---- 鉴权桥:由 auth store 注册,避免 client ↔ store 循环依赖 ----
type AuthBridge = {
  getToken: () => string | null
  /** 401 时的处理(清会话并跳登录页) */
  onUnauthorized: () => void
}

let bridge: AuthBridge = {
  getToken: () => null,
  onUnauthorized: () => {},
}

export function setAuthBridge(b: AuthBridge): void {
  bridge = b
}

/** 媒体流地址(<img>/<video>/<a download> 的 src 用)。
 *  鉴权走登录时下发的 HttpOnly Cookie(`linnas_media`),令牌不再拼进 URL——
 *  浏览器历史、referrer 和中间代理日志都不会留痕。 */
export function streamUrl(path: string, extra?: Record<string, string>): string {
  const usp = new URLSearchParams(extra ?? {})
  const q = usp.toString()
  if (!q) return path
  return `${path}${path.includes('?') ? '&' : '?'}${q}`
}

/** 供 SSE / 自定义流式请求复用的鉴权头(X-Token + 设备标识)。 */
export function authHeaders(): Record<string, string> {
  const headers: Record<string, string> = {}
  const tok = bridge.getToken()
  if (tok) headers['X-Token'] = tok
  // 稳定设备标识:设备管理按它归并,对话空间按它区分「本机/对端」。
  headers['X-Device-Id'] = localDeviceId()
  headers['X-Device-Name'] = localDeviceName()
  return headers
}

/**
 * 从 JSON 请求体里挑出最有信息量的「操作目标」,写进 X-Audit-Target 头。
 * 服务端操作日志中间件读不到 body,只能从 query 推导目标,于是 Web 写操作的
 * 「目标」列长期为空;集中在这里补一份,一次覆盖所有写接口。
 */
export function auditTargetFromBody(body: unknown): string {
  if (!body || typeof body !== 'object') return ''
  const b = body as Record<string, unknown>
  for (const key of ['vpath', 'dest', 'target', 'id', 'name', 'title', 'key']) {
    const v = b[key]
    if (typeof v === 'string' && v.trim()) return v.trim()
  }
  for (const key of ['vpaths', 'paths', 'items', 'ids']) {
    const v = b[key]
    if (Array.isArray(v) && v.length > 0) {
      const first = typeof v[0] === 'string' ? (v[0] as string) : ''
      if (first) return v.length > 1 ? `${first} 等 ${v.length} 项` : first
    }
  }
  if (typeof b.from === 'string' && typeof b.to === 'string') return `${b.from} → ${b.to}`
  return ''
}

// ---- GET 短期缓存 + 并发合并 ----
// 反复进出页面时,同一批只读接口(列表/统计/健康状态)会在短时间内被重复调用;
// 1.2 秒内复用结果并合并同 URL 在飞请求,避免把服务端打满导致页面迟迟出不来。
// 任何写请求都会立刻清空缓存并递增代数,保证删除/上传后立即可见;带 signal 的请求不缓存。
const GET_CACHE_TTL_MS = 1200
const GET_CACHE_MAX = 64
interface GetCacheEntry {
  at: number
  data: unknown
}
const getCache = new Map<string, GetCacheEntry>()
const inflightGet = new Map<string, Promise<unknown>>()
let cacheGen = 0

function cloneData<T>(v: T): T {
  if (v === null || typeof v !== 'object') return v
  try {
    return typeof structuredClone === 'function' ? structuredClone(v) : (JSON.parse(JSON.stringify(v)) as T)
  } catch {
    return v
  }
}

function setGetCache(key: string, data: unknown): void {
  if (getCache.size >= GET_CACHE_MAX) {
    const now = Date.now()
    for (const [k, e] of getCache) {
      if (now - e.at >= GET_CACHE_TTL_MS) getCache.delete(k)
    }
    if (getCache.size >= GET_CACHE_MAX) {
      const oldest = getCache.keys().next().value
      if (oldest !== undefined) getCache.delete(oldest)
    }
  }
  getCache.set(key, { at: Date.now(), data: cloneData(data) })
}

/** 主动清空只读缓存(测试 / 手动刷新用)。 */
export function clearApiCache(): void {
  cacheGen++
  getCache.clear()
  inflightGet.clear()
}

export async function api<T>(path: string, opts: ApiOptions = {}): Promise<T> {
  // 鉴权头固定在最后展开,调用方 opts.headers 无法覆盖 X-Token / X-Device-*;
  // 非鉴权头按白名单过滤,防止误传头静默改身份或污染审计字段。
  const headers: Record<string, string> = { Accept: 'application/json', ...authHeaders() }
  if (opts.headers) {
    for (const [k, v] of Object.entries(opts.headers)) {
      if (HEADER_WHITELIST.has(k)) headers[k] = v
    }
  }
  let reqBody: BodyInit | undefined
  if (opts.rawBody !== undefined) {
    reqBody = opts.rawBody
    // FormData 的 boundary 由浏览器生成,手写 Content-Type 会让 multipart 解析失败。
    if (opts.rawBody instanceof FormData) {
      if (opts.contentType) headers['Content-Type'] = opts.contentType
    } else {
      headers['Content-Type'] = opts.contentType ?? 'application/octet-stream'
    }
  } else if (opts.body !== undefined) {
    headers['Content-Type'] = 'application/json'
    reqBody = JSON.stringify(opts.body)
  }
  // 写操作的「目标」:百分号编码后放头里(HTTP 头只能放 ISO-8859-1,中文路径必须编码)。
  if (reqBody !== undefined && opts.rawBody === undefined && opts.body !== undefined) {
    const target = auditTargetFromBody(opts.body)
    if (target) headers['X-Audit-Target'] = encodeURIComponent(target.slice(0, 512))
  }

  const method = opts.method ?? 'GET'
  // 写请求先失效缓存:避免刚删完文件又命中旧列表。
  if (method !== 'GET') {
    cacheGen++
    getCache.clear()
  }
  const cacheable =
    method === 'GET' && !opts.signal && !opts.noCache && reqBody === undefined && !path.startsWith('/api/health')
  let cacheKey = ''
  if (cacheable) {
    const headerSig = Object.keys(headers).sort().map((k) => `${k}:${headers[k]}`).join('\n')
    cacheKey = `${bridge.getToken() ?? ''}\n${headerSig}\n${path}`
    const hit = getCache.get(cacheKey)
    if (hit && Date.now() - hit.at < GET_CACHE_TTL_MS) return cloneData(hit.data as T)
    const pending = inflightGet.get(cacheKey)
    if (pending) return cloneData((await pending) as T)
  }

  const gen = cacheGen
  const task = doApi<T>(path, method, headers, reqBody, opts)
  if (!cacheable) return task

  const shared = task.then((data) => {
    if (gen === cacheGen) setGetCache(cacheKey, data)
    return data
  })
  inflightGet.set(cacheKey, shared)
  const done = shared.finally(() => {
    if (inflightGet.get(cacheKey) === shared) inflightGet.delete(cacheKey)
  })
  void done.catch(() => {})
  return cloneData(await done)
}

async function doApi<T>(
  path: string,
  method: NonNullable<ApiOptions['method']>,
  headers: Record<string, string>,
  reqBody: BodyInit | undefined,
  opts: ApiOptions,
): Promise<T> {
  let res: Response
  // 超时控制:默认 30s(覆盖 fetch + body 读取整段);rawBody(分块上传)默认不超时,
  // 由任务中心的取消按钮负责中断;调用方 signal 透传。
  const timeoutMs = opts.rawBody !== undefined ? (opts.timeoutMs ?? 0) : (opts.timeoutMs ?? DEFAULT_TIMEOUT_MS)
  const ctl = timeoutMs > 0 ? new AbortController() : null
  // 内部超时必须用显式标记判定,不能靠「opts.signal 未 abort」反推:
  // 调用方没传 signal 时反推恒假,超时会把裸英文 AbortError 抛给 UI,
  // 且漏掉 recordRequestFailure,离线判定误认为在线(审查项 N-W-2)。
  let timedOut = false
  const timer = ctl
    ? setTimeout(() => {
        timedOut = true
        ctl.abort()
      }, timeoutMs)
    : null
  let onExternalAbort: (() => void) | null = null
  if (ctl && opts.signal) {
    if (opts.signal.aborted) ctl.abort()
    else {
      onExternalAbort = () => ctl.abort()
      opts.signal.addEventListener('abort', onExternalAbort, { once: true })
    }
  }
  try {
    res = await fetch(path, {
      method,
      headers,
      body: reqBody,
      signal: ctl ? ctl.signal : opts.signal,
    })

    if (res.status === 401) {
      bridge.onUnauthorized()
      throw new ApiError(401, '未登录或登录已过期')
    }

    const text = await res.text()
    let data: unknown = null
    if (text) {
      try {
        data = JSON.parse(text)
      } catch {
        data = null
      }
    }

    if (!res.ok) {
      const obj = data && typeof data === 'object' ? (data as Record<string, unknown>) : null
      const msg =
        obj && typeof obj.error === 'string'
          ? obj.error
          : `请求失败(HTTP ${res.status})`
      const code = obj && typeof obj.code === 'string' ? obj.code : undefined
      throw new ApiError(res.status, humanizeError(res.status, msg), code)
    }
    // 拿到 2xx 响应即视为网络可达:清零连续失败计数。
    recordRequestSuccess()
    return data as T
  } catch (e) {
    // 本函数自己抛的 ApiError(401 / HTTP 错误 / 超时)原样上抛,别吞状态码。
    if (e instanceof ApiError) {
      // status>0(拿到了 HTTP 响应)视为可达;status===0(超时/网络层失败)才计入离线。
      recordRequestFailure(e)
      throw e
    }
    if (e instanceof DOMException && e.name === 'AbortError') {
      // 内部超时 timer 触发 → 归一为带中文提示的 ApiError 并计入离线统计;
      // 调用方主动 abort(或桥接进来的外部取消)→ 原样抛出让调用方按取消处理。
      if (timedOut) {
        const err = new ApiError(0, '请求超时,请检查服务端是否响应')
        recordRequestFailure(err)
        throw err
      }
      throw e
    }
    const err = new ApiError(
      0,
      navigator.onLine === false ? '网络已断开,请检查网络后重试' : '网络请求失败,请检查服务连接',
    )
    recordRequestFailure(err)
    throw err
  } finally {
    if (timer) clearTimeout(timer)
    if (onExternalAbort) opts.signal?.removeEventListener('abort', onExternalAbort)
  }
}
