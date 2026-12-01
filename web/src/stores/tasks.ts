// 统一任务中心 store:服务端是单一真源,这里只拉取 / 渲染 / 转发控制操作,
// 收到 SSE 事件后 refetch 列表。不维护与后端并行的本地队列。
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { ApiError, streamUrl } from '@/api/client'
import {
  cancelTask,
  createRawDownload,
  createZipDownload,
  isTerminal,
  listTasks,
  openTaskStream,
  pauseTask,
  removeTask,
  resumeTask,
  type Task,
  type TaskKind,
} from '@/api/modules/tasks'

export type TaskFilter = 'all' | TaskKind

/**
 * 本地上传执行器桥:上传的并发/分块/重试跑在浏览器内存的 UploadEngine 里,
 * 服务端任务状态变了,本地协程也必须跟着起停,否则「服务端已恢复」而本端 pump 停着。
 * 由 stores/upload.ts 注册(单向依赖 upload → tasks,避免循环 import)。
 */
export type LocalTaskAction = 'pause' | 'resume' | 'cancel'
let localTaskDriver: ((taskId: string, action: LocalTaskAction) => void) | null = null

export function setLocalTaskDriver(fn: (taskId: string, action: LocalTaskAction) => void): void {
  localTaskDriver = fn
}

export const useTaskStore = defineStore('tasks', () => {
  const tasks = ref<Task[]>([])
  const panelOpen = ref(false)
  const filter = ref<TaskFilter>('all')
  const connected = ref(false)
  const loading = ref(false)

  let abortCtl: AbortController | null = null
  let reconnectTimer: number | null = null

  const filtered = computed(() =>
    filter.value === 'all' ? tasks.value : tasks.value.filter((t) => t.kind === filter.value),
  )
  const activeCount = computed(() => tasks.value.filter((t) => !isTerminal(t.state)).length)
  const errorCount = computed(() => tasks.value.filter((t) => t.state === 'failed').length)
  const totalProgress = computed(() => {
    const act = tasks.value.filter((t) => t.state === 'running' || t.state === 'paused' || t.state === 'pending')
    if (act.length === 0) return 0
    const done = act.reduce((a, t) => a + (t.doneBytes || 0), 0)
    const size = act.reduce((a, t) => a + (t.totalBytes || 0), 0)
    return size > 0 ? Math.round((done / size) * 100) : 0
  })

  async function load() {
    loading.value = true
    try {
      const res = await listTasks()
      tasks.value = res.tasks
    } catch {
      // 静默:鉴权失效或网络抖动时由 SSE 重连 / 下次操作恢复
    } finally {
      loading.value = false
    }
  }

  async function withReload(fn: () => Promise<unknown>) {
    try {
      await fn()
    } finally {
      // 控制操作后立即刷新;SSE 也会再推一次,但保证断流时状态也能更新。
      await load()
    }
  }

  // 上传任务的执行器在本浏览器内存里:服务端状态变了,本地协程也得跟着起停,
  // 否则「服务端已恢复」而本端 pump 停着,任务永远不动。
  function driveLocalUploader(taskId: string, action: LocalTaskAction) {
    localTaskDriver?.(taskId, action)
  }

  async function pause(id: string) {
    await withReload(() => pauseTask(id))
    driveLocalUploader(id, 'pause')
  }
  async function resume(id: string) {
    await withReload(() => resumeTask(id))
    driveLocalUploader(id, 'resume')
  }
  async function cancel(id: string) {
    await withReload(() => cancelTask(id))
    driveLocalUploader(id, 'cancel')
  }
  function remove(id: string) {
    return withReload(() => removeTask(id))
  }
  async function pauseAll() {
    await Promise.all(tasks.value.filter((t) => t.state === 'running' || t.state === 'pending').map((t) => pause(t.id)))
  }
  async function clearFinished() {
    const done = tasks.value.filter((t) => isTerminal(t.state))
    await Promise.all(done.map((t) => removeTask(t.id)))
    await load()
  }

  /**
   * 单文件下载:登记任务(乐观 done)后触发浏览器原生下载。
   * 进度不可观测(浏览器不暴露),任务只提供可见性 / 历史 / 重试。
   */
  async function downloadRaw(vpath: string, name: string, rawUrl: string) {
    try {
      await createRawDownload(vpath, name)
    } catch {
      // 登记失败不阻断下载本身
    }
    // 触发浏览器原生下载(带 token 的地址由调用方用 streamUrl 生成)。
    triggerBrowserDownload(rawUrl)
  }

  /**
   * 文件夹 / 多选打包下载:创建任务,后台生成临时 zip,等 SSE 推到 done 后
   * 触发浏览器下载 meta.url。过程中可在中心取消。
   */
  async function downloadZip(vpaths: string[], name: string) {
    const res = await createZipDownload(vpaths, name)
    await load()
    // 等待该任务完成(SSE 会 refetch 列表;这里轮询兜底,避免断流时卡住)。
    const url = await waitForZipUrl(res.taskId)
    if (url) triggerBrowserDownload(streamUrl(url))
  }

  /** 轮询等待 zip 任务完成并返回其 meta.url;被取消 / 失败返回 null。 */
  async function waitForZipUrl(taskId: string): Promise<string | null> {
    for (let i = 0; i < 600; i++) {
      // 最多等 ~5 分钟(600 × 500ms),超时放弃
      await new Promise((r) => setTimeout(r, 500))
      try {
        const tk = tasks.value.find((t) => t.id === taskId)
        if (tk && isTerminal(tk.state)) {
          const url = (tk.meta as { url?: string } | undefined)?.url
          return tk.state === 'done' && url ? url : null
        }
      } catch {
        // 列表暂不可用,继续等
      }
    }
    return null
  }

  /** 触发浏览器下载(隐藏 iframe,避免页面跳转)。 */
  function triggerBrowserDownload(url: string) {
    const a = document.createElement('a')
    a.href = url
    a.style.display = 'none'
    document.body.appendChild(a)
    a.click()
    a.remove()
  }

  function setFilter(f: TaskFilter) {
    filter.value = f
  }
  function togglePanel() {
    panelOpen.value = !panelOpen.value
  }

  // ---- SSE 生命周期 ----
  function runStream() {
    const ctl = new AbortController()
    abortCtl = ctl
    ;(async () => {
      try {
        await openTaskStream(
          () => {
            void load()
          },
          ctl.signal,
          () => {
            connected.value = true
            // 重连成功后先拉一次全量快照:断流期间的变更靠这一步补齐(不能只依赖增量事件)。
            void load()
          },
        )
      } catch (e) {
        if (e instanceof ApiError && e.status === 401) {
          stopStream()
          return
        }
        // 其它错误:落到 finally 后重连
      } finally {
        connected.value = false
      }
      // 非主动停止 → 3s 后重连
      if (abortCtl === ctl) {
        reconnectTimer = window.setTimeout(runStream, 3000)
      }
    })()
  }

  function start() {
    if (abortCtl) return
    void load()
    runStream()
  }

  function stopStream() {
    if (reconnectTimer !== null) {
      clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
    if (abortCtl) {
      abortCtl.abort()
      abortCtl = null
    }
    connected.value = false
  }

  return {
    tasks,
    panelOpen,
    filter,
    connected,
    loading,
    filtered,
    activeCount,
    errorCount,
    totalProgress,
    load,
    pause,
    resume,
    cancel,
    remove,
    pauseAll,
    clearFinished,
    downloadRaw,
    downloadZip,
    setFilter,
    togglePanel,
    start,
    stopStream,
  }
})
