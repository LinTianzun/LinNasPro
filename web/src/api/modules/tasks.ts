// 统一任务中心 API 与 SSE 客户端。
// 服务端是任务状态的单一真源:本模块只负责拉取列表 / 发起控制操作 / 接收实时事件,
// 不自行维护与后端并行的任务队列。
import { api, ApiError, authHeaders } from '@/api/client'

export type TaskKind = 'upload' | 'download' | 'photo_backup' | 'vault'
export type TaskState = 'pending' | 'running' | 'paused' | 'done' | 'failed' | 'canceled'

export interface Task {
  id: string
  kind: TaskKind
  state: TaskState
  title: string
  totalBytes: number
  doneBytes: number
  speedBps?: number
  error?: string
  origin?: string
  deviceId?: string
  meta?: Record<string, unknown>
  createdAt: number
  updatedAt: number
}

export function isTerminal(state: TaskState): boolean {
  return state === 'done' || state === 'failed' || state === 'canceled'
}

export function listTasks(kind?: TaskKind): Promise<{ tasks: Task[] }> {
  const q = kind ? `?kind=${encodeURIComponent(kind)}` : ''
  return api(`/api/tasks${q}`)
}

export function getTask(id: string): Promise<Task> {
  return api(`/api/tasks/get?id=${encodeURIComponent(id)}`)
}

export function pauseTask(id: string): Promise<{ ok: boolean }> {
  return api(`/api/tasks/pause?id=${encodeURIComponent(id)}`, { method: 'POST' })
}

export function resumeTask(id: string): Promise<{ ok: boolean }> {
  return api(`/api/tasks/resume?id=${encodeURIComponent(id)}`, { method: 'POST' })
}

export function cancelTask(id: string): Promise<{ ok: boolean }> {
  return api(`/api/tasks/cancel?id=${encodeURIComponent(id)}`, { method: 'POST' })
}

export function removeTask(id: string): Promise<{ ok: boolean }> {
  return api(`/api/tasks/remove?id=${encodeURIComponent(id)}`, { method: 'DELETE' })
}

// ---- 下载任务(Phase 3) ----

/**
 * 文件夹 / 多选打包下载:服务端后台生成临时 zip(带进度 / 可取消),
 * 完成后 meta.url 指向 /api/downloads/file?id=,由前端触发浏览器下载。
 */
export function createZipDownload(vpaths: string[], name: string): Promise<{ taskId: string }> {
  return api('/api/downloads/zip', { method: 'POST', body: { vpaths, name } })
}

/** 单文件下载登记:委托浏览器原生传输,仅登记任务供可见性 / 历史 / 重试。 */
export function createRawDownload(vpath: string, name: string): Promise<{ taskId: string }> {
  return api('/api/downloads/raw', { method: 'POST', body: { vpath, name } })
}

// ---- SSE 增量解析(便于 Vitest 覆盖) ----

export interface TaskStreamEvent {
  type: 'update' | 'remove'
  id: string
}

/** 解析一个完整 SSE 事件块;非数据块 / 非法 JSON 返回 null。 */
function parseBlock(block: string): TaskStreamEvent | null {
  const data: string[] = []
  for (const line of block.split('\n')) {
    if (line.startsWith('data:')) data.push(line.slice(5).trim())
  }
  if (data.length === 0) return null
  try {
    const v = JSON.parse(data.join('\n')) as unknown
    if (!v || typeof v !== 'object') return null
    const { type, id } = v as { type?: unknown; id?: unknown }
    if ((type !== 'update' && type !== 'remove') || typeof id !== 'string') return null
    return { type, id }
  } catch {
    return null
  }
}

/** 消费一段流式文本,返回已完整事件与未结束缓冲。事件以 "\n\n" 分隔,心跳为 ": ping"。 */
export function parseTaskSseChunk(buffer: string): { events: TaskStreamEvent[]; rest: string } {
  const events: TaskStreamEvent[] = []
  let rest = buffer.replace(/\r\n/g, '\n')
  let idx = rest.indexOf('\n\n')
  while (idx >= 0) {
    const block = rest.slice(0, idx)
    rest = rest.slice(idx + 2)
    const ev = parseBlock(block)
    if (ev) events.push(ev)
    idx = rest.indexOf('\n\n')
  }
  return { events, rest }
}

/**
 * 订阅任务中心 SSE。用 fetch 读取 ReadableStream 逐行解析,以便带 X-Token
 * (EventSource 无法自定义请求头)。连接结束/出错时 Promise 结束,由调用方重连。
 */
export async function openTaskStream(
  onEvent: (ev: TaskStreamEvent) => void,
  signal: AbortSignal,
  onOpen?: () => void,
): Promise<void> {
  let res: Response
  try {
    res = await fetch('/api/tasks/stream', {
      headers: { Accept: 'text/event-stream', ...authHeaders() },
      signal,
    })
  } catch (e) {
    if (e instanceof DOMException && e.name === 'AbortError') throw e
    throw new ApiError(0, '任务中心实时连接失败')
  }
  if (!res.ok || !res.body) {
    throw new ApiError(res.status, res.status === 401 ? '未登录或登录已过期' : `任务中心连接失败(HTTP ${res.status})`)
  }
  onOpen?.()
  const reader = res.body.getReader()
  const decoder = new TextDecoder()
  let buf = ''
  for (;;) {
    const { value, done } = await reader.read()
    if (done) return
    buf += decoder.decode(value, { stream: true })
    const parsed = parseTaskSseChunk(buf)
    buf = parsed.rest
    for (const ev of parsed.events) onEvent(ev)
  }
}
