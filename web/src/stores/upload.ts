// 上传执行器:Pinia 包裹 UploadEngine(负责并发 / 分块 / 重试 / 续传),
// 并把本地任务状态暴露给「统一任务中心」。
//
// 注意:上传的**任务列表真源在服务端**(tasks store),这里只保留执行器状态与
// 按服务端 taskId 驱动的本地动作(暂停 / 续传 / 取消要落到真正在跑的协程上)。
import { defineStore } from 'pinia'
import { UploadEngine, type UploadTaskView } from '@/lib/uploader'
import { settingsInfo } from '@/api/modules/admin'
import { setLocalTaskDriver, useTaskStore } from '@/stores/tasks'

let engine: UploadEngine | null = null
let concurrencySyncedAt = 0
const CONCURRENCY_SYNC_MS = 10_000

function getEngine(): UploadEngine {
  if (!engine) {
    engine = new UploadEngine(() => {
      useUploadStore().tasks = engine!.snapshot()
    })
  }
  return engine
}

// 把「按服务端 taskId 驱动本地协程」注册进任务中心(单向依赖:upload → tasks)。
// 服务端 pause/resume/cancel 已由任务中心自己调过,这里 mirror=false 不重复请求。
setLocalTaskDriver((taskId, action) => {
  const up = useUploadStore()
  if (action === 'pause') up.pauseByTaskId(taskId, false)
  else if (action === 'resume') up.resumeByTaskId(taskId, false)
  else up.cancelByTaskId(taskId, false)
})

export const useUploadStore = defineStore('upload', {
  state: () => ({
    tasks: [] as UploadTaskView[],
    /** 拖入文件覆盖层 */
    dropActive: false,
  }),
  getters: {
    activeTasks: (s) => s.tasks.filter((t) => t.status === 'pending' || t.status === 'uploading' || t.status === 'paused'),
    finishedCount: (s) => s.tasks.filter((t) => t.status === 'done').length,
    errorCount: (s) => s.tasks.filter((t) => t.status === 'error').length,
    hasActivity: (s) => s.tasks.some((t) => t.status === 'uploading' || t.status === 'pending' || t.status === 'paused'),
  },
  actions: {
    sync() {
      this.tasks = getEngine().snapshot()
    },
    /**
     * 加入上传队列;成功后展开统一任务中心面板(不再有独立的上传面板)。
     * names 与 files 按下标对齐:同名冲突选择「自动改名」时用它替换上传名。
     */
    addFiles(files: File[] | FileList, dir: string, names?: string[]): number {
      const ids = getEngine().add(files, dir, names)
      this.sync()
      useTaskStore().panelOpen = true
      // 并发数跟随服务端「传输与限速 → 同时上传数」:每次入队时刷新一次(10 秒内复用结果),
      // 设置页保存后会立刻调 setMaxUploads 推送,这里兜住其它标签页/设备改设置的情况。
      void this.refreshConcurrency()
      return ids.length
    },
    /** 设置页保存后立即推送新的并行上传数(当前排队任务马上按新上限起跑)。 */
    setMaxUploads(n: number) {
      concurrencySyncedAt = Date.now()
      getEngine().setConcurrency(n)
    },
    /** 从服务端拉取当前 maxUploads 并应用到执行器(失败保留原值)。 */
    async refreshConcurrency() {
      if (Date.now() - concurrencySyncedAt < CONCURRENCY_SYNC_MS) return
      concurrencySyncedAt = Date.now()
      try {
        const s = await settingsInfo()
        getEngine().setConcurrency(s.maxUploads ?? 3)
      } catch {
        /* 读取失败保留当前并发数,下次入队再试 */
      }
    },
    // ---- 本地执行器动作(任务中心里按本地任务操作的入口) ----
    pause(id: string) {
      getEngine().pause(id)
      this.sync()
    },
    resume(id: string) {
      getEngine().resume(id)
      this.sync()
    },
    cancel(id: string) {
      getEngine().cancel(id)
      this.sync()
    },
    pauseAll() {
      getEngine().pauseAll()
      this.sync()
    },
    clearFinished() {
      getEngine().clearFinished()
      this.sync()
    },
    // ---- 按服务端 taskId 驱动(mirror=false:调用方已直接调过服务端接口) ----
    /** 返回 false 表示本端没有对应的上传协程(如刷新后 File 已丢失 / 别的设备发起)。 */
    pauseByTaskId(taskId: string, mirror = false): boolean {
      const ok = getEngine().pauseByTaskId(taskId, mirror)
      this.sync()
      return ok
    },
    resumeByTaskId(taskId: string, mirror = false): boolean {
      const ok = getEngine().resumeByTaskId(taskId, mirror)
      this.sync()
      return ok
    },
    cancelByTaskId(taskId: string, mirror = false): boolean {
      const ok = getEngine().cancelByTaskId(taskId, mirror)
      this.sync()
      return ok
    },
    setDrop(active: boolean) {
      this.dropActive = active
    },
  },
})
