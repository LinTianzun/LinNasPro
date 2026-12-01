// 统一任务中心 store:服务端是单一真源,这里只拉取 / 渲染 / 转发控制操作,
// 收到 SSE 事件后 refetch 列表。不维护与后端并行的本地队列。
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { ApiError } from '@/api/client'
import {
  cancelTask,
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

  function pause(id: string) {
    return withReload(() => pauseTask(id))
  }
  function resume(id: string) {
    return withReload(() => resumeTask(id))
  }
  function cancel(id: string) {
    return withReload(() => cancelTask(id))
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
    setFilter,
    togglePanel,
    start,
    stopStream,
  }
})
