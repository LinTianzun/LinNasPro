// 分块上传引擎 —— 移植旧版 app.js 上传管理器语义:
// 5MiB 分块、3 并发、暂停/恢复、失败只重传该块、指数退避、409 偏移纠正(向服务端对齐)。
// 引擎与 UI 解耦,只通过 onChange 回调通知(节流)。
import * as up from '@/api/modules/upload'
import { SpeedMeter } from './speedmeter'

export type UploadStatus = 'pending' | 'uploading' | 'paused' | 'done' | 'error' | 'canceled'

export interface UploadTaskView {
  id: string
  name: string
  dir: string
  size: number
  received: number
  status: UploadStatus
  speed: number
  error?: string
}

interface InternalTask {
  id: string
  file: File
  dir: string
  name: string
  size: number
  uploadId: string
  received: number
  status: UploadStatus
  speed: number
  error?: string
  abort?: AbortController
  meter: SpeedMeter
  retries: number
}

const CONCURRENCY = 3
const MAX_RETRIES = 3
const RETRY_BASE_MS = 1000
const NOTIFY_MS = 250

function sleep(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    const t = setTimeout(resolve, ms)
    signal?.addEventListener(
      'abort',
      () => {
        clearTimeout(t)
        reject(new DOMException('aborted', 'AbortError'))
      },
      { once: true },
    )
  })
}

export class UploadEngine {
  private tasks = new Map<string, InternalTask>()
  private running = 0
  private notifyTimer: number | null = null
  private seq = 0

  constructor(private onChange: () => void) {}

  get activeCount(): number {
    return this.running
  }

  /** 添加一批文件;返回任务 id 列表。立即尝试调度。 */
  add(files: File[] | FileList, dir: string): string[] {
    const ids: string[] = []
    for (const f of Array.from(files)) {
      const id = `t${++this.seq}`
      this.tasks.set(id, {
        id,
        file: f,
        dir,
        name: f.name,
        size: f.size,
        uploadId: '',
        received: 0,
        status: 'pending',
        speed: 0,
        meter: new SpeedMeter(),
        retries: 0,
      })
      ids.push(id)
    }
    this.notify()
    void this.pump()
    return ids
  }

  snapshot(): UploadTaskView[] {
    return Array.from(this.tasks.values()).map((t) => ({
      id: t.id,
      name: t.name,
      dir: t.dir,
      size: t.size,
      received: t.received,
      status: t.status,
      speed: t.speed,
      error: t.error,
    }))
  }

  get(id: string): UploadTaskView | undefined {
    const t = this.tasks.get(id)
    return t ? { id: t.id, name: t.name, dir: t.dir, size: t.size, received: t.received, status: t.status, speed: t.speed, error: t.error } : undefined
  }

  pause(id: string): void {
    const t = this.tasks.get(id)
    if (!t || (t.status !== 'pending' && t.status !== 'uploading')) return
    t.abort?.abort()
    t.status = 'paused'
    t.speed = 0
    this.notify()
    void this.pump()
  }

  resume(id: string): void {
    const t = this.tasks.get(id)
    if (!t || t.status !== 'paused' && t.status !== 'error') return
    t.status = 'pending'
    t.error = undefined
    t.retries = 0
    this.notify()
    void this.pump()
  }

  cancel(id: string): void {
    const t = this.tasks.get(id)
    if (!t || t.status === 'done' || t.status === 'canceled') return
    t.abort?.abort()
    t.status = 'canceled'
    t.speed = 0
    // 服务端清理 .part(尽力而为)
    if (t.uploadId) void up.uploadAbort(t.uploadId).catch(() => {})
    this.notify()
    void this.pump()
  }

  pauseAll(): void {
    for (const t of this.tasks.values()) {
      if (t.status === 'pending' || t.status === 'uploading') this.pause(t.id)
    }
  }

  /** 清除已完成/已取消/已失败的任务记录(仅列表,不影响已传文件)。 */
  clearFinished(): void {
    for (const [id, t] of this.tasks) {
      if (t.status === 'done' || t.status === 'canceled' || t.status === 'error') this.tasks.delete(id)
    }
    this.notify()
  }

  // ---- 内部 ----

  private async pump(): Promise<void> {
    while (this.running < CONCURRENCY) {
      const next = Array.from(this.tasks.values()).find((t) => t.status === 'pending')
      if (!next) return
      next.status = 'uploading'
      this.running++
      void this.runOne(next).finally(() => {
        this.running--
        void this.pump()
      })
    }
  }

  private async runOne(t: InternalTask): Promise<void> {
    try {
      if (!t.uploadId) {
        const init = await up.uploadInit(t.dir, t.name, t.size)
        t.uploadId = init.uploadId
        t.received = init.received
        if (t.size > 0 && t.received > t.size) {
          throw new Error('服务端已有临时文件超过本次声明大小')
        }
      }
      while (t.received < t.size) {
        if (t.status === 'paused' || t.status === 'canceled') return
        const abort = new AbortController()
        t.abort = abort
        const end = Math.min(t.received + up.CHUNK_SIZE, t.size)
        const blob = t.file.slice(t.received, end)
        try {
          const r = await up.uploadChunk(t.uploadId, t.received, blob, abort.signal)
          t.received = r.received
          t.retries = 0
          t.meter.push(t.received)
          t.speed = t.meter.speed()
          this.notify()
        } catch (e) {
          await this.handleChunkError(t, e)
          if (t.status !== 'uploading') return // paused / canceled / error
        }
      }
      // 完成
      if (t.status !== 'uploading') return
      await up.uploadComplete(t.uploadId)
      t.status = 'done'
      t.speed = 0
      this.notify()
    } catch (e) {
      if (t.status === 'canceled' || t.status === 'paused') return
      t.status = 'error'
      t.speed = 0
      t.error = e instanceof Error ? e.message : '上传失败'
      this.notify()
    }
  }

  /** 分块失败处理:暂停/取消直接返回;409 偏移不匹配向服务端对齐后重试;其余指数退避重试。 */
  private async handleChunkError(t: InternalTask, e: unknown): Promise<void> {
    if (e instanceof DOMException && e.name === 'AbortError') return // pause/cancel 已改状态
    if (t.status !== 'uploading') return
    const err = e as { status?: number; message?: string }
    if (err.status === 409) {
      // 服务端 Received 与本地不一致(断点续传/并发错乱):以服务端为准
      try {
        const st = await up.uploadStatus(t.uploadId)
        t.received = st.received
        t.retries = 0
        return
      } catch {
        // status 也失败:走退避重试
      }
    }
    t.retries++
    if (t.retries > MAX_RETRIES) {
      t.status = 'error'
      t.speed = 0
      t.error = err.message ?? '网络错误,重试次数用尽'
      this.notify()
      return
    }
    await sleep(RETRY_BASE_MS * 2 ** (t.retries - 1))
    if (t.status === 'uploading') t.meter.reset()
  }

  private notify(): void {
    // 状态切换立即通知;高频进度走节流
    if (this.notifyTimer !== null) return
    this.notifyTimer = setTimeout(() => {
      this.notifyTimer = null
      this.onChange()
    }, NOTIFY_MS) as unknown as number
  }
}
