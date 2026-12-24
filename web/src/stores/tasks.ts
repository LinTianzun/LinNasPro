// 统一任务中心 store:服务端是单一真源,这里只拉取 / 渲染 / 转发控制操作,
// 收到 SSE 事件后 refetch 列表。不维护与后端并行的本地队列。
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { ApiError, streamUrl } from '@/api/client'
import { PollBackoff } from '@/lib/poll'
import {
  cancelTask,
  createRawDownload,
  createZipDownload,
  getTask,
  isTerminal,
  listTasks,
  openTaskStream,
  pauseTask,
  removeTask,
  resumeTask,
  type Task,
  type TaskKind,
  type TaskStreamEvent,
} from '@/api/modules/tasks'

export type TaskFilter = 'all' | TaskKind | 'local'
/** 任务列表的状态筛选(与类型 Tab 叠加使用)。 */
export type TaskStateFilter = 'all' | 'running' | 'paused' | 'done' | 'failed'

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
  const stateFilter = ref<TaskStateFilter>('all')
  const searchQuery = ref('')
  const connected = ref(false)
  const loading = ref(false)
  /** 最近一次列表加载失败的原因;成功即清空。供页面区分「没有任务」与「没加载出来」。 */
  const loadError = ref('')

  let abortCtl: AbortController | null = null
  let reconnectTimer: number | null = null

  const filtered = computed(() => {
    // 'local' 是任务中心「其他」标签，只展示本地登记的任务（见 stores/localTasks.ts），
    // 服务端任务列表在该标签下为空。
    if (filter.value === 'local') return []
    return filter.value === 'all' ? tasks.value : tasks.value.filter((t) => t.kind === filter.value)
  })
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
      loadError.value = ''
    } catch (e) {
      // 失败要留痕:页面据此区分「没有任务」与「没加载出来」,否则用户只看到空列表。
      // 鉴权失效(401)由 client 统一跳登录页,这里不再重复提示。
      loadError.value = e instanceof Error ? e.message : '任务列表加载失败'
    } finally {
      loading.value = false
    }
  }

  async function withReload<T>(fn: () => Promise<T>): Promise<T> {
    try {
      // 透传服务端返回值:resume 需要据此判断本端 pump 是否真的可以启动。
      return await fn()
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
    const res = await withReload(() => resumeTask(id))
    // 服务端拒绝时(任务不存在 / 状态不允许)不能启动本端 pump:
    // 否则进度条假装在传,实际一个分块都没发出去。
    if (res?.ok === true) driveLocalUploader(id, 'resume')
  }
  async function cancel(id: string) {
    await withReload(() => cancelTask(id))
    driveLocalUploader(id, 'cancel')
  }
  async function remove(id: string) {
    const res = await removeTask(id)
    // 成功即从本地列表摘掉,再拉一次服务端快照;刷新失败也不会让已删行继续挂在界面上。
    tasks.value = tasks.value.filter((t) => t.id !== id)
    await load()
    return res
  }
  async function pauseAll() {
    await Promise.all(tasks.value.filter((t) => t.state === 'running' || t.state === 'pending').map((t) => pause(t.id)))
  }
  async function clearFinished() {
    const done = tasks.value.filter((t) => isTerminal(t.state))
    // 单条失败(例如任务已被别处删掉)不能阻断其余清理,也不能跳过最后的列表刷新。
    const results = await Promise.allSettled(done.map((t) => removeTask(t.id)))
    const removed = new Set(done.filter((_, i) => results[i]?.status === 'fulfilled').map((t) => t.id))
    if (removed.size > 0) tasks.value = tasks.value.filter((t) => !removed.has(t.id))
    await load()
    const failed = results.find((r): r is PromiseRejectedResult => r.status === 'rejected')
    if (failed) throw failed.reason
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
    const backoff = new PollBackoff()
    let ok = true
    for (let i = 0; i < 600; i++) {
      // 最多等 ~5 分钟(600 次),超时放弃。
      // T-07/P-3:页面隐藏拉长到 3s;连续失败指数退避(500ms→30s 封顶),
      // 服务端抖动时不再每半秒空打;成功即复位,进度条实时性不牺牲。
      const hidden = document.visibilityState === 'hidden'
      const delay = backoff.next(hidden, ok)
      if (i > 0) await new Promise((r) => setTimeout(r, delay))
      ok = true
      try {
        // N2-W-2:SSE 断流时本地 tasks 不会更新,兜底轮询必须自己重新拉一次列表。
        // i=0 时 downloadZip 刚 load() 过,不重复发;有别的 load 在飞时也跳过(避免并发)。
        if (i > 0 && !loading.value) await load()
        const tk = tasks.value.find((t) => t.id === taskId)
        if (tk && isTerminal(tk.state)) {
          const url = (tk.meta as { url?: string } | undefined)?.url
          return tk.state === 'done' && url ? url : null
        }
      } catch {
        ok = false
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
  function setStateFilter(f: TaskStateFilter) {
    stateFilter.value = f
  }
  function resetListFilters() {
    filter.value = 'all'
    stateFilter.value = 'all'
    searchQuery.value = ''
  }
  function togglePanel() {
    panelOpen.value = !panelOpen.value
  }

  // ---- SSE 增量合并 ----
  // 服务端事件只带 {type, id}。若每个事件都全量 refetch,大目录打包下载(每写入一个
  // 文件推一条 update)会放大成每秒上百次列表请求。这里把短窗口内的多条事件合并:
  // 单条走 getTask 精确替换,多条合并成一次全量快照,条数再多请求数也有上界。
  const SSE_COALESCE_MS = 250
  let pendingUpdates = new Set<string>()
  let pendingRemovals = new Set<string>()
  let flushTimer: ReturnType<typeof setTimeout> | null = null

  function scheduleFlush() {
    if (flushTimer !== null) return
    // 用全局 setTimeout(不用 window.*):单测在 node 环境下跑,没有 window
    flushTimer = setTimeout(() => {
      flushTimer = null
      void flushStreamEvents()
    }, SSE_COALESCE_MS)
  }

  async function flushStreamEvents() {
    const removals = pendingRemovals
    const updates = pendingUpdates
    pendingRemovals = new Set()
    pendingUpdates = new Set()

    if (removals.size > 0) {
      tasks.value = tasks.value.filter((t) => !removals.has(t.id))
    }
    const ids = [...updates]
    if (ids.length === 0) return
    if (ids.length > 1) {
      // 多个任务同时变化:一次全量快照比 N 次单任务请求便宜
      await load()
      return
    }
    await applyTaskDelta(ids[0])
  }

  /** 按 id 拉单条任务并就地替换;任务已被别处移除(404)时从本地列表剔除。 */
  async function applyTaskDelta(id: string) {
    try {
      const t = await getTask(id)
      const idx = tasks.value.findIndex((x) => x.id === t.id)
      if (idx >= 0) tasks.value[idx] = t
      else tasks.value = [...tasks.value, t]
    } catch (e) {
      if (e instanceof ApiError && e.status === 404) {
        tasks.value = tasks.value.filter((x) => x.id !== id)
      }
      // 其它错误(断流 / 鉴权):交给重连时的全量快照补齐
    }
  }

  function onStreamEvent(ev: TaskStreamEvent) {
    if (ev.type === 'remove') {
      pendingUpdates.delete(ev.id)
      pendingRemovals.add(ev.id)
    } else {
      pendingRemovals.delete(ev.id)
      pendingUpdates.add(ev.id)
    }
    scheduleFlush()
  }

  // ---- SSE 生命周期 ----
  function runStream() {
    const ctl = new AbortController()
    abortCtl = ctl
    ;(async () => {
      try {
        await openTaskStream(
          (ev) => {
            onStreamEvent(ev)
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
    if (flushTimer !== null) {
      clearTimeout(flushTimer)
      flushTimer = null
    }
    pendingUpdates = new Set()
    pendingRemovals = new Set()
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
    stateFilter,
    searchQuery,
    connected,
    loading,
    loadError,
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
    setStateFilter,
    resetListFilters,
    togglePanel,
    start,
    stopStream,
  }
})
