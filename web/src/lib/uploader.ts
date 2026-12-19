// 分块上传引擎 —— 移植旧版 app.js 上传管理器语义:
// 5MiB 分块、并发数跟随服务端 maxUploads(默认 3)、暂停/恢复、失败只重传该块、指数退避、409 偏移纠正(向服务端对齐)。
// 引擎与 UI 解耦,只通过 onChange 回调通知(节流)。
import * as up from '@/api/modules/upload'
import { pauseTask, resumeTask } from '@/api/modules/tasks'
import { SpeedMeter } from './speedmeter'

export type UploadStatus = 'pending' | 'uploading' | 'paused' | 'done' | 'error' | 'canceled'

export interface UploadTaskView {
  id: string
  /** 服务端统一任务中心里的任务 ID(init 后才有);为空表示还没注册。 */
  taskId?: string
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
  /** 统一任务中心里的任务 ID(init 返回),用于跨端状态同步;Space 附件上传为空。 */
  taskId?: string
  received: number
  status: UploadStatus
  speed: number
  error?: string
  abort?: AbortController
  meter: SpeedMeter
  retries: number
}

const DEFAULT_CONCURRENCY = 3
const MAX_CONCURRENCY = 16
const MAX_RETRIES = 3
const RETRY_BASE_MS = 1000
const NOTIFY_MS = 250
/** pending 队列上限(背压):一次选几百个文件时,第 N+1 个起直接标错
 *  提示稍后再试,避免任务列表与内存无界增长;上传中(running)不算,
 *  它们正在占 IO 名额,不占 pending 名额。 */
const MAX_PENDING_QUEUE = 100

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
  /** 并行上传数:跟随服务端设置(传输与限速 → 同时上传数),可运行时调整。 */
  private concurrency = DEFAULT_CONCURRENCY
  private notifyTimer: number | null = null
  private seq = 0

  constructor(private onChange: () => void) {}

  get activeCount(): number {
    return this.running
  }

  getConcurrency(): number {
    return this.concurrency
  }

  /** 更新并行上传数(1..16)。调高立即多起排队任务;调低不再开新任务,已在传的跑完为止。 */
  setConcurrency(n: number): void {
    const next = Number.isFinite(n) ? Math.min(MAX_CONCURRENCY, Math.max(1, Math.floor(n))) : DEFAULT_CONCURRENCY
    if (next === this.concurrency) return
    this.concurrency = next
    void this.pump()
  }

  /** 当前 pending(排队等待调度)的任务数,用于背压判断。 */
  private pendingCount(): number {
    let n = 0
    for (const t of this.tasks.values()) {
      if (t.status === 'pending') n++
    }
    return n
  }

  /** 添加一批文件;返回任务 id 列表。立即尝试调度。 */
  /** 加入队列;names 与 files 按下标对齐,用于同名冲突时的自动改名。 */
  add(files: File[] | FileList, dir: string, names?: string[]): string[] {
    const ids: string[] = []
    const list = Array.from(files)
    for (let i = 0; i < list.length; i++) {
      const f = list[i]
      const id = `t${++this.seq}`
      // 背压:pending 满员时新文件直接标错,而不是无限排队。
      const over = this.pendingCount() >= MAX_PENDING_QUEUE
      this.tasks.set(id, {
        id,
        file: f,
        dir,
        name: names?.[i] || f.name,
        size: f.size,
        uploadId: '',
        received: 0,
        status: over ? 'error' : 'pending',
        speed: 0,
        meter: new SpeedMeter(),
        retries: 0,
        error: over ? `上传队列已满(${MAX_PENDING_QUEUE} 个在排队),请稍后再试` : undefined,
      })
      ids.push(id)
    }
    this.notify()
    void this.pump()
    return ids
  }

  snapshot(): UploadTaskView[] {
    return Array.from(this.tasks.values()).map((t) => this.view(t))
  }

  get(id: string): UploadTaskView | undefined {
    const t = this.tasks.get(id)
    return t ? this.view(t) : undefined
  }

  private view(t: InternalTask): UploadTaskView {
    return {
      id: t.id,
      taskId: t.taskId,
      name: t.name,
      dir: t.dir,
      size: t.size,
      received: t.received,
      status: t.status,
      speed: t.speed,
      error: t.error,
    }
  }

  // ---- 按服务端任务 ID 驱动的本地操作(统一任务中心调用) ----
  // mirror=false:调用方已经直接调过服务端接口,无需重复镜像。

  /** 找本地引擎里绑定了该服务端任务 ID 的任务。 */
  private byTaskId(taskId: string): InternalTask | undefined {
    for (const t of this.tasks.values()) {
      if (t.taskId === taskId) return t
    }
    return undefined
  }

  pauseByTaskId(taskId: string, mirror = false): boolean {
    const t = this.byTaskId(taskId)
    if (!t) return false
    this.pause(t.id, mirror)
    return true
  }

  resumeByTaskId(taskId: string, mirror = false): boolean {
    const t = this.byTaskId(taskId)
    if (!t) return false
    this.resume(t.id, mirror)
    return true
  }

  cancelByTaskId(taskId: string, mirror = false): boolean {
    const t = this.byTaskId(taskId)
    if (!t) return false
    this.cancel(t.id, mirror)
    return true
  }

  pause(id: string, mirror = true): void {
    const t = this.tasks.get(id)
    if (!t || (t.status !== 'pending' && t.status !== 'uploading')) return
    t.abort?.abort()
    t.status = 'paused'
    t.speed = 0
    // 同步到服务端任务中心(置位 session.Paused),让其他设备看到 paused。
    if (mirror && t.taskId) void pauseTask(t.taskId).catch(() => {})
    this.notify()
    void this.pump()
  }

  resume(id: string, mirror = true): void {
    const t = this.tasks.get(id)
    if (!t || t.status !== 'paused' && t.status !== 'error') return
    t.status = 'pending'
    t.error = undefined
    t.retries = 0
    // 清除服务端 Paused 门控,否则下一块会被 409 upload_paused 挡回。
    if (mirror && t.taskId) void resumeTask(t.taskId).catch(() => {})
    this.notify()
    void this.pump()
  }

  cancel(id: string, mirror = true): void {
    const t = this.tasks.get(id)
    if (!t || t.status === 'done' || t.status === 'canceled') return
    t.abort?.abort()
    t.status = 'canceled'
    t.speed = 0
    // 服务端清理 .part(abort handler 会把任务置 canceled,中心随之更新)
    if (mirror && t.uploadId) void up.uploadAbort(t.uploadId).catch(() => {})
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
    while (this.running < this.concurrency) {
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
        t.taskId = init.taskId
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

  /** 分块失败处理:暂停/取消直接返回;409 upload_paused 视为远程暂停;404 视为远程取消;
   *  409 偏移不匹配向服务端对齐后重试;其余指数退避重试。 */
  private async handleChunkError(t: InternalTask, e: unknown): Promise<void> {
    if (e instanceof DOMException && e.name === 'AbortError') return // pause/cancel 已改状态
    if (t.status !== 'uploading') return
    const err = e as { status?: number; message?: string; code?: string }
    // 远程暂停(任务中心置位 session.Paused):服务端返回 409 + code=upload_paused。
    // 识别为暂停而非失败,保留进度,等 resume 后从 offset 续传。
    if (err.status === 409 && err.code === 'upload_paused') {
      t.status = 'paused'
      t.speed = 0
      this.notify()
      return
    }
    // 远程取消 / 会话被回收:服务端已删 .part,本端无法续传,按取消处理。
    if (err.status === 404) {
      t.status = 'canceled'
      t.speed = 0
      t.error = '已在其他设备取消或会话已过期'
      this.notify()
      return
    }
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
